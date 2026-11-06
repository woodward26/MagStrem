package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.StreamHealthDao
import com.magstrem.core.model.Channel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreamHealthRepository @Inject constructor(
    private val dao: StreamHealthDao,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Records what real playback observed (format + measured first-frame time). */
    suspend fun recordPlayback(channel: Channel, videoLabel: String?, startupMs: Long?) = withContext(io) {
        dao.recordPlayback(channel.playlistId, channel.remoteId, System.currentTimeMillis(), videoLabel, startupMs?.toInt())
    }

    suspend fun recordProbe(playlistId: Long, remoteId: String, reachable: Boolean, latencyMs: Int?, httpCode: Int?, error: String?) = withContext(io) {
        dao.recordProbe(playlistId, remoteId, System.currentTimeMillis(), reachable, latencyMs, httpCode, error)
    }
}
