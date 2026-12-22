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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    /** "Jellyfin  Home server", or the add-on's name. */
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
    /** A torrent stream the viewer's debrid service already has (plays at once); null when unknown. */
    val debridCached: Boolean? = null,
) {
    override fun toString() = "VodSource($id, $kind, $provider)"
}

/** Where the IMDb id add-ons were asked with came from. */
enum class ImdbFrom(val label: String) { SOURCE("from your source"), METADATA("from TMDB"), ADDON_SEARCH("found by an add-on's search") }

/** One add-on's answer for a title, as the Sources list shows it (never the address asked, which can carry keys). */
data class AddonAnswer(val addon: String, val outcome: Outcome, val links: Int = 0, val ms: Long = 0, val reason: String? = null) {
    enum class Outcome { ASKING, LINKS, NONE, FAILED, TIMED_OUT }

    val text: String get() = when (outcome) {
        Outcome.ASKING -> "$addon: asking…"
        Outcome.LINKS -> "$addon: $links link${if (links == 1) "" else "s"} in ${seconds(ms)}"
        Outcome.NONE -> "$addon: no links for this title (answered in ${seconds(ms)})"
        Outcome.FAILED -> "$addon: ${reason ?: "failed"}"
        Outcome.TIMED_OUT -> "$addon: no answer within ${seconds(ms)}"
    }

    private fun seconds(ms: Long) = "%.1f s".format(java.util.Locale.US, ms / 1000.0)
}

/** What the add-ons were asked for one title and what each said: shown under Sources, so a missing link has a reason. */
data class AddonReport(val imdb: String?, val imdbFrom: ImdbFrom?, val answers: List<AddonAnswer>) {
    /** "IMDb tt0111161 (from TMDB)", or null when no id was found (the note under Sources says so). */
    val imdbLine: String? get() = imdb?.let { id -> "IMDb $id" + (imdbFrom?.let { " (${it.label})" } ?: "") }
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
    private val debrid: com.magstrem.core.data.debrid.DebridRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val chosen = ConcurrentHashMap<String, AddonStream>()

    /** The debrid service torrent streams play through, or null when the viewer set none. */
    fun debridService(): com.magstrem.core.data.debrid.DebridProvider? = debrid.active()

    /**
     * [links] (Settings → Add-ons) decides which kinds are looked for: the viewer's provider and servers, add-on
     * streams, or both; a kind not used is not asked at all.
     */
    fun resolve(
        item: MediaItem, imdbOverride: String? = null, links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
        /** Told [NO_IMDB] when installed add-ons list streams but this title's IMDb id could not be found, so none was asked. */
        onNote: (String?) -> Unit = {},
        /** Where [imdbOverride] came from, for the report (the title page passes TMDB's id, or the source's). */
        overrideFrom: ImdbFrom = ImdbFrom.METADATA,
        /** Told what each add-on said, as answers come in. */
        onReport: (AddonReport) -> Unit = {},
        /** How long each add-on may take; aggregating add-ons that search many sites can take tens of seconds. */
        addonWaitMs: Long = ADDON_WAIT_MS,
    ): Flow<List<VodSource>> = channelFlow {
        val found = LinkedHashMap<String, VodSource>()
        val lock = Mutex()
        val order = order(links)
        suspend fun add(list: List<VodSource>) = lock.withLock {
            list.forEach { found.putIfAbsent(it.id, it) }
            send(found.values.sortedWith(order))
        }
        val providerOf = runCatching { sources.all() }.getOrDefault(emptyList()).associate { it.id to "${it.type.label}\u2003${it.name}" }
        if (item.isPlayable && links.usesProvider) add(listOf(libraryCopy(item, providerOf[item.key.sourceId] ?: "Library")))
        else send(emptyList())

        // The same title in other sources (a film on Jellyfin and on the IPTV provider's VOD).
        if (links.usesProvider) launch {
            val others = withTimeoutOrNull(10_000) { runCatching { library.search(item.title) }.getOrDefault(emptyList()) }.orEmpty()
                .filter { o -> o.key != item.key && o.type == item.type && o.isPlayable && sameTitle(o, item) }
            if (others.isNotEmpty()) add(others.map { libraryCopy(it, providerOf[it.key.sourceId] ?: "Library") })
        }

        // Add-on streams, by IMDb id.
        if (links.usesAddons) launch {
            val addons = runCatching { sources.addonClients() }.getOrDefault(emptyList())
            val (type, id, from) = stremioId(item, imdbOverride, overrideFrom, addons) ?: run {
                // Add-ons are asked by IMDb id only: say so rather than show nothing from them.
                val streamAddons = addons.any { a -> a.manifest.resources.any { it.name == "stream" } }
                if (streamAddons && (item.type == MediaType.MOVIE || item.type == MediaType.EPISODE)) onNote(NO_IMDB)
                return@launch
            }
            val rankOf = runCatching { library.orderedAddons() }.getOrDefault(emptyList()).withIndex().associate { (i, src) -> src.id to i }
            // Only add-ons that give links for this kind of id are asked (catalogue-only add-ons are left out of the report).
            val askers = addons.filter { it.manifest.provides("stream", type, id) }
            val answers = LinkedHashMap<String, AddonAnswer>().apply { askers.forEach { put(it.manifest.id, AddonAnswer(it.manifest.name, AddonAnswer.Outcome.ASKING)) } }
            val imdb = id.substringBefore(':')
            suspend fun report(addonId: String? = null, answer: AddonAnswer? = null) = lock.withLock {
                if (addonId != null && answer != null) answers[addonId] = answer
                onReport(AddonReport(imdb, from, answers.values.toList()))
            }
            report()
            askers.forEach { addon ->
                launch {
                    val (answer, streams) = ask(addon, type, id, addonWaitMs)
                    report(addon.manifest.id, answer)
                    if (streams.isEmpty()) return@launch
                    // Torrents the viewer's debrid service already has are marked (TorBox and Premiumize can tell).
                    val cached = streams.mapNotNull { it.infoHash }.takeIf { it.isNotEmpty() && debrid.active() != null }
                        ?.let { withTimeoutOrNull(8_000) { debrid.cached(it) } }
                    add(streams.mapIndexed { i, s ->
                        val sourceId = "addon:${addon.manifest.id}:$type:$id:$i"
                        chosen[sourceId] = s
                        VodSource(
                            sourceId, SourceKind.ADDON, s.addon, s.name?.lines()?.joinToString(" ")?.trim().orEmpty().ifBlank { s.addon }, s.description,
                            StreamTags.parse(s.name, s.description), null,
                            playability = s.playability, externalUrl = s.externalUrl,
                            sizeBytes = com.magstrem.core.model.StreamPlayability.sizeBytes(s.description) ?: com.magstrem.core.model.StreamPlayability.sizeBytes(s.name),
                            priority = rankOf[addon.sourceId] ?: Int.MAX_VALUE,
                            debridCached = s.infoHash?.let { h -> cached?.get(h) },
                        )
                    })
                }
            }
        }
    }

    /** Asks one add-on for [type]/[id]'s streams, waiting at most [waitMs]: what it said, and the streams (empty unless links). */
    internal suspend fun ask(addon: com.magstrem.data.addons.StremioAddonClient, type: String, id: String, waitMs: Long): Pair<AddonAnswer, List<AddonStream>> =
        askAddon(addon, type, id, waitMs, io)

    /**
     * The add-on links for [item] that came in within [waitMs], best first: every add-on is asked by IMDb id [imdb] (an
     * episode's series id); each answers within 15 s or is left out. The viewer's provider and servers are not asked.
     */
    suspend fun addonLinks(item: MediaItem, imdb: String, waitMs: Long = 10_000): List<VodSource> {
        var latest = emptyList<VodSource>()
        withTimeoutOrNull(waitMs) { resolve(item, imdb, com.magstrem.core.model.VodLinks.ADDONS_ONLY).collect { latest = it } }
        return latest
    }

    /** The player request for an add-on stream chosen from [resolve], resuming [item] unless [fromStart]. Null if unknown. */
    suspend fun request(sourceId: String, item: MediaItem, fromStart: Boolean): PlaybackRequest? {
        val s = chosen[sourceId] ?: return null
        // A torrent plays through the viewer's debrid service: it gives an https link (throws DebridException, with
        // a message for the viewer, when it cannot yet). The screens ask before this adds it to their account.
        val url = when (s.playability) {
            com.magstrem.core.model.StreamPlayability.DIRECT -> s.url
            com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED -> debrid.resolve(s.infoHash ?: return null, s.fileIdx, s.fileName)
            else -> return null
        }
        val resume = if (fromStart) null else (item.progress ?: runCatching { progress.resolve(item) }.getOrNull())
        val start = resume?.takeIf { !it.completed && it.positionMs >= WatchProgress.MIN_RESUME_MS }?.positionMs ?: 0
        val headers = if (s.playability == com.magstrem.core.model.StreamPlayability.DIRECT) s.headers else emptyMap()
        return PlaybackRequest(
            channelId = -1, url = url, headers = headers, userAgent = null, isLive = false, startPositionMs = start, subtitles = s.subtitles,
            release = com.magstrem.core.playback.ReleaseName.of(listOfNotNull(s.name, s.description, s.fileName).joinToString("\n"), url),
        )
    }

    private suspend fun stremioId(item: MediaItem, imdbOverride: String?, overrideFrom: ImdbFrom, addons: List<com.magstrem.data.addons.StremioAddonClient>): Triple<String, String, ImdbFrom>? = when (item.type) {
        MediaType.MOVIE -> {
            val given = imdbOverride?.takeIf { it.startsWith("tt") }
            val own = item.imdbId?.takeIf { it.startsWith("tt") }
            when {
                given != null -> Triple("movie", given, if (given == own) ImdbFrom.SOURCE else overrideFrom)
                own != null -> Triple("movie", own, ImdbFrom.SOURCE)
                else -> imdbFromAddons(item, addons)?.let { Triple("movie", it, ImdbFrom.ADDON_SEARCH) }
            }
        }
        MediaType.EPISODE -> {
            val season = item.seasonNumber
            val episode = item.episodeNumber
            if (season == null || episode == null) null else {
                val override = imdbOverride?.takeIf { it.startsWith("tt") }
                val seriesItem = if (override != null) null else item.seriesKey?.let { k -> runCatching { library.item(k) }.getOrNull() }
                val (seriesImdb, from) = when {
                    override != null -> override to overrideFrom
                    seriesItem?.imdbId?.startsWith("tt") == true -> seriesItem.imdbId to ImdbFrom.SOURCE
                    else -> (seriesItem ?: item.seriesTitle?.let { t -> MediaItem(item.key, MediaType.SERIES, t) })?.let { imdbFromAddons(it, addons) } to ImdbFrom.ADDON_SEARCH
                }
                seriesImdb?.let { Triple("series", "$it:$season:$episode", from) }
            }
        }
        else -> null
    }

    /** IMDb ids found through add-on searches this session, by "type|title|year" (found ones only). */
    private val foundImdb = ConcurrentHashMap<String, String>()

    /**
     * The IMDb id of [title] (a film or a series) from the installed add-ons' own search catalogues: the entry with the
     * same title (provider tags removed) and year. IPTV providers rarely give one, and without the viewer's TMDB key
     * this is the only way add-ons can be asked. Null when no add-on can search or nothing matches convincingly.
     */
    suspend fun imdbFromAddons(title: MediaItem, addons: List<com.magstrem.data.addons.StremioAddonClient>? = null): String? {
        val kind = if (title.type == MediaType.SERIES || title.type == MediaType.SEASON || title.type == MediaType.EPISODE) MediaType.SERIES else MediaType.MOVIE
        val type = if (kind == MediaType.SERIES) "series" else "movie"
        val text = WindowLinks.searchText(title.title)
        val key = "$type|${text.lowercase()}|${title.year}"
        foundImdb[key]?.let { return it }
        val searchers = (addons ?: runCatching { sources.addonClients() }.getOrDefault(emptyList()))
            .filter { a -> a.manifest.catalogs.any { it.supportsSearch && it.type == type } }
        if (searchers.isEmpty()) return null
        val hits = kotlinx.coroutines.coroutineScope {
            searchers.map { c ->
                async { withTimeoutOrNull(8_000) { kotlinx.coroutines.runInterruptible(io) { runCatching { c.search(text, type, 20) }.getOrDefault(emptyList()) } }.orEmpty() }
            }.awaitAll().flatten()
        }
        return WindowLinks.matchImdb(title.title, title.year, kind, hits)?.also { foundImdb[key] = it }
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
         * How long the title page waits for each add-on. Aggregating add-ons (several scrapers and a debrid check behind
         * one address) often take 10–25 s on a first request; 15 s cut many of them off without a word.
         */
        const val ADDON_WAIT_MS = 30_000L

        /** Shown in Sources when add-ons could not be asked: they look titles up by IMDb id and this one has none. */
        const val NO_IMDB = "Add-on links need this title's IMDb id, and none was found. Add your TMDB key (Settings → API keys) or install a catalogue add-on that can search, and add-ons will be asked."

        /**
         * Best picture first; on a tie a library copy, then direct before debrid or browser, then the add-on the viewer
         * put first (Settings → Media sources), then the larger file. (The list groups by source.)
         */
        val ORDER: Comparator<VodSource> = order(com.magstrem.core.model.VodLinks.PROVIDER_FIRST)

        /** [ORDER], with add-on streams winning ties over library copies when [links] puts add-ons first. */
        fun order(links: com.magstrem.core.model.VodLinks): Comparator<VodSource> =
            compareByDescending<VodSource> { it.tags.rank }.thenBy { if (links.addonsFirst) -it.kind.ordinal else it.kind.ordinal }
                .thenBy { it.playability.ordinal }.thenBy { it.priority }.thenByDescending { it.sizeBytes ?: 0L }

        fun sameTitle(a: MediaItem, b: MediaItem): Boolean {
            fun norm(s: String) = s.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()
            return norm(a.title) == norm(b.title) && (a.year == null || b.year == null || a.year == b.year)
        }
    }
}

/**
 * Asks [addon] for the streams of [type]/[id], waiting at most [waitMs], and says what happened in words the viewer can act
 * on: how many links, none, the add-on's error (HTTP status, unreachable, bad answer) or no answer in time. The address
 * asked is never part of the answer: add-on addresses carry the viewer's configuration and debrid keys.
 */
internal suspend fun askAddon(
    addon: com.magstrem.data.addons.StremioAddonClient, type: String, id: String, waitMs: Long, io: CoroutineDispatcher,
): Pair<AddonAnswer, List<AddonStream>> {
    val name = addon.manifest.name
    val started = System.nanoTime()
    fun elapsed() = (System.nanoTime() - started) / 1_000_000
    // The call itself gives up after waitMs (OkHttp ignores thread interrupts); the outer limit is only a backstop.
    val result = withTimeoutOrNull(waitMs + 2_000) { withContext(io) { runCatching { addon.streams(type, id, timeoutMs = waitMs) } } }
        ?: return AddonAnswer(name, AddonAnswer.Outcome.TIMED_OUT, ms = waitMs) to emptyList()
    if (result.exceptionOrNull()?.let { it is java.io.InterruptedIOException || it.cause is java.io.InterruptedIOException } == true)
        return AddonAnswer(name, AddonAnswer.Outcome.TIMED_OUT, ms = waitMs) to emptyList()
    return result.fold(
        onSuccess = { list ->
            if (list.isEmpty()) AddonAnswer(name, AddonAnswer.Outcome.NONE, ms = elapsed()) to list
            else AddonAnswer(name, AddonAnswer.Outcome.LINKS, links = list.size, ms = elapsed()) to list
        },
        onFailure = { e ->
            val reason = when (val m = (e as? com.magstrem.data.mediaservers.MediaServerException)) {
                null -> "could not be read (${e.javaClass.simpleName})"
                else -> when (m.kind) {
                    com.magstrem.data.mediaservers.MediaServerException.Kind.NOT_FOUND -> null // the add-on has nothing for this id
                    com.magstrem.data.mediaservers.MediaServerException.Kind.HTTP -> m.message?.replaceFirst("Add-on returned", "the add-on returned")
                    com.magstrem.data.mediaservers.MediaServerException.Kind.UNREACHABLE -> m.message?.replaceFirst("Add-on unreachable", "could not be reached")
                    else -> m.message?.replaceFirst("Add-on", "the add-on")
                } ?: return AddonAnswer(name, AddonAnswer.Outcome.NONE, ms = elapsed()) to emptyList()
            }
            AddonAnswer(name, AddonAnswer.Outcome.FAILED, ms = elapsed(), reason = reason) to emptyList()
        },
    )
}
