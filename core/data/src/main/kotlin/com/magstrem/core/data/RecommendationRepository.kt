package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.database.WatchEventEntity
import com.magstrem.core.database.WatchHistoryDao
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaItem
import com.magstrem.core.recommendations.Candidate
import com.magstrem.core.recommendations.LocalRecommender
import com.magstrem.core.recommendations.RecommendationProvider
import com.magstrem.core.recommendations.WatchEvent
import com.magstrem.core.recommendations.WatchKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class RecommendedChannel(val channel: Channel, val reason: String)
data class RecommendedMedia(val item: MediaItem, val reason: String)

/** Local viewing history: written on this TV, read only by the local recommender, never uploaded. */
@Singleton
class WatchHistoryRepository @Inject constructor(
    private val dao: WatchHistoryDao,
    private val profiles: ProfileRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    suspend fun recordChannel(channel: Channel, startedAt: Long, durationMs: Long) =
        record(WatchKind.CHANNEL, "${channel.playlistId}:${channel.remoteId}", channel.name, listOfNotNull(channel.categoryName), startedAt, durationMs)

    suspend fun recordMedia(item: MediaItem, startedAt: Long, durationMs: Long) =
        // Catch-up programmes leave the archive after a few days: nothing to recommend later.
        if (item.key.sourceId == com.magstrem.core.model.MediaKey.CATCHUP_SOURCE) Unit else record(WatchKind.MEDIA, item.key.encode(), item.seriesTitle ?: item.title, item.genres, startedAt, durationMs)

    private suspend fun record(kind: WatchKind, key: String, title: String, categories: List<String>, startedAt: Long, durationMs: Long) = withContext(io) {
        if (durationMs < MIN_RECORD_MS || profiles.isPrivateViewing()) return@withContext
        dao.insert(WatchEventEntity(profileId = profiles.activeId(), kind = kind.name, itemKey = key, title = title, categories = categories.joinToString("|"), startedAt = startedAt, durationMs = durationMs))
        dao.prune(System.currentTimeMillis() - RETENTION_MS)
    }

    suspend fun history(now: Long = System.currentTimeMillis()): List<WatchEvent> = withContext(io) {
        dao.recent(profiles.activeId(), now - RETENTION_MS).map {
            WatchEvent(WatchKind.valueOf(it.kind), it.itemKey, it.title, it.categories.split('|').filter { c -> c.isNotBlank() }, it.startedAt, it.durationMs)
        }
    }

    suspend fun clear() = withContext(io) { dao.clear(profiles.activeId()) }

    companion object {
        const val MIN_RECORD_MS = 30_000L
        const val RETENTION_MS = 180L * 86_400_000
    }
}

/**
 * Home-screen recommendations from the [RecommendationProvider] (the local engine by default; nothing leaves
 * the device). Channels: by time of day from the profile's own history. Titles: recently added items across
 * the user's media sources, ranked by genre taste, excluding finished ones.
 */
@Singleton
class RecommendationRepository @Inject constructor(
    private val history: WatchHistoryRepository,
    private val channels: ChannelRepository,
    private val library: LibraryRepository,
    private val sources: com.magstrem.core.data.media.MediaSourceRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    var provider: RecommendationProvider = LocalRecommender()
    internal var zone: ZoneId = ZoneId.systemDefault()

    suspend fun channelsForNow(limit: Int = 10, now: Long = System.currentTimeMillis()): List<RecommendedChannel> = withContext(io) {
        val events = history.history(now)
        val candidates = events.filter { it.kind == WatchKind.CHANNEL }.distinctBy { it.key }.map { Candidate(WatchKind.CHANNEL, it.key, it.title, it.categories) }
        provider.channelsForNow(events, candidates, now, zone, limit).mapNotNull { r ->
            val (pid, rid) = r.key.split(':', limit = 2).let { (it[0].toLongOrNull() ?: return@mapNotNull null) to it.getOrElse(1) { "" } }
            channels.channelByRemoteId(pid, rid)?.let { RecommendedChannel(it, r.reason) } // gone from the playlist: skip
        }
    }

    suspend fun media(limit: Int = 20, now: Long = System.currentTimeMillis()): List<RecommendedMedia> = withContext(io) {
        val events = history.history(now)
        if (events.none { it.kind == WatchKind.MEDIA }) return@withContext emptyList()
        val pool = sources.all().flatMap { s -> runCatching { library.recentlyAdded(s.id, 40) }.getOrDefault(emptyList()) }.distinctBy { it.key }
        val byKey = pool.associateBy { it.key.encode() }
        val candidates = pool.map { Candidate(WatchKind.MEDIA, it.key.encode(), it.title, it.genres, alreadyWatched = it.progress?.completed == true || it.serverCompleted) }
        provider.media(events, candidates, now, limit).mapNotNull { r -> byKey[r.key]?.let { RecommendedMedia(it, r.reason) } }
    }
}
