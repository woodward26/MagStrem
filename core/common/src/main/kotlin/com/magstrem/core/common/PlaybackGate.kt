package com.magstrem.core.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks whether a player is open. Background network work that opens stream connections (health
 * probes) waits while this is active: many IPTV accounts allow a single connection, and a probe would
 * otherwise cut off the stream being watched.
 */
@Singleton
class PlaybackGate @Inject constructor() {
    private val players = MutableStateFlow(0)
    val isPlaying: StateFlow<Int> = players.asStateFlow()

    fun acquire() = players.update { it + 1 }
    fun release() = players.update { (it - 1).coerceAtLeast(0) }
}
