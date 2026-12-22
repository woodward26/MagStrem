package com.magstrem.core.data

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.database.ChannelDao
import com.magstrem.core.database.EpgChannelEntity
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.EpgMappingEntity
import com.magstrem.core.database.EpgSourceEntity
import com.magstrem.core.database.PlaylistDao
import com.magstrem.core.database.ProgrammeEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.matching.ChannelDescriptor
import com.magstrem.core.matching.EpgMatcher
import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgChannelOption
import com.magstrem.core.model.ProgrammeHit
import com.magstrem.core.model.EpgMappingStatus
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.EpgSource
import com.magstrem.core.model.EpgSuggestion
import com.magstrem.core.model.NowNext
import com.magstrem.data.xmltv.XmltvParser
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [unchanged]: the server said the guide had not changed (HTTP 304), so the stored one was kept as is. [hasWorked]: this
 * source delivered a guide before, so a failure is likely a passing one.
 */
data class EpgRefreshResult(
    val sourceId: Long, val programmes: Int, val error: String?, val unchanged: Boolean = false, val retryOverHttp1: Boolean = false, val hasWorked: Boolean = false,
)

/** A guide is downloaded in full at least this often, even when its server keeps answering "not modified". */
private const val FULL_DOWNLOAD_EVERY_MS = 24 * 3_600_000L

/** What a guide address delivered when tested ([EpgRepository.testGuideUrl]). */
data class GuideTestResult(val ok: Boolean, val channels: Int, val programmes: Int, val message: String)

/** Reads at most [limit] bytes, then reports the end of the stream. */
internal class LimitedInputStream(input: java.io.InputStream, private var limit: Long) : java.io.FilterInputStream(input) {
    override fun read(): Int = if (limit <= 0) -1 else super.read().also { if (it >= 0) limit-- }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (limit <= 0) return -1
        val n = super.read(b, off, minOf(len.toLong(), limit).toInt())
        if (n > 0) limit -= n
        return n
    }
}

@Singleton
class EpgRepository @Inject constructor(
    private val epgDao: EpgDao,
    private val playlistDao: PlaylistDao,
    private val channelDao: ChannelDao,
    private val secrets: SecretStore,
    private val settings: SettingsRepository,
    private val fetcher: HttpFetcher,
    private val parser: XmltvParser,
    private val xtream: XtreamClient,
    private val profiles: ProfileRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : com.magstrem.core.common.Trimmable {
    fun observeSources(): Flow<List<EpgSource>> = epgDao.observeSources().map { list ->
        list.map { EpgSource(it.id, it.name, it.url?.let(Redaction::url) ?: "Provider guide (Xtream)", it.enabled, it.lastRefreshedAt, it.lastError, it.playlistId) }
    }

    /**
     * [observeSources] with what each one actually delivers: programmes stored, and for a playlist's own guide
     * how many of its channels are linked to guide data. Counted when the source list changes (a refresh
     * finishing updates it), not on every programme write.
     */
    fun observeSourcesWithStats(): Flow<List<EpgSource>> = observeSources().map { list ->
        withContext(io) {
            val programmes = runCatching { epgDao.programmeCounts().associate { it.sourceId to it.n } }.getOrDefault(emptyMap())
            val matched = runCatching { epgDao.matchedChannelCounts().associate { it.sourceId to it.n } }.getOrDefault(emptyMap())
            val totals = runCatching { playlistDao.getAll().associate { it.id to channelDao.countForPlaylist(it.id) } }.getOrDefault(emptyMap())
            list.map { s ->
                s.copy(
                    programmes = programmes[s.id] ?: 0,
                    matchedChannels = s.playlistId?.let { matched[it] ?: 0 },
                    playlistChannels = s.playlistId?.let { totals[it] },
                )
            }
        }
    }

    fun observeSuggestions(): Flow<List<EpgSuggestion>> = epgDao.observeSuggestions().map { rows ->
        rows.map { EpgSuggestion(it.playlistId, it.remoteId, it.channelName, it.xmltvId, it.epgNames?.substringBefore('\n'), it.confidence, it.reason) }
    }

    suspend fun addSource(name: String, url: String): Long = withContext(io) {
        epgDao.insertSource(EpgSourceEntity(name = name.trim().ifEmpty { "Guide" }, url = url.trim(), playlistId = null))
    }

    suspend fun deleteSource(id: Long) = withContext(io) { epgDao.deleteSource(id) }

    suspend fun setSourceEnabled(id: Long, enabled: Boolean) = withContext(io) { epgDao.setSourceEnabled(id, enabled) }

    /**
     * Checks a guide address without storing anything: downloads the first part (at most [TEST_BYTES]) and
     * reads it as XMLTV. Says whether it answered, and how many channels and programmes that part holds.
     */
    suspend fun testGuideUrl(url: String, userAgent: String? = null): GuideTestResult = withContext(io) {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return@withContext GuideTestResult(false, 0, 0, "That is not a web address (it must start with http:// or https://)")
        }
        var channels = 0
        var programmes = 0
        try {
            fetcher.fetch(clean, userAgent) { stream ->
                // A cut-off sample ends in a parse error by design; what was read before it is what counts.
                runCatching { parser.parse(LimitedInputStream(stream, TEST_BYTES), null, 0, null, { channels++ }, { programmes++ }) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            return@withContext GuideTestResult(false, 0, 0, "The server answered with an error (HTTP ${e.code})")
        } catch (e: Exception) {
            return@withContext GuideTestResult(false, 0, 0, "Could not reach it: ${Redaction.text(e.message ?: e.javaClass.simpleName)}")
        }
        if (channels == 0 && programmes == 0) GuideTestResult(false, 0, 0, "It answered, but what it sent is not an XMLTV guide")
        else GuideTestResult(true, channels, programmes, "Works: ${"%,d".format(channels)} channels and ${"%,d".format(programmes)} programmes in the first part")
    }

    /** [testGuideUrl] for a stored source (Xtream guides resolve their address from the saved login). */
    suspend fun testSource(id: Long): GuideTestResult = withContext(io) {
        val source = epgDao.source(id) ?: return@withContext GuideTestResult(false, 0, 0, "This guide source no longer exists")
        val url = runCatching { resolveUrl(source) }.getOrNull() ?: return@withContext GuideTestResult(false, 0, 0, "No guide address is available for this source")
        testGuideUrl(url, source.playlistId?.let { playlistDao.get(it)?.userAgent })
    }

    /**
     * Makes [url] a guide source of the playlist (reusing it when it is already one, switched on), and switches
     * off that playlist's other address sources that failed, so the next refresh reads the new one. Returns its id.
     */
    suspend fun useGuideUrl(playlistId: Long, url: String): Long = withContext(io) {
        val clean = url.trim()
        val existing = epgDao.sourcesForPlaylist(playlistId)
        val id = existing.firstOrNull { it.url == clean }?.also { epgDao.setSourceEnabled(it.id, true) }?.id
            ?: epgDao.insertSource(EpgSourceEntity(name = "${playlistDao.get(playlistId)?.name ?: "Playlist"} guide", url = clean, playlistId = playlistId))
        existing.filter { it.id != id && it.url != null && it.lastError != null }.forEach { epgDao.setSourceEnabled(it.id, false) }
        id
    }

    /** Whether any guide source is due for an update by itself (see [dueSources]). */
    suspend fun needsRefresh(now: Long = System.currentTimeMillis(), aheadMs: Long = AHEAD_MS): Boolean = withContext(io) { dueSources(now, aheadMs).isNotEmpty() }

    /**
     * The guide sources to update without being asked, each on its own account: the stored guide is what the app shows,
     * so a source is left alone until its time has come, however often the app is opened.
     * - Never downloaded: now.
     * - Its server can say "not modified" (which costs next to nothing): every [CHECK_EVERY_MS]. Any other sends the
     *   whole guide each time: about once a day ([DOWNLOAD_EVERY_MS]).
     * - Runs out within [aheadMs] (live games and the guide need what is on next): sooner, but not more often than
     *   [RUNS_OUT_EVERY_MS], for providers that only ever list the next few hours.
     * - Failed: again after [FAILED_EVERY_MS], or at once when [retry].
     */
    private suspend fun dueSources(now: Long, aheadMs: Long = AHEAD_MS, retry: Boolean = false): List<EpgSourceEntity> {
        val sources = epgDao.enabledSources()
        if (sources.isEmpty()) return emptyList()
        val ends = epgDao.guideEnds().associate { it.sourceId to it.endMillis }
        return sources.filter { s ->
            val failedAt = s.lastFailedAt
            if (s.lastError != null && failedAt != null) {
                if (retry) return@filter true
                if (now - failedAt < FAILED_EVERY_MS) return@filter false
            }
            val age = now - (s.lastRefreshedAt ?: return@filter true)
            val every = if (settings.epgValidators(s.id) != null) CHECK_EVERY_MS else DOWNLOAD_EVERY_MS
            age > every || age > RUNS_OUT_EVERY_MS && (ends[s.id] ?: 0L) < now + aheadMs
        }
    }

    /** Changes whenever a guide refresh finishes (or a source is added or removed). */
    val updates: Flow<List<Pair<Long, Long?>>> get() = epgDao.observeSources().map { list -> list.map { it.id to it.lastRefreshedAt } }

    /**
     * How far back programmes are kept: six hours, or as far as the longest catch-up archive among the
     * viewer's channels reaches (at most a week), so past programmes can be found and played.
     */
    private suspend fun keepPastMs(): Long = maxOf(KEEP_PAST_MS, runCatching { channelDao.maxCatchupDays() }.getOrDefault(0).coerceIn(0, 7) * DAY_MS)

    /**
     * One refresh at a time. Each stores a new copy of the guide and then drops every other copy: two at once (the
     * scheduled one, overdue after a night in standby, and the one at app start) dropped each other's half-written rows.
     */
    private val refreshing = kotlinx.coroutines.sync.Mutex()

    /** Refreshes every enabled source. [onProgress] gets a short line for the viewer ("Reading … 40,000 programmes"). */
    suspend fun refreshAll(onProgress: suspend (String) -> Unit = {}): List<EpgRefreshResult> = withContext(io) {
        refreshing.withLock { refresh(epgDao.enabledSources(), onProgress) }
    }

    /** Refreshes only the sources whose time has come ([dueSources]); empty when there are none. [retry]: also those that just failed. */
    suspend fun refreshDue(now: Long = System.currentTimeMillis(), retry: Boolean = false, onProgress: suspend (String) -> Unit = {}): List<EpgRefreshResult> = withContext(io) {
        refreshing.withLock {
            val due = dueSources(now, retry = retry)
            if (due.isEmpty()) emptyList() else refresh(due, onProgress)
        }
    }

    private suspend fun refresh(sources: List<EpgSourceEntity>, onProgress: suspend (String) -> Unit): List<EpgRefreshResult> {
        val results = sources.map { s -> refresh(s, onProgress).copy(hasWorked = s.lastRefreshedAt != null) }
        onProgress("Matching channels to the guide…")
        // Housekeeping after the new guide is live: a failure here must not turn a good refresh into a failed one.
        runCatching { epgDao.pruneEndedBefore(System.currentTimeMillis() - keepPastMs()) }.onFailure { if (it is CancellationException) throw it; Log.w(TAG, "EPG prune failed: ${it.javaClass.simpleName}") }
        runCatching { epgDao.prunePanelListings(System.currentTimeMillis() - KEEP_LISTINGS_MS, KEEP_LISTINGS) }.onFailure { if (it is CancellationException) throw it }
        runCatching { rematchAll() }.onFailure { if (it is CancellationException) throw it; Log.w(TAG, "EPG rematch failed: ${it.javaClass.simpleName}") }
        return results
    }

    /** A guide whose server broke the download over HTTP/2 is fetched again at once, over HTTP/1.1. */
    private suspend fun refresh(source: EpgSourceEntity, onProgress: suspend (String) -> Unit = {}): EpgRefreshResult {
        val first = refreshOnce(source, onProgress)
        if (!first.retryOverHttp1) return first
        Log.i(TAG, "EPG source ${source.id}: HTTP/2 download broken; trying again over HTTP/1.1")
        return refreshOnce(source, onProgress)
    }

    private suspend fun refreshOnce(source: EpgSourceEntity, onProgress: suspend (String) -> Unit = {}): EpgRefreshResult {
        val generation = maxOf(System.nanoTime(), source.activeGeneration + 1)
        val prefs = settings.current()
        val now = System.currentTimeMillis()
        val window = XmltvParser.Window(now - keepPastMs(), now + prefs.epgDaysAhead * DAY_MS)
        return try {
            val url = resolveUrl(source) ?: throw IllegalStateException("No guide URL available for this source")
            val ua = source.playlistId?.let { playlistDao.get(it)?.userAgent }
            onProgress("Downloading ${source.name}…")
            var read = 0
            var lastShown = 0
            // Ask the server whether the guide changed since the last full download (ETag / Last-Modified); a 304
            // keeps the stored guide and costs one request. A full download still happens at least daily, so the
            // days-ahead window moves on even when the file itself does not change.
            val known = settings.epgValidators(source.id)?.takeIf { (at, _) -> source.lastRefreshedAt != null && now - at < FULL_DOWNLOAD_EVERY_MS }
                ?.second?.let(com.magstrem.core.data.Validators::decode)
            val fetched = fetcher.fetchIfChanged(url, ua, known) { stream ->
                pipeBatched<Any, XmltvParser.Report>(
                    batchSize = 1_000,
                    produce = { emit -> parser.parse(stream, window, prefs.epgTimeShiftMinutes, null, emit, emit) },
                    consume = { batch ->
                        val channels = batch.filterIsInstance<EpgChannel>()
                        val programmes = batch.filterIsInstance<EpgProgramme>()
                        if (channels.isNotEmpty()) epgDao.insertChannels(channels.distinctBy { it.id }.map { EpgChannelEntity(source.id, it.id, generation, it.displayNames.joinToString("\n"), it.iconUrl) })
                        if (programmes.isNotEmpty()) epgDao.insertProgrammes(programmes.map { it.toEntity(source.id, generation) })
                        read += programmes.size
                        if (read - lastShown >= 10_000 || lastShown == 0 && read > 0) {
                            lastShown = read
                            onProgress("Reading ${source.name}: ${"%,d".format(read)} programmes")
                        }
                    },
                )
            }
            if (fetched is com.magstrem.core.data.Conditional.NotModified) {
                epgDao.discardGeneration(source.id, generation)
                epgDao.markSourceFresh(source.id, now)
                Log.i(TAG, "EPG source ${source.id}: unchanged (HTTP 304)")
                return EpgRefreshResult(source.id, 0, null, unchanged = true)
            }
            fetched as com.magstrem.core.data.Conditional.Fetched
            val report = fetched.value
            if (report.programmes == 0 && report.channels == 0) {
                epgDao.discardGeneration(source.id, generation)
                throw IllegalStateException("Guide contained no channels or programmes")
            }
            epgDao.activateGeneration(source.id, generation, System.currentTimeMillis())
            // Only a guide that was stored in full may later be answered with "not modified".
            settings.setEpgValidators(source.id, now, fetched.validators?.encode())
            Log.i(TAG, "EPG source ${source.id}: ${report.channels} channels, ${report.programmes} programmes (${report.outsideWindow} outside window, ${report.malformed} malformed)")
            EpgRefreshResult(source.id, report.programmes, null)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { epgDao.discardGeneration(source.id, generation) }
            throw e
        } catch (e: Exception) {
            epgDao.discardGeneration(source.id, generation)
            val msg = Redaction.text(e.message ?: e.javaClass.simpleName)
            Log.w(TAG, "EPG source ${source.id} failed: $msg")
            epgDao.setSourceError(source.id, msg, System.currentTimeMillis())
            EpgRefreshResult(source.id, 0, msg, retryOverHttp1 = e is Http2FallbackException)
        }
    }

    /** The guide address a playlist's first enabled guide source uses (for diagnostics; never shown or logged). */
    suspend fun guideUrlFor(playlistId: Long): String? = withContext(io) {
        epgDao.enabledSources().filter { it.playlistId == playlistId || it.playlistId == null }.firstNotNullOfOrNull { resolveUrl(it) }
    }

    private suspend fun resolveUrl(source: EpgSourceEntity): String? {
        source.url?.let { return it }
        val playlistId = source.playlistId ?: return null
        return secrets.xtreamCredentials(playlistId)?.let(xtream::xmltvUrl)
    }

    /**
     * Re-links every playlist channel to guide channels. User decisions (CONFIRMED, MANUAL) are never
     * overwritten, and a REJECTED pair is not re-suggested.
     */
    suspend fun rematchAll() = withContext(io) {
        val guide = epgDao.activeChannels()
        if (guide.isEmpty()) return@withContext
        val sourcesById = guide.groupBy({ it.xmltvId }, { it.sourceId })
        val matcher = EpgMatcher(guide.distinctBy { it.xmltvId }.map { EpgChannel(it.xmltvId, it.displayNames.split('\n'), it.iconUrl) })
        val now = System.currentTimeMillis()
        for (playlist in playlistDao.getAll()) {
            val ownSources = epgDao.sourcesForPlaylist(playlist.id).map { it.id }.toSet()
            val existing = epgDao.mappings(playlist.id).associateBy { it.remoteId }
            val updates = channelDao.matchDescriptors(playlist.id).mapNotNull { d ->
                val prev = existing[d.remoteId]
                if (prev != null && prev.status in KEEP) return@mapNotNull null
                val m = matcher.match(ChannelDescriptor(d.remoteId, d.name, d.tvgId, d.tvgName, d.logoUrl)) ?: return@mapNotNull null
                if (prev?.status == EpgMappingStatus.REJECTED.name && prev.xmltvId == m.epgChannelId) return@mapNotNull null
                val candidates = sourcesById[m.epgChannelId].orEmpty()
                val sourceId = candidates.firstOrNull { it in ownSources } ?: candidates.first()
                EpgMappingEntity(playlist.id, d.remoteId, sourceId, m.epgChannelId, m.confidence, m.status.name, m.reason, now)
            }
            updates.chunked(500).forEach { epgDao.upsertMappings(it) }
            Log.i(TAG, "Playlist ${playlist.id}: ${updates.count { it.status != EpgMappingStatus.SUGGESTED.name }} channels linked, ${updates.count { it.status == EpgMappingStatus.SUGGESTED.name }} suggestions")
        }
    }

    suspend fun confirm(playlistId: Long, remoteId: String) = withContext(io) {
        epgDao.setMappingStatus(playlistId, remoteId, EpgMappingStatus.CONFIRMED.name, System.currentTimeMillis())
    }

    suspend fun reject(playlistId: Long, remoteId: String) = withContext(io) {
        epgDao.setMappingStatus(playlistId, remoteId, EpgMappingStatus.REJECTED.name, System.currentTimeMillis())
    }

    // ---- The viewer's guide time corrections ([com.magstrem.core.model.GuideFixes]) ----
    // Programmes are stored as the guide gave them; every read below moves them by the playlist's (or the channel's
    // own) offset, and widens its time window to match, so the guide, the player, reminders, recordings and catch-up
    // all see the same corrected times.

    private suspend fun fixes(): com.magstrem.core.model.GuideFixes = settings.current().guideFixes

    private fun EpgProgramme.shifted(ms: Long) = if (ms == 0L) this else copy(startMillis = startMillis + ms, stopMillis = stopMillis + ms)

    suspend fun nowNext(playlistId: Long, remoteId: String, now: Long = System.currentTimeMillis()): NowNext = withContext(io) {
        val off = fixes().offsetMillis(playlistId, remoteId)
        val list = epgDao.upcoming(playlistId, remoteId, now - off, 2).map { it.toModel().shifted(off) }
            .ifEmpty { panelListing(playlistId, listOf(remoteId)) { now + 3_600_000L }[remoteId].orEmpty().map { it.shifted(off) }.filter { it.stopMillis > now }.take(2) }
        val current = list.firstOrNull()?.takeIf { it.isAiringAt(now) }
        NowNext(current, if (current != null) list.getOrNull(1) else list.firstOrNull())
    }

    suspend fun upcoming(playlistId: Long, remoteId: String, limit: Int = 12): List<EpgProgramme> = withContext(io) {
        val off = fixes().offsetMillis(playlistId, remoteId)
        epgDao.upcoming(playlistId, remoteId, System.currentTimeMillis() - off, limit).map { it.toModel().shifted(off) }
    }

    /** Current programme title per channel remoteId, for list rows. One query per playlist. */
    suspend fun nowPlaying(playlistId: Long, now: Long = System.currentTimeMillis()): Map<String, EpgProgramme> = withContext(io) {
        val f = fixes()
        val playlistOff = (f.playlistOffsets[playlistId] ?: 0) * 60_000L
        val base = epgDao.nowPlaying(playlistId, now - playlistOff).associate { it.remoteId to EpgProgramme(it.remoteId, it.startMillis, it.stopMillis, it.title).shifted(playlistOff) }
        // Channels with an offset of their own are read again at their own time.
        val own = f.channelOffsets.keys.filter { it.startsWith("$playlistId:") }.map { it.removePrefix("$playlistId:") }
        if (own.isEmpty()) return@withContext base
        base + own.mapNotNull { rid -> nowNext(playlistId, rid, now).now?.let { rid to it } }
    }

    /** Programmes overlapping [from, to) keyed by channel remoteId; chunked below SQLite's variable limit. */
    suspend fun guide(playlistId: Long, remoteIds: List<String>, from: Long, to: Long): Map<String, List<EpgProgramme>> = withContext(io) {
        val stored = storedGuide(playlistId, remoteIds, from, to)
        // Xtream accounts: channels the downloaded guide has nothing for are filled from the panel's own
        // per-channel listing, so a broken or partial xmltv.php still leaves a usable guide.
        val missing = remoteIds.distinct().filter { stored[it].isNullOrEmpty() }
        if (missing.isEmpty()) return@withContext stored
        stored + panelGuide(playlistId, missing, from, to)
    }

    /**
     * Xtream accounts only: programmes for channels the downloaded guide has nothing for, from the panel's own
     * per-channel listing (network; empty for other playlists). Channels the panel could not answer for are
     * left out, so the caller can try them again later.
     */
    suspend fun panelGuide(playlistId: Long, remoteIds: List<String>, from: Long, to: Long): Map<String, List<EpgProgramme>> = withContext(io) {
        val f = fixes()
        panelListing(playlistId, remoteIds) { rid -> to - f.offsetMillis(playlistId, rid) }.mapValues { (rid, l) ->
            val off = f.offsetMillis(playlistId, rid)
            l.map { it.shifted(off) }.filter { it.stopMillis > from && it.startMillis < to }
        }.filterValues { it.isNotEmpty() }
    }

    /** Panels' now and next by channel, and their archive listings for the catch-up guide; both kept over a restart. */
    private val nowListings = PanelListings(epgDao, PanelListings.NOW, memoryEntries = 300)
    private val archiveListings = PanelListings(epgDao, PanelListings.ARCHIVE, memoryEntries = 40)

    override val trimName = "Guide side-panel answers"
    override fun trim(level: com.magstrem.core.common.TrimLevel) { nowListings.trim(); archiveListings.trim() }

    /**
     * The catch-up guide's programmes for channel [remoteId] in [from, to): the stored guide, and, when it does not
     * reach back to [from] (most guides list only from today on, or the app was not running on that day), what an
     * Xtream panel's own archive listing for [archiveRemoteId] (the version of the channel that keeps the archive) has
     * before the stored programmes begin. Other playlists have no such listing: the stored guide only.
     */
    suspend fun catchupListing(playlistId: Long, remoteId: String, archiveRemoteId: String, from: Long, to: Long, panel: Boolean = true): List<EpgProgramme> = withContext(io) {
        val stored = guide(playlistId, listOf(remoteId), from, to)[remoteId].orEmpty().filterNot { it.synthetic }
        val firstStored = stored.minOfOrNull { it.startMillis } ?: Long.MAX_VALUE
        if (!panel || !needsArchive(stored, from, to)) return@withContext stored
        val off = fixes().offsetMillis(playlistId, archiveRemoteId)
        val archive = panelArchive(playlistId, archiveRemoteId, from - off, to - off).map { it.shifted(off) }
            .filter { it.stopMillis > from && it.startMillis < to && it.stopMillis <= firstStored }
        (archive + stored).sortedBy { it.startMillis }
    }

    /**
     * Whether [stored] (the stored guide for a window from [from] to [to]) leaves part of the window's aired time
     * unlisted, so the panel's archive listing is worth asking for: something in the window has aired and the stored
     * guide starts more than [ARCHIVE_GAP_MS] after the window.
     */
    fun needsArchive(stored: List<EpgProgramme>, from: Long, to: Long, now: Long = System.currentTimeMillis()): Boolean {
        val firstStored = stored.minOfOrNull { it.startMillis } ?: Long.MAX_VALUE
        return from < minOf(to, now) && firstStored > from + ARCHIVE_GAP_MS
    }

    /**
     * An Xtream panel's archive listing for one channel, for the window from [from] to [to]; empty for other playlists.
     * It is kept: a day that was over when the panel answered does not change, so it is not asked again. Hours aired since
     * then are, at most every half hour. When the panel does not answer, what is kept still does.
     */
    private suspend fun panelArchive(playlistId: Long, remoteId: String, from: Long, to: Long): List<EpgProgramme> {
        val now = System.currentTimeMillis()
        val kept = archiveListings.get(playlistId, listOf(remoteId))[remoteId]
        val known = kept?.programmes.orEmpty()
        if (kept != null && (now - kept.at < PANEL_TTL_MS || kept.at >= to && known.any { it.stopMillis > from && it.startMillis < to })) return known
        val streamId = remoteId.toLongOrNull() ?: return known
        val creds = runCatching { secrets.xtreamCredentials(playlistId) }.getOrNull() ?: return known
        val answer = runCatching { xtream.archiveEpg(creds, streamId) }.getOrNull() ?: return known
        val fresh = answer.map { e -> EpgProgramme(channelId = remoteId, startMillis = e.startMillis, stopMillis = e.stopMillis, title = e.title, description = e.description) }
        // Days the panel has stopped listing stay as long as any archive reaches back.
        val first = fresh.minOfOrNull { it.startMillis } ?: Long.MAX_VALUE
        val all = (known.filter { it.stopMillis <= first } + fresh).filter { it.stopMillis > now - KEEP_LISTINGS_MS && it.startMillis < now + DAY_MS }
        archiveListings.put(playlistId, remoteId, now, all)
        return all
    }

    /**
     * Now and next from an Xtream panel's `get_short_epg`, for channels without downloaded guide data. Only for
     * Xtream playlists (empty otherwise); at most [MAX_PANEL_CHANNELS] channels per call, four requests at a
     * time. An answer is kept, also over a restart: used as it is for half an hour, and up to [LISTING_REUSE_MS] while it
     * covers the time asked for ([until], by channel). When the panel does not answer, one that still runs is shown.
     */
    private suspend fun panelListing(playlistId: Long, remoteIds: List<String>, until: (String) -> Long): Map<String, List<EpgProgramme>> {
        val creds = runCatching { secrets.xtreamCredentials(playlistId) }.getOrNull() ?: return emptyMap()
        val now = System.currentTimeMillis()
        val result = HashMap<String, List<EpgProgramme>>()
        val kept = nowListings.get(playlistId, remoteIds)
        val toFetch = remoteIds.mapNotNull { id ->
            val k = kept[id]
            val end = k?.programmes?.maxOfOrNull { it.stopMillis } ?: 0L
            if (k != null && (now - k.at < PANEL_TTL_MS || now - k.at < LISTING_REUSE_MS && end >= until(id))) { result[id] = k.programmes; null }
            else {
                if (k != null && end > now) result[id] = k.programmes // until the panel says otherwise
                id.toLongOrNull()?.let { id to it }
            }
        }.take(MAX_PANEL_CHANNELS)
        if (toFetch.isNotEmpty()) kotlinx.coroutines.coroutineScope {
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            toFetch.map { (id, streamId) ->
                async {
                    gate.acquire()
                    try {
                        val list = runCatching { xtream.shortEpg(creds, streamId) }.getOrNull() ?: return@async
                        val programmes = list.map { e -> EpgProgramme(channelId = id, startMillis = e.startMillis, stopMillis = e.stopMillis, title = e.title, description = e.description) }
                        nowListings.put(playlistId, id, now, programmes)
                        synchronized(result) { result[id] = programmes }
                    } finally { gate.release() }
                }
            }.awaitAll()
        }
        return result
    }

    /**
     * Programmes from the downloaded guide only (a database read, no network). The guide screen shows these at
     * once and fills the rest with [panelGuide] afterwards, so a slow panel never holds back the whole grid.
     */
    suspend fun storedGuide(playlistId: Long, remoteIds: List<String>, from: Long, to: Long): Map<String, List<EpgProgramme>> = withContext(io) {
        val f = fixes()
        val ids = remoteIds.distinct()
        // Read a window wide enough for the largest correction among these channels, then move and trim.
        val widest = ids.maxOfOrNull { kotlin.math.abs(f.offsetMillis(playlistId, it)) } ?: 0L
        ids.chunked(900).flatMap { epgDao.guideWindow(playlistId, it, from - widest, to + widest) }
            .groupBy({ it.remoteId }) { r ->
                EpgProgramme(
                    channelId = r.channelId, startMillis = r.startMillis, stopMillis = r.stopMillis, title = r.title,
                    subTitle = r.subTitle, description = r.description,
                    categories = r.categories?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
                    episodeNumber = r.episode, iconUrl = r.iconUrl, isLive = r.isLive, isNew = r.isNew,
                )
            }
            .let { byChannel ->
                if (widest == 0L) byChannel
                else byChannel.mapValues { (rid, l) ->
                    val off = f.offsetMillis(playlistId, rid)
                    l.map { it.shifted(off) }.filter { it.stopMillis > from && it.startMillis < to }
                }.filterValues { it.isNotEmpty() }
            }
    }

    suspend fun searchProgrammes(query: String, limit: Int = 60): List<ProgrammeHit> = withContext(io) {
        val q = query.trim().replace("%", "")
        if (q.length < 2) return@withContext emptyList()
        val now = System.currentTimeMillis()
        val profile = profiles.activeId()
        // Titles first (the usual question, and the quick one); descriptions only to fill up the list.
        val byTitle = epgDao.searchProgrammes(q, now, limit, profile)
        val rows = if (byTitle.size >= limit) byTitle else byTitle + epgDao.searchProgrammeDescriptions(q, now, limit - byTitle.size, profile)
        rows.map {
            ProgrammeHit(it.channelDbId, it.channelName, it.channelNumber, it.logoUrl, EpgProgramme(it.remoteId, it.startMillis, it.stopMillis, it.title, it.subTitle))
        }
    }

    /** Programmes already shown that can still be watched from their channel's catch-up archive, newest first. */
    suspend fun searchCatchup(query: String, limit: Int = 40): List<ProgrammeHit> = withContext(io) {
        val q = query.trim().replace("%", "")
        if (q.length < 2) return@withContext emptyList()
        val now = System.currentTimeMillis()
        epgDao.searchCatchupProgrammes(q, now, limit, profiles.activeId()).map {
            ProgrammeHit(
                it.channelDbId, it.channelName, it.channelNumber, it.logoUrl, EpgProgramme(it.remoteId, it.startMillis, it.stopMillis, it.title, it.subTitle),
                catchupKey = com.magstrem.core.model.MediaKey.catchup(it.playlistId, it.remoteId, it.startMillis, it.stopMillis).encode(),
            )
        }
    }

    suspend fun searchGuideChannels(query: String, limit: Int = 50): List<EpgChannelOption> = withContext(io) {
        epgDao.searchChannels(query.trim().replace("%", ""), limit).map {
            EpgChannelOption(it.sourceId, it.xmltvId, it.displayNames.substringBefore('\n').ifBlank { it.xmltvId }, it.iconUrl)
        }
    }

    /** User-chosen guide channel. MANUAL mappings are never overwritten by automatic re-matching. */
    suspend fun assignManual(playlistId: Long, remoteId: String, option: EpgChannelOption) = withContext(io) {
        epgDao.upsertMappings(
            listOf(EpgMappingEntity(playlistId, remoteId, option.sourceId, option.xmltvId, 1.0, EpgMappingStatus.MANUAL.name, "manual", System.currentTimeMillis())),
        )
    }


    private companion object {
        /** How much of a guide a test reads: enough for its channel list and the first programmes. */
        private const val TEST_BYTES = 3L * 1024 * 1024
        const val TAG = "MagEpg"
        const val DAY_MS = 86_400_000L
        const val KEEP_PAST_MS = 6 * 3_600_000L
        /** The catch-up guide asks a panel's archive listing when the stored guide starts this long after the day does. */
        const val ARCHIVE_GAP_MS = 30 * 60_000L
        const val PANEL_TTL_MS = 30 * 60_000L
        const val LISTING_REUSE_MS = 6 * 3_600_000L
        /** Kept panel answers: as far back as any archive reaches (a week), and no more channels than this. */
        const val KEEP_LISTINGS_MS = 8 * DAY_MS
        const val KEEP_LISTINGS = 400
        // When a source is updated by itself (see dueSources).
        const val AHEAD_MS = 6 * 3_600_000L
        const val CHECK_EVERY_MS = 6 * 3_600_000L
        const val DOWNLOAD_EVERY_MS = 20 * 3_600_000L // opened every evening: once a day, not every other day
        const val RUNS_OUT_EVERY_MS = 2 * 3_600_000L
        const val FAILED_EVERY_MS = 3 * 3_600_000L
        const val MAX_PANEL_CHANNELS = 60
        val KEEP = setOf(EpgMappingStatus.CONFIRMED.name, EpgMappingStatus.MANUAL.name)
    }
}

/** A guide programme as the row a refresh stores (shared with [PerformanceCheck]). */
internal fun EpgProgramme.toEntity(sourceId: Long, generation: Long) = ProgrammeEntity(
    sourceId = sourceId, generation = generation, channelId = channelId, startMillis = startMillis, stopMillis = stopMillis,
    title = title, subTitle = subTitle, description = description, categories = categories.joinToString("\n").ifEmpty { null },
    episode = episodeNumber, iconUrl = iconUrl, isLive = isLive, isNew = isNew,
)
