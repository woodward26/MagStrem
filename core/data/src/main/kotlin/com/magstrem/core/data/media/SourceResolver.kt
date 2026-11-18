package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.WatchProgress
import com.magstrem.core.playback.StreamTags
import com.magstrem.data.addons.AddonStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Where a source comes from. */
enum class SourceKind(val label: String) { LIBRARY("Library"), ADDON("Add-on") }

/**
 * One way to play a title: the copy in one of the viewer's libraries, or a stream an installed add-on lists.
 * [tags] come from the server's analysis of the file for library copies, and from the add-on's own text for
 * add-on streams (nothing is guessed). [id] identifies it for the player for the rest of the session.
 */
data class VodSource(
    val id: String,
    val kind: SourceKind,
    /** "Jellyfin · Home server", or the add-on's name. */
    val provider: String,
    /** The main line: the add-on's name for the stream, or the library copy's title. */
    val title: String,
    /** The add-on's description of the stream (file name, size, peers), when it gives one. */
    val detail: String?,
    val tags: StreamTags,
    /** The library item to play, for library copies. */
    val item: MediaItem?,
    /** Library copies are always direct; add-on streams may need a debrid service or a browser. */
    val playability: com.magstrem.core.model.StreamPlayability = com.magstrem.core.model.StreamPlayability.DIRECT,
    /** The page to open for an add-on stream that only plays in a browser. */
    val externalUrl: String? = null,
    /** Size from the add-on's own text, when it gives one. */
    val sizeBytes: Long? = null,
    /** The add-on's place in the viewer's add-on order (0 first); library copies come before any add-on anyway. */
    val priority: Int = Int.MAX_VALUE,
) {
    override fun toString() = "VodSource($id, $kind, $provider)"
}

/**
 * Finds every way to play a title, the way Stremio does, from what the viewer has connected:
 *  1. the copy that was opened;
 *  2. the same title in the viewer's other sources (same type, same year, same title);
 *  3. every directly playable stream each installed add-on lists for its IMDb id (episodes:
 *     `series`/`tt…:season:episode`), most of them describing quality in their names.
 * Results arrive as they come in (a slow source never holds back the rest) and are sorted best first.
 * Streams are remembered for the session so the player can open the one chosen by [request].
 */
@Singleton
class SourceResolver @Inject constructor(
    private val sources: MediaSourceRepository,
    private val library: LibraryRepository,
    private val progress: ProgressRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val chosen = ConcurrentHashMap<String, AddonStream>()

    fun resolve(item: MediaItem, imdbOverride: String? = null): Flow<List<VodSource>> = channelFlow {
        val found = LinkedHashMap<String, VodSource>()
        val lock = Mutex()
        suspend fun add(list: List<VodSource>) = lock.withLock {
            list.forEach { found.putIfAbsent(it.id, it) }
            send(found.values.sortedWith(ORDER))
        }
        val providerOf = runCatching { sources.all() }.getOrDefault(emptyList()).associate { it.id to "${it.type.label} · ${it.name}" }
        if (item.isPlayable) add(listOf(libraryCopy(item, providerOf[item.key.sourceId] ?: "Library")))
        else send(emptyList())

        // The same title in other sources (a film on Jellyfin and on the IPTV provider's VOD).
        launch {
            val others = withTimeoutOrNull(10_000) { runCatching { library.search(item.title) }.getOrDefault(emptyList()) }.orEmpty()
                .filter { o -> o.key != item.key && o.type == item.type && o.isPlayable && sameTitle(o, item) }
            if (others.isNotEmpty()) add(others.map { libraryCopy(it, providerOf[it.key.sourceId] ?: "Library") })
        }

        // Add-on streams, by IMDb id.
        launch {
            val (type, id) = stremioId(item, imdbOverride) ?: return@launch
            val rankOf = runCatching { library.orderedAddons() }.getOrDefault(emptyList()).withIndex().associate { (i, src) -> src.id to i }
            runCatching { sources.addonClients() }.getOrDefault(emptyList()).forEach { addon ->
                launch {
                    val streams = withTimeoutOrNull(15_000) { withContext(io) { runCatching { addon.streams(type, id) }.getOrDefault(emptyList()) } }.orEmpty()
                    if (streams.isEmpty()) return@launch
                    add(streams.mapIndexed { i, s ->
                        val sourceId = "addon:${addon.manifest.id}:$type:$id:$i"
                        chosen[sourceId] = s
                        VodSource(
                            sourceId, SourceKind.ADDON, s.addon, s.name?.lines()?.joinToString(" ")?.trim().orEmpty().ifBlank { s.addon }, s.description,
                            StreamTags.parse(s.name, s.description), null,
                            playability = s.playability, externalUrl = s.externalUrl,
                            sizeBytes = com.magstrem.core.model.StreamPlayability.sizeBytes(s.description) ?: com.magstrem.core.model.StreamPlayability.sizeBytes(s.name),
                            priority = rankOf[addon.sourceId] ?: Int.MAX_VALUE,
                        )
                    })
                }
            }
        }
    }

    /** The player request for an add-on stream chosen from [resolve], resuming [item] unless [fromStart]. Null if unknown. */
    suspend fun request(sourceId: String, item: MediaItem, fromStart: Boolean): PlaybackRequest? {
        val s = chosen[sourceId]?.takeIf { it.playability == com.magstrem.core.model.StreamPlayability.DIRECT } ?: return null
        val resume = if (fromStart) null else (item.progress ?: runCatching { progress.resolve(item) }.getOrNull())
        val start = resume?.takeIf { !it.completed && it.positionMs >= WatchProgress.MIN_RESUME_MS }?.positionMs ?: 0
        return PlaybackRequest(channelId = -1, url = s.url, headers = s.headers, userAgent = null, isLive = false, startPositionMs = start, subtitles = s.subtitles)
    }

    private suspend fun stremioId(item: MediaItem, imdbOverride: String?): Pair<String, String>? = when (item.type) {
        MediaType.MOVIE -> (imdbOverride ?: item.imdbId)?.takeIf { it.startsWith("tt") }?.let { "movie" to it }
        MediaType.EPISODE -> {
            val season = item.seasonNumber
            val episode = item.episodeNumber
            val seriesImdb = imdbOverride ?: item.seriesKey?.let { k -> runCatching { library.item(k).imdbId }.getOrNull() }
            if (season != null && episode != null && seriesImdb?.startsWith("tt") == true) "series" to "$seriesImdb:$season:$episode" else null
        }
        else -> null
    }

    private fun libraryCopy(item: MediaItem, provider: String): VodSource {
        val q = item.quality
        val tags = if (q == null) StreamTags() else StreamTags(
            height = q.height?.let { h -> listOf(2160, 1440, 1080, 720, 576, 480).firstOrNull { h >= it * 0.9 } } ?: if (q.uhd) 2160 else null,
            hdr = q.hdr, atmos = q.atmos, audio = q.audio, codec = q.videoCodec, sizeBytes = q.sizeBytes,
        )
        return VodSource("item:${item.key.encode()}", SourceKind.LIBRARY, provider, item.displayTitle, null, tags, item)
    }

    companion object {
        /**
         * Best picture first; on a tie a library copy, then direct before debrid or browser, then the add-on the viewer
         * put first (Settings → Media sources), then the larger file. (The list groups by source.)
         */
        val ORDER: Comparator<VodSource> = compareByDescending<VodSource> { it.tags.rank }.thenBy { it.kind.ordinal }
            .thenBy { it.playability.ordinal }.thenBy { it.priority }.thenByDescending { it.sizeBytes ?: 0L }

        fun sameTitle(a: MediaItem, b: MediaItem): Boolean {
            fun norm(s: String) = s.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()
            return norm(a.title) == norm(b.title) && (a.year == null || b.year == null || a.year == b.year)
        }
    }
}
