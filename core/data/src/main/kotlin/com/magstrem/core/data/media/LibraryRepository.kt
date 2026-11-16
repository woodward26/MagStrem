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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Browsing and playback for on-demand sources; servers stay the source of truth (nothing mirrored). */
@Singleton
class LibraryRepository @Inject constructor(
    private val sources: MediaSourceRepository,
    private val progress: ProgressRepository,
    private val recordings: RecordingDao,
    private val channels: com.magstrem.core.data.ChannelRepository,
    private val epg: com.magstrem.core.data.EpgRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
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
            key = key, type = MediaType.VIDEO, title = listOfNotNull(r.title, r.episode).joinToString(" · "),
            overview = listOfNotNull(r.channelName, r.description).joinToString(" — "), runtimeMs = r.recordedMs.takeIf { it > 0 },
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
