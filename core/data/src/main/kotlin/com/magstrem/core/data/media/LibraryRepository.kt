package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.RecordingDao
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.WatchProgress
import com.magstrem.data.mediaservers.MediaPage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import com.magstrem.core.model.metaLine

/** Browsing and playback for on-demand sources; servers stay the source of truth (nothing mirrored). */
@Singleton
class LibraryRepository @Inject constructor(
    private val sources: MediaSourceRepository,
    private val progress: ProgressRepository,
    private val recordings: RecordingDao,
    private val channels: com.magstrem.core.data.ChannelRepository,
    private val epg: com.magstrem.core.data.EpgRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    private val metadata: MetadataRepository? = null,
    private val settings: com.magstrem.core.datastore.SettingsRepository? = null,
    /** Catalog pages kept between restarts; null in tests that do not need it. */
    private val catalogCache: com.magstrem.core.database.CatalogPageDao? = null,
) : com.magstrem.core.common.Trimmable {
    internal companion object {
        const val POOL_TTL_MS = 10 * 60_000L
        const val CATALOG_TTL_MS = 60 * 60_000L
        /** A stored page is used without asking the add-on for this long. */
        const val CATALOG_DISK_TTL_MS = 6 * 60 * 60_000L
        /** Kept this long as the fallback when the add-on does not answer; older pages are deleted. */
        const val CATALOG_KEEP_MS = 7 * 24 * 60 * 60_000L
    }

    // ---- Movies / TV Shows tabs: one repository, typed accessors (coroutine functions, not flows) ----

    private class Gathered(val at: Long, val excluded: Set<Long>, val pool: VodPool)
    private val pools = java.util.concurrent.ConcurrentHashMap<com.magstrem.core.model.VodContentType, Gathered>()

    /** Changes when the viewer switches a source on or off for a tab, so open tabs gather again. */
    val vodExclusions: kotlinx.coroutines.flow.Flow<Set<String>> = settings?.vodExcluded ?: kotlinx.coroutines.flow.flowOf(emptySet())
    /**
     * The sources a tab lists, in the viewer's order of sources: switched-off sources and add-ons with no catalog of
     * [type] left out (see [TabSources]). Updates when sources, the order or the switches change.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun tabSources(type: com.magstrem.core.model.VodContentType): kotlinx.coroutines.flow.Flow<List<com.magstrem.core.model.MediaSourceInfo>> =
        kotlinx.coroutines.flow.combine(sources.observe(), settings?.sourceOrder ?: kotlinx.coroutines.flow.flowOf(emptyList()), vodExclusions) { all, order, excluded -> Triple(all, order, excluded) }
            .mapLatest { (all, order, excluded) ->
                val addonTypes = all.filter { it.type == com.magstrem.core.model.MediaSourceType.ADDON }.associate { src ->
                    src.id to runCatching { libraries(src.id).mapNotNull { CatalogShelf.typeOf(it.kind) }.toSet() }.getOrNull()
                }
                TabSources.arrange(all, order, excluded, type, addonTypes)
            }

    private val poolLocks = com.magstrem.core.model.VodContentType.entries.associateWith { kotlinx.coroutines.sync.Mutex() }
    private val shuffle = SessionShuffle()

    /**
     * The titles a tab is built from, gathered from every source (each answering within 12 s, or left out), kept
     * for 10 minutes so the rows of one tab come from one fetch. Sources the viewer switched off for this type
     * (Settings → Playlists & sources) give nothing.
     */
    suspend fun vodPool(type: com.magstrem.core.model.VodContentType, refresh: Boolean = false): VodPool = poolLocks.getValue(type).withLock {
        val now = System.currentTimeMillis()
        val excluded = settings?.vodExcludedSources(type).orEmpty()
        pools[type]?.takeIf { !refresh && now - it.at < POOL_TTL_MS && it.excluded == excluded }?.pool?.let { return@withLock it }
        val mediaType = if (type == com.magstrem.core.model.VodContentType.SERIES) MediaType.SERIES else MediaType.MOVIE
        val perSource = coroutineScope {
            sources.all().filter { it.id !in excluded }.map { src ->
                async {
                    withTimeoutOrNull(12_000) {
                        val newest = runCatching { recentlyAdded(src.id, 24, mediaType) }.getOrDefault(emptyList())
                        val libs = runCatching { libraries(src.id) }.getOrDefault(emptyList()).filter { com.magstrem.core.model.VodContentType.of(it.kind) == type }.take(2)
                        val pages = libs.flatMap { l -> runCatching { page(src.id, l.id, 0, 60).items }.getOrDefault(emptyList()) }
                        newest to pages
                    } ?: (emptyList<MediaItem>() to emptyList())
                }
            }.awaitAll()
        }
        VodPool.of(type, perSource.flatMap { it.first }, perSource.flatMap { it.second }).also { pools[type] = Gathered(now, excluded, it) }
    }

    suspend fun getNewReleases(type: com.magstrem.core.model.VodContentType): List<MediaItem> = VodShelves.newReleases(vodPool(type))
    suspend fun getTopRated(type: com.magstrem.core.model.VodContentType): List<MediaItem> = VodShelves.topRated(vodPool(type))
    suspend fun getGenres(type: com.magstrem.core.model.VodContentType, max: Int = 4): List<String> = VodShelves.genres(vodPool(type), max)
    suspend fun getByGenre(type: com.magstrem.core.model.VodContentType, genre: String): List<MediaItem> = VodShelves.byGenre(vodPool(type), genre)

    /** Empty without a TMDB key: no source says what is trending, so the row is left out rather than made up. */
    suspend fun getTrending(type: com.magstrem.core.model.VodContentType): List<MediaItem> =
        metadata?.trending(isTv = type == com.magstrem.core.model.VodContentType.SERIES)?.let { VodShelves.trending(vodPool(type), it) }.orEmpty()

    /** The same shuffle for the whole session, per type. */
    suspend fun getRandomBatch(type: com.magstrem.core.model.VodContentType, size: Int): List<MediaItem> = shuffle.row(vodPool(type), size)

    // ---- Add-on catalogs: one row each ----

    /** Add-on catalogue pages in memory (the database keeps them too); bounded, dropped on trim. */
    private val catalogPages = com.magstrem.core.common.BoundedMap<String, Pair<Long, MediaPage>>(96)

    /**
     * One page of an add-on catalog. Kept in memory for an hour and stored on the TV (titles only), so after a restart
     * the rows appear at once: a stored page younger than 6 hours is used without asking the add-on; an older one is
     * fetched again (each request bounded to 20 s), and if the add-on does not answer the stored copy (up to a week old)
     * is shown rather than a Retry tile. Pages older than a week are deleted.
     */
    suspend fun catalogPage(sourceId: Long, libraryId: String, offset: Int, now: Long = System.currentTimeMillis()): MediaPage {
        val key = "$sourceId|$libraryId|$offset"
        catalogPages[key]?.takeIf { now - it.first < CATALOG_TTL_MS }?.let { return it.second }
        val stored = catalogCache?.let { d -> withContext(io) { runCatching { d.get(sourceId, libraryId, offset) }.getOrNull() } }
        val storedPage = stored?.let { CatalogPageCodec.decode(it.json) }?.let { it.copy(items = progress.attach(it.items)) }
        if (stored != null && storedPage != null && now - stored.fetchedAt in 0 until CATALOG_DISK_TTL_MS) {
            catalogPages[key] = stored.fetchedAt to storedPage
            return storedPage
        }
        val fresh = runCatching { withTimeoutOrNull(20_000) { page(sourceId, libraryId, offset, 30) } ?: throw java.io.IOException("The add-on did not answer in time") }
        fresh.getOrNull()?.let { page ->
            catalogPages[key] = now to page
            catalogCache?.let { d ->
                withContext(io) {
                    runCatching {
                        d.put(com.magstrem.core.database.CatalogPageEntity(sourceId, libraryId, offset, CatalogPageCodec.encode(page), now))
                        if (offset == 0) d.prune(now - CATALOG_KEEP_MS)
                    }
                }
            }
            return page
        }
        if (stored != null && storedPage != null && now - stored.fetchedAt < CATALOG_KEEP_MS) return storedPage
        throw fresh.exceptionOrNull() ?: java.io.IOException("The add-on did not answer")
    }

    /** Forgets an add-on's stored catalog pages (it was removed). */
    suspend fun forgetCatalogs(sourceId: Long) {
        catalogPages.removeKeysIf { it.startsWith("$sourceId|") }
        catalogCache?.let { d -> withContext(io) { runCatching { d.deleteSource(sourceId) } } }
    }

    /**
     * Every movie or series catalog of every add-on that is switched on for [type], each as its own shelf with its
     * first page (fetched in parallel). Catalogs of other types are skipped; rows the viewer hid are left out.
     */
    suspend fun catalogShelves(type: com.magstrem.core.model.VodContentType, hidden: Set<String> = emptySet()): List<CatalogShelf> = coroutineScope {
        val excluded = settings?.vodExcludedSources(type).orEmpty()
        // In the viewer's add-on order, so catalog rows follow it until rows are ordered by hand.
        val addons = runCatching { orderedAddons() }.getOrDefault(emptyList()).filter { it.id !in excluded }
        addons.flatMap { src ->
            val libs = runCatching { libraries(src.id) }.getOrDefault(emptyList())
            libs.filter { CatalogShelf.typeOf(it.kind) == type && CatalogShelf.idOf(src.id, it.id) !in hidden }.map { lib -> src to lib }
        }.map { (src, lib) ->
            async {
                val page = runCatching { catalogPage(src.id, lib.id, 0) }
                CatalogShelf(
                    CatalogShelf.idOf(src.id, lib.id), lib.name, src.name, src.id, lib.id, type,
                    items = page.getOrNull()?.items.orEmpty().filter { it.contentType == type }, nextOffset = page.getOrNull()?.nextOffset, failed = page.isFailure,
                )
            }
        }.awaitAll()
    }

    /** A row the editor lists: id, title, and the add-on it comes from (catalog rows only). */
    data class RowInfo(val id: String, val title: String, val addon: String? = null) {
        val isCatalog get() = id.startsWith("catalog:")
    }

    /**
     * Every row a tab can show, in the app's order, for the row editor: the app's own rows, the genre rows of the
     * gathered titles, and each add-on catalog (listed from the add-on's manifest; no catalog page is fetched).
     */
    suspend fun rowCatalogue(type: com.magstrem.core.model.VodContentType): List<RowInfo> = coroutineScope {
        val genres = async { runCatching { VodShelves.genres(vodPool(type)) }.getOrDefault(emptyList()) }
        val excluded = settings?.vodExcludedSources(type).orEmpty()
        val catalogRows = runCatching { orderedAddons() }.getOrDefault(emptyList()).filter { it.id !in excluded }.flatMap { src ->
            runCatching { libraries(src.id) }.getOrDefault(emptyList()).filter { CatalogShelf.typeOf(it.kind) == type }
                .map { RowInfo(CatalogShelf.idOf(src.id, it.id), it.name, src.name) }
        }
        val builtIn = BuiltInRows.all(type).map { RowInfo(it.first, it.second) }
        // Genre rows sit between "Picks for you" and "In 4K", as on the page.
        val split = builtIn.indexOfFirst { it.id == "uhd" }
        builtIn.take(split) + genres.await().map { RowInfo("genre:$it", it) } + builtIn.drop(split) + catalogRows
    }

    /** Installed add-ons in the viewer's order of preference (Settings → Media sources); unordered ones after, as added. */
    suspend fun orderedAddons(): List<com.magstrem.core.model.MediaSourceInfo> {
        val addons = sources.all().filter { it.type == com.magstrem.core.model.MediaSourceType.ADDON }
        val order = settings?.addonOrder?.first().orEmpty()
        return com.magstrem.core.model.RowLayout.arrange(addons, order.map { it.toString() }) { it.id.toString() }
    }

    /** Forget the gathered titles (sources added, removed or switched off); Random keeps its seeds. */
    fun clearVodPools() { pools.clear(); shuffle.reset(); catalogPages.clear() }

    override val trimName = "On-demand catalogue snapshots"
    /** Low memory: drop catalogue pages (the database has them). In the background: also the catalogue snapshots. */
    override fun trim(level: com.magstrem.core.common.TrimLevel) {
        if (level.atLeast(com.magstrem.core.common.TrimLevel.LOW)) catalogPages.clear()
        if (level.atLeast(com.magstrem.core.common.TrimLevel.BACKGROUND)) { pools.clear(); shuffle.reset() }
    }

    suspend fun libraries(sourceId: Long): List<MediaLibrary> = guarded(sourceId) { sources.client(sourceId).libraries() }

    suspend fun page(sourceId: Long, libraryId: String, offset: Int, limit: Int = 60): MediaPage = guarded(sourceId) {
        val p = sources.client(sourceId).items(libraryId, offset, limit)
        p.copy(items = progress.attach(p.items))
    }

    suspend fun children(item: MediaItem): List<MediaItem> = guarded(item.key.sourceId) {
        progress.attach(sources.client(item.key.sourceId).children(item))
    }

    suspend fun item(key: MediaKey): MediaItem {
        if (key.sourceId == MediaKey.RECORDINGS_SOURCE) return recordingItem(key)
        if (key.sourceId == MediaKey.CATCHUP_SOURCE) return catchupItem(key)
        return remoteItem(key)
    }

    private suspend fun remoteItem(key: MediaKey): MediaItem = guarded(key.sourceId) {
        val item = sources.client(key.sourceId).item(key.itemId)
        item.copy(progress = progress.resolve(item))
    }

    suspend fun recentlyAdded(sourceId: Long, limit: Int = 20): List<MediaItem> = guarded(sourceId) {
        progress.attach(sources.client(sourceId).recentlyAdded(limit))
    }

    /** Newest films or series only ([type] MOVIE or SERIES). */
    suspend fun recentlyAdded(sourceId: Long, limit: Int, type: MediaType): List<MediaItem> = guarded(sourceId) {
        progress.attach(sources.client(sourceId).recentlyAdded(limit, type))
    }

    /**
     * Other films and series from the same source, closest in genre first. This is the viewer's own library
     * ordered by overlap, not a recommendation service; empty when the source is unreachable.
     */
    suspend fun related(item: MediaItem, limit: Int = 14): List<MediaItem> {
        if (item.key.sourceId == MediaKey.RECORDINGS_SOURCE) return emptyList()
        val pool = runCatching { recentlyAdded(item.key.sourceId, 60) }.getOrDefault(emptyList())
        val genres = item.genres.mapTo(HashSet()) { it.lowercase() }
        return pool.asSequence()
            .filter { it.key != item.key && it.key != item.seriesKey && (it.type == MediaType.MOVIE || it.type == MediaType.SERIES) }
            .sortedWith(compareByDescending<MediaItem> { c -> c.genres.count { it.lowercase() in genres } }.thenByDescending { it.serverRating ?: 0.0 })
            .take(limit).toList()
    }

    /**
     * Trailers for [item]: its source's own (trailer files, played here) and [known] (from the metadata provider),
     * files first, each once. A source that does not answer within 8 s gives none.
     */
    suspend fun trailers(item: MediaItem, known: List<com.magstrem.core.model.Trailer> = emptyList()): List<com.magstrem.core.model.Trailer> {
        val own = if (item.key.sourceId < 0) emptyList() else withTimeoutOrNull(8_000) {
            runCatching { guarded(item.key.sourceId) { sources.client(item.key.sourceId).trailers(item) } }.getOrDefault(emptyList())
        }.orEmpty()
        return com.magstrem.core.model.Trailer.ordered(own + known)
    }

    /** Calendar: upcoming episodes from every source that offers them, soonest first (slow sources skipped after 8 s). */
    suspend fun upcoming(now: Long = System.currentTimeMillis()): List<MediaItem> = withContext(io) {
        val all = sources.all()
        coroutineScope {
            all.map { s -> async { withTimeoutOrNull(8_000) { runCatching { sources.client(s.id).upcoming() }.getOrDefault(emptyList()) }.orEmpty() } }
                .awaitAll().flatten()
        }.filter { (it.premiereAt ?: 0) > now - 12 * 3_600_000L }.sortedBy { it.premiereAt }
    }

    /** Searches every source in parallel; a slow or offline source is skipped after 8 s, not awaited forever. */
    suspend fun search(query: String): List<MediaItem> = withContext(io) {
        val all = sources.all()
        coroutineScope {
            all.map { s -> async { withTimeoutOrNull(8_000) { runCatching { sources.client(s.id).search(query) }.getOrDefault(emptyList()) }.orEmpty() } }
                .awaitAll().flatten()
        }.let { progress.attach(it) }
    }

    /** Builds a player request, starting at the resume position unless [fromStart]. */
    /** A catch-up key's parts: playlist, start, stop, channel remote id. */
    private fun catchupParts(key: MediaKey): CatchupParts {
        val p = key.itemId.split(':', limit = 4)
        require(p.size == 4) { "Not a catch-up item" }
        return CatchupParts(p[0].toLong(), p[1].toLong(), p[2].toLong(), p[3])
    }

    private data class CatchupParts(val playlistId: Long, val start: Long, val stop: Long, val remoteId: String)

    /** A past programme as a playable item: its guide title and description, the channel as series title. */
    private suspend fun catchupItem(key: MediaKey): MediaItem {
        val c = catchupParts(key)
        val channel = channels.channelByRemoteId(c.playlistId, c.remoteId)
        val programme = runCatching { epg.guide(c.playlistId, listOf(c.remoteId), c.start, c.start + 1)[c.remoteId]?.firstOrNull { it.startMillis == c.start } }.getOrNull()
        return MediaItem(
            key = key, type = MediaType.VIDEO, title = programme?.title ?: channel?.name ?: "Catch-up",
            overview = programme?.description, seriesTitle = channel?.name, posterUrl = programme?.iconUrl ?: channel?.logoUrl,
        )
    }

    suspend fun playback(item: MediaItem, fromStart: Boolean): PlaybackRequest {
        if (item.key.sourceId == MediaKey.CATCHUP_SOURCE) {
            val c = catchupParts(item.key)
            return channels.catchupRequest(c.playlistId, c.remoteId, c.start, c.stop)
        }
        if (item.key.sourceId == MediaKey.RECORDINGS_SOURCE) {
            val file = withContext(io) { recordings.get(item.key.itemId.toLong())?.filePath?.let(::File) }
                ?.takeIf { it.isFile } ?: throw IllegalStateException("The recording file is missing (storage removed?)")
            return PlaybackRequest(channelId = -1, url = file.toURI().toString(), headers = emptyMap(), userAgent = null, isLive = false)
        }
        return remotePlayback(item, fromStart)
    }

    /** A DVR recording presented as a playable video. */
    private suspend fun recordingItem(key: MediaKey): MediaItem = withContext(io) {
        val r = recordings.get(key.itemId.toLong()) ?: throw IllegalStateException("Recording was deleted")
        MediaItem(
            key = key, type = MediaType.VIDEO, title = listOfNotNull(r.title, r.episode).metaLine(),
            overview = listOfNotNull(r.channelName, r.description).joinToString(". "), runtimeMs = r.recordedMs.takeIf { it > 0 },
        )
    }

    private suspend fun remotePlayback(item: MediaItem, fromStart: Boolean): PlaybackRequest = guarded(item.key.sourceId) {
        val stream = sources.client(item.key.sourceId).stream(item)
        val resume = if (fromStart) null else (item.progress ?: progress.resolve(item))
        val start = resume?.takeIf { !it.completed && it.positionMs >= WatchProgress.MIN_RESUME_MS }?.positionMs ?: 0
        PlaybackRequest(channelId = -1, url = stream.url, headers = stream.headers, userAgent = null, isLive = stream.isLive, startPositionMs = if (stream.isLive) 0 else start, subtitles = stream.subtitles)
    }

    /** Seek-preview thumbnails need a second read of the file; not for single-connection IPTV accounts. */
    suspend fun previewsAllowed(item: MediaItem): Boolean =
        // Local recordings yes; catch-up no: a second read would be a second stream on the IPTV account.
        item.key.sourceId == MediaKey.RECORDINGS_SOURCE || item.key.sourceId >= 0 && runCatching { sources.client(item.key.sourceId).allowsParallelReads }.getOrDefault(false)

    /**
     * Server-side transcode of [item] starting at [positionMs], for files the device failed to decode.
     * Null when the source cannot transcode (SMB shares, Xtream, local recordings).
     */
    suspend fun transcode(item: MediaItem, positionMs: Long): PlaybackRequest? {
        if (item.key.sourceId < 0) return null
        return guarded(item.key.sourceId) {
            val stream = sources.client(item.key.sourceId).transcode(item) ?: return@guarded null
            PlaybackRequest(channelId = -1, url = stream.url, headers = stream.headers, userAgent = null, isLive = false, startPositionMs = positionMs)
        }
    }

    /** Runs a source call off the main thread and records/clears the source's last error. */
    private suspend fun <T> guarded(sourceId: Long, block: suspend () -> T): T = withContext(io) {
        try {
            block().also { sources.setError(sourceId, null) }
        } catch (e: Exception) {
            sources.setError(sourceId, e.message)
            throw e
        }
    }
}
