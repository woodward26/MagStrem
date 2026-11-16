package com.magstrem.core.data.wetrakr

import com.google.common.truth.Truth.assertThat
import com.magstrem.data.wetrakr.ScrobbleAction
import org.junit.Test

class ScrobbleTrackerTest {
    private val hour = 3_600_000L

    /** Plays from [from] for [seconds] at normal speed, one tick a second; returns the actions. */
    private fun ScrobbleTracker.play(t0: Long, from: Long, seconds: Int, playing: Boolean = true): List<ScrobbleTracker.Event> =
        (0 until seconds).flatMap { s -> tick(t0 + s * 1000L, playing, from + if (playing) s * 1000L else 0L, hour) }

    @Test fun `events, not heartbeats - one start after settling, pause, resume, seek, stop`() {
        val t = ScrobbleTracker()
        // The first nine seconds send nothing (a wrong pick or an autoplay blip never reaches WeTrakr).
        assertThat(t.play(0, 0, 10)).isEmpty()
        val started = t.play(10_000, 10_000, 60)
        assertThat(started.map { it.action }).containsExactly(ScrobbleAction.START)
        // Paused for a while: one pause.
        assertThat(t.play(70_000, 70_000, 5, playing = false).map { it.action }).containsExactly(ScrobbleAction.PAUSE)
        // Resumes: start again.
        assertThat(t.play(75_000, 70_000, 3).map { it.action }).containsExactly(ScrobbleAction.START)
        // Jumps 20 minutes ahead: start at the new position.
        val seek = t.tick(79_000, true, 73_000 + 20 * 60_000L, hour)
        assertThat(seek.map { it.action }).containsExactly(ScrobbleAction.START)
        assertThat(seek.single().progress).isWithin(0.1).of((73_000 + 20 * 60_000.0) * 100 / hour)
        // Stop once, with the progress where the viewer left.
        val stop = t.stop(54 * 60_000L, hour)!!
        assertThat(stop.action).isEqualTo(ScrobbleAction.STOP)
        assertThat(stop.progress).isWithin(0.01).of(90.0)
        assertThat(t.stop(hour, hour)).isNull()
        assertThat(t.tick(200_000, true, 0, hour)).isEmpty()
    }

    @Test fun `nothing is sent for a title left before it settled or without a known length`() {
        val t = ScrobbleTracker()
        t.play(0, 0, 5)
        assertThat(t.stop(5_000, hour)).isNull()
        val noLength = ScrobbleTracker()
        assertThat((0 until 30).flatMap { noLength.tick(it * 1000L, true, it * 1000L, null) }).isEmpty()
    }
}
