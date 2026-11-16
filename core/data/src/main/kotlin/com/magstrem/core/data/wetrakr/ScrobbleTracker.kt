package com.magstrem.core.data.wetrakr

import com.magstrem.data.wetrakr.ScrobbleAction

/**
 * Turns what the player reports once a second into WeTrakr scrobble *events* (WeTrakr asks for events, never
 * heartbeats):
 *  - start, once the title has played for [settleMs] (so autoplay blips and wrong picks send nothing);
 *  - pause, when playback pauses after a start; start again when it resumes;
 *  - start again after a seek (the position jumped by more than [seekJumpMs] from where playing would put it),
 *    which is how WeTrakr moves the position;
 *  - stop, when playback ends or the viewer leaves, if a start was sent. WeTrakr decides watched or paused
 *    from the progress and the threshold.
 * Pure: no clock of its own (the caller passes the time) and no Android types.
 */
class ScrobbleTracker(private val settleMs: Long = 10_000, private val seekJumpMs: Long = 30_000) {
    data class Event(val action: ScrobbleAction, val progress: Double)

    private var started = false
    private var playing = false
    private var playedSinceMs = -1L
    private var lastPosition = -1L
    private var lastTick = -1L
    private var stopped = false

    /** One sample from the player. Returns the events to send (usually none). */
    fun tick(nowMs: Long, isPlaying: Boolean, positionMs: Long, durationMs: Long?): List<Event> {
        if (stopped || durationMs == null || durationMs <= 0) return emptyList()
        val out = ArrayList<Event>(1)
        val progress = progressOf(positionMs, durationMs)
        if (isPlaying) {
            if (playedSinceMs < 0) playedSinceMs = nowMs
            val jumped = lastTick >= 0 && playing && kotlin.math.abs(positionMs - (lastPosition + (nowMs - lastTick))) > seekJumpMs
            when {
                !started && nowMs - playedSinceMs >= settleMs -> { started = true; out += Event(ScrobbleAction.START, progress) }
                started && (!playing || jumped) -> out += Event(ScrobbleAction.START, progress)
            }
        } else {
            if (started && playing) out += Event(ScrobbleAction.PAUSE, progress)
            if (!started) playedSinceMs = -1
        }
        playing = isPlaying
        lastPosition = positionMs
        lastTick = nowMs
        return out
    }

    /** Playback ended or the viewer left: a stop at the last position, when a start was sent. Only once. */
    fun stop(positionMs: Long?, durationMs: Long?): Event? {
        if (stopped) return null
        stopped = true
        if (!started || durationMs == null || durationMs <= 0) return null
        return Event(ScrobbleAction.STOP, progressOf(positionMs ?: lastPosition, durationMs))
    }

    private fun progressOf(positionMs: Long, durationMs: Long) = (positionMs.coerceAtLeast(0) * 100.0 / durationMs).coerceIn(0.0, 100.0)
}
