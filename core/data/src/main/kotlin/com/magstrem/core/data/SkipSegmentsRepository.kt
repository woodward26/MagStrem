package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.data.metadata.IntroDbClient
import com.magstrem.data.metadata.SkipSegment
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Intro / recap / credits times from TheIntroDB, one lookup per title per session (failures count as none). */
@Singleton
class SkipSegmentsRepository @Inject constructor(
    http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val client = IntroDbClient(http)
    private val cache = ConcurrentHashMap<String, List<SkipSegment>>()

    suspend fun segments(tmdbId: Long?, imdbId: String?, season: Int?, episode: Int?, durationMs: Long?): List<SkipSegment> = withContext(io) {
        if (tmdbId == null && imdbId.isNullOrBlank()) return@withContext emptyList()
        val key = "${tmdbId ?: imdbId}|$season|$episode"
        cache[key] ?: runCatching { client.segments(tmdbId, imdbId, season, episode, durationMs) }.getOrDefault(emptyList()).also { cache[key] = it }
    }
}
