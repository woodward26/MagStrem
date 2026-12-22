package com.magstrem.core.data.media

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.WatchProgressDao
import com.magstrem.core.database.WatchProgressEntity
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.WatchProgress
import com.magstrem.data.mediaservers.PlaybackState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-profile watch progress. Local Room is always written first (works offline); the position is then
 * pushed to the item's server when it has one. Unsynced positions are retried by [syncPending].
 */
@Singleton
class ProgressRepository @Inject constructor(
    private val dao: WatchProgressDao,
    private val profiles: ProfileRepository,
    private val sources: MediaSourceRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Started and not finished, most recent first. A title started on several sources is there once, as watched last. */
    fun observeContinueWatching(limit: Int = 20): Flow<List<ResumeEntry>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observeInProgress(pid, WatchProgress.MIN_RESUME_MS, limit * COPIES).map { list -> SameTitle.once(list).take(limit).map { it.toEntry() } }
    }

    /** What this profile watched on demand (started or finished), most recent first. */
    fun observeHistory(limit: Int = 120): Flow<List<ResumeEntry>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observeHistory(pid, limit).map { list -> list.map { it.toEntry() } }
    }

    /** Local progress merged with the server's view; the winner is persisted locally. */
    suspend fun resolve(item: MediaItem): WatchProgress? = withContext(io) {
        val pid = profiles.activeId()
        val local = dao.get(pid, item.key.sourceId, item.key.itemId)?.toProgress()
        when (val r = ProgressMerge.merge(local, item, System.currentTimeMillis())) {
            is ProgressMerge.Result.UseLocal -> r.progress
            is ProgressMerge.Result.UseServer -> {
                dao.upsert(entity(pid, item, r.progress, syncedAt = r.progress.updatedAt))
                r.progress
            }
            ProgressMerge.Result.None -> null
        }
    }

    /** Attaches local progress to a list of items (one query per source). */
    suspend fun attach(items: List<MediaItem>): List<MediaItem> = withContext(io) {
        if (items.isEmpty()) return@withContext items
        val pid = profiles.activeId()
        val bySource = items.groupBy { it.key.sourceId }.mapValues { (sid, list) ->
            list.map { it.key.itemId }.chunked(900).flatMap { dao.getMany(pid, sid, it) }.associateBy { it.itemId }
        }
        items.map { item -> bySource[item.key.sourceId]?.get(item.key.itemId)?.let { item.copy(progress = it.toProgress()) } ?: item }
    }

    /**
     * Records a position. [state] drives what the server is told (start/progress/pause/stop).
     * Completion is decided here so every source behaves the same.
     */
    suspend fun save(item: MediaItem, positionMs: Long, durationMs: Long?, state: PlaybackState) = withContext(io) {
        if (item.key.sourceId < 0) return@withContext // local recordings have no media source row
        if (profiles.isPrivateViewing()) return@withContext // nothing recorded locally or on the server
        val pid = profiles.activeId()
        val duration = durationMs ?: item.runtimeMs ?: 0
        val completed = duration > 0 && positionMs >= duration * WatchProgress.COMPLETE_AT
        val now = System.currentTimeMillis()
        val progress = WatchProgress(item.key, if (completed) duration else positionMs, duration, now, completed)
        val row = entity(pid, item, progress, syncedAt = null)
        dao.upsert(row)
        if (completed) forgetCopies(row)
        push(pid, item, state, positionMs, duration.takeIf { it > 0 })
    }

    suspend fun markWatched(item: MediaItem, watched: Boolean) = withContext(io) {
        val pid = profiles.activeId()
        val d = item.runtimeMs ?: 0
        val row = entity(pid, item, WatchProgress(item.key, if (watched) d else 0, d, System.currentTimeMillis(), watched), syncedAt = null)
        dao.upsert(row)
        if (watched) forgetCopies(row)
        push(pid, item, PlaybackState.STOPPED, if (watched) d else 0, d.takeIf { it > 0 })
    }

    suspend fun remove(key: MediaKey) = withContext(io) {
        val pid = profiles.activeId()
        dao.get(pid, key.sourceId, key.itemId)?.let { forgetCopies(it) }
        dao.delete(pid, key.sourceId, key.itemId)
    }

    /** The same title half watched on another source must not take the place of [row] once that is finished or removed. */
    private suspend fun forgetCopies(row: WatchProgressEntity) {
        val title = SameTitle.of(row)
        dao.unfinished(row.profileId)
            .filter { (it.sourceId != row.sourceId || it.itemId != row.itemId) && SameTitle.of(it).matches(title) }
            .forEach { dao.delete(row.profileId, it.sourceId, it.itemId) }
    }

    /**
     * Empties Continue watching for this profile: every started, unfinished title forgets its position here (finished
     * ones stay watched). Positions kept on a media server are not changed there.
     */
    suspend fun clearContinueWatching(): Int = withContext(io) { dao.deleteUnfinished(profiles.activeId()) }

    /** Retries positions that never reached their server (offline at the time). */
    suspend fun syncPending(): Int = withContext(io) {
        var ok = 0
        for (e in dao.unsynced()) {
            val item = MediaItem(MediaKey(e.sourceId, e.itemId), MediaType.valueOf(e.type), e.title, runtimeMs = e.durationMs)
            if (push(e.profileId, item, PlaybackState.STOPPED, e.positionMs, e.durationMs.takeIf { it > 0 })) ok++
        }
        ok
    }

    private suspend fun push(profileId: Long, item: MediaItem, state: PlaybackState, positionMs: Long, durationMs: Long?): Boolean = try {
        sources.client(item.key.sourceId).report(item, state, positionMs, durationMs)
        dao.markSynced(profileId, item.key.sourceId, item.key.itemId, System.currentTimeMillis())
        true
    } catch (e: Exception) {
        Log.i(TAG, "progress not synced yet for source ${item.key.sourceId}: ${e.javaClass.simpleName}")
        false
    }

    private fun entity(pid: Long, item: MediaItem, p: WatchProgress, syncedAt: Long?) = WatchProgressEntity(
        profileId = pid, sourceId = item.key.sourceId, itemId = item.key.itemId, type = item.type.name, title = item.title,
        seriesTitle = item.seriesTitle, seasonNumber = item.seasonNumber, episodeNumber = item.episodeNumber,
        posterUrl = item.posterUrl, backdropUrl = item.backdropUrl, positionMs = p.positionMs, durationMs = p.durationMs,
        completed = p.completed, updatedAt = p.updatedAt, syncedAt = syncedAt,
    )

    private fun WatchProgressEntity.toProgress() = WatchProgress(MediaKey(sourceId, itemId), positionMs, durationMs, updatedAt, completed)

    private fun WatchProgressEntity.toEntry() = ResumeEntry(
        MediaKey(sourceId, itemId), MediaType.valueOf(type), title, seriesTitle, seasonNumber, episodeNumber, posterUrl, backdropUrl, toProgress(),
    )

    private companion object {
        const val TAG = "MagProgress"

        /** Rows read per title shown, so copies left out do not shorten the list. */
        const val COPIES = 3
    }
}
