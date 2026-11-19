package com.magstrem.feature.livetv

import com.magstrem.core.model.Channel
import com.magstrem.core.player.PlaybackPhase

/**
 * Where live TV goes when the stream playing fails (an HTTP error such as 404 or 403, a timeout) or stops sending:
 * first an untried version of the same channel from the same playlist (HD, FHD, backup entries), then the same channel
 * from the viewer's other playlists (same tvg-id or name). Each stream is tried once per zap, so it never loops.
 */
object BackupSources {
    /** A stream stuck rebuffering this long (after it had played) is given up for a backup. */
    const val STALL_MS = 8_000L

    /** A stream that never started (no first frame) gets longer, as some providers are slow to open. */
    const val FIRST_LOAD_MS = 12_000L

    fun next(variants: List<Channel>, otherPlaylists: List<Channel>, tried: Set<Long>): Channel? =
        variants.firstOrNull { it.id !in tried } ?: otherPlaylists.firstOrNull { it.id !in tried }

    /** Reconnecting after a network error: the player's own retries (about 7.5 s in all) come first. */
    const val RECONNECT_MS = 10_000L

    /** How long a stream may stay in [phase] before a backup is tried; null when the phase is not a stall. */
    fun patience(phase: PlaybackPhase): Long? = when (phase) {
        PlaybackPhase.BUFFERING -> STALL_MS
        PlaybackPhase.LOADING -> FIRST_LOAD_MS
        PlaybackPhase.RECOVERING -> RECONNECT_MS
        else -> null
    }
}
