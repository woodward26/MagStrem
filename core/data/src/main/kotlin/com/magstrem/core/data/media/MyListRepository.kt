package com.magstrem.core.data.media

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.database.SavedTitleDao
import com.magstrem.core.database.SavedTitleEntity
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * My list: films and shows the active profile saved for later. Kept on this TV only (never sent to a server).
 * Only whole films and shows can be saved ([canSave]); an episode, a folder or a recording cannot.
 */
@Singleton
class MyListRepository @Inject constructor(
    private val dao: SavedTitleDao,
    private val profiles: ProfileRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** The list as titles, last added first. */
    fun observe(): Flow<List<MediaItem>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observe(pid).map { list -> list.mapNotNull { it.toItem() } }
    }

    fun observeSaved(key: MediaKey): Flow<Boolean> =
        if (key.sourceId <= 0) flowOf(false) else profiles.activeProfileId.flatMapLatest { pid -> dao.observeSaved(pid, key.sourceId, key.itemId) }

    suspend fun isSaved(key: MediaKey): Boolean = key.sourceId > 0 && withContext(io) { dao.isSaved(profiles.activeId(), key.sourceId, key.itemId) }

    /** Adds or removes [item]; returns whether it is on the list afterwards. */
    suspend fun toggle(item: MediaItem, now: Long = System.currentTimeMillis()): Boolean = withContext(io) {
        if (!canSave(item)) return@withContext false
        val pid = profiles.activeId()
        if (dao.isSaved(pid, item.key.sourceId, item.key.itemId)) {
            dao.delete(pid, item.key.sourceId, item.key.itemId)
            false
        } else {
            dao.upsert(entity(pid, item, now))
            true
        }
    }

    suspend fun remove(key: MediaKey) = withContext(io) { dao.delete(profiles.activeId(), key.sourceId, key.itemId) }

    companion object {
        /** A film or a show from a real source (sources have positive ids; recordings and catch-up do not). */
        fun canSave(item: MediaItem): Boolean = item.key.sourceId > 0 && item.type in SAVEABLE

        /** Films, shows, and loose videos from a share (which play like films). */
        private val SAVEABLE = setOf(MediaType.MOVIE, MediaType.SERIES, MediaType.VIDEO)

        internal fun entity(pid: Long, item: MediaItem, now: Long) = SavedTitleEntity(
            profileId = pid, sourceId = item.key.sourceId, itemId = item.key.itemId, type = item.type.name, title = item.title,
            year = item.year, posterUrl = item.posterUrl, backdropUrl = item.backdropUrl, savedAt = now,
        )

        internal fun SavedTitleEntity.toItem(): MediaItem? {
            val t = runCatching { MediaType.valueOf(type) }.getOrNull()?.takeIf { it in SAVEABLE } ?: return null
            return MediaItem(MediaKey(sourceId, itemId), t, title, year = year, posterUrl = posterUrl, backdropUrl = backdropUrl)
        }
    }
}
