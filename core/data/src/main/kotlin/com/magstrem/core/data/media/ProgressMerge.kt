package com.magstrem.core.data.media

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.WatchProgress

/**
 * Conflict resolution between this device's saved position and the server's (another device may have
 * played the item since). Rule: the most recent update wins. A server report without a timestamp only
 * wins when nothing is known locally.
 */
object ProgressMerge {
    sealed interface Result {
        data class UseLocal(val progress: WatchProgress) : Result
        data class UseServer(val progress: WatchProgress) : Result
        data object None : Result
    }

    fun merge(local: WatchProgress?, item: MediaItem, now: Long): Result {
        val duration = item.runtimeMs ?: local?.durationMs ?: 0
        val serverPosition = item.serverPositionMs
        val server = when {
            item.serverCompleted -> WatchProgress(item.key, duration, duration, item.serverPlayedAt ?: 0, completed = true)
            serverPosition != null -> WatchProgress(item.key, serverPosition, duration, item.serverPlayedAt ?: 0, completed = false)
            else -> null
        }
        return when {
            local == null && server == null -> Result.None
            local == null -> Result.UseServer(server!!.copy(updatedAt = server.updatedAt.takeIf { it > 0 } ?: now))
            server == null -> Result.UseLocal(local)
            server.updatedAt > local.updatedAt -> Result.UseServer(server)
            else -> Result.UseLocal(local)
        }
    }
}
