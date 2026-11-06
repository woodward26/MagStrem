package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.WatchProgress
import com.magstrem.data.mediaservers.MediaPage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Browsing and playback for on-demand sources; servers stay the source of truth (nothing mirrored). */
@Singleton
class LibraryRepository @Inject constructor(
    private val sources: MediaSourceRepository,
    private val progress: ProgressRepository,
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

    suspend fun item(key: MediaKey): MediaItem = guarded(key.sourceId) {
        val item = sources.client(key.sourceId).item(key.itemId)
        item.copy(progress = progress.resolve(item))
    }

    suspend fun recentlyAdded(sourceId: Long, limit: Int = 20): List<MediaItem> = guarded(sourceId) {
        progress.attach(sources.client(sourceId).recentlyAdded(limit))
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
    suspend fun playback(item: MediaItem, fromStart: Boolean): PlaybackRequest = guarded(item.key.sourceId) {
        val stream = sources.client(item.key.sourceId).stream(item)
        val resume = if (fromStart) null else (item.progress ?: progress.resolve(item))
        val start = resume?.takeIf { !it.completed && it.positionMs >= WatchProgress.MIN_RESUME_MS }?.positionMs ?: 0
        PlaybackRequest(channelId = -1, url = stream.url, headers = stream.headers, userAgent = null, isLive = false, startPositionMs = start)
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
