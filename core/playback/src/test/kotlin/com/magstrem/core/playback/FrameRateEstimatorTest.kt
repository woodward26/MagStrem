package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FrameRateEstimatorTest {
    private fun feed(e: FrameRateEstimator, gapUs: Long, frames: Int, startUs: Long = 1_000_000, jitter: (Int) -> Long = { 0 }): Float? {
        var last: Float? = null
        for (i in 0 until frames) last = e.onFrame(startUs + i * gapUs + jitter(i))
        return last
    }

    @Test fun `a steady stream is named after a second of frames, snapped to its broadcast rate`() {
        assertThat(feed(FrameRateEstimator(), 40_000, 10)).isNull() // too few frames yet
        assertThat(feed(FrameRateEstimator(), 40_000, 40)).isEqualTo(25f)
        assertThat(feed(FrameRateEstimator(), 20_000, 60)).isEqualTo(50f)
        // 90 kHz timestamps round each gap: 29.97 and 59.94 still come out exact, as displays report them.
        assertThat(feed(FrameRateEstimator(), 33_367, 40)).isEqualTo(30000f / 1001f)
        assertThat(feed(FrameRateEstimator(), 16_683, 60)).isEqualTo(60000f / 1001f)
        assertThat(feed(FrameRateEstimator(), 41_708, 40)).isEqualTo(24000f / 1001f)
        assertThat(feed(FrameRateEstimator(), 41_667, 40)).isEqualTo(24f)
    }

    @Test fun `skipped frames and a little jitter do not change it, variable timing gives no answer`() {
        // Every tenth frame skipped (a gap twice as long): left out of the typical gap.
        var t = 0L
        val e = FrameRateEstimator()
        var r: Float? = null
        repeat(60) { i -> t += if (i % 10 == 9) 40_000 else 20_000; r = e.onFrame(t) }
        assertThat(r).isEqualTo(50f)
        assertThat(feed(FrameRateEstimator(), 40_000, 40, jitter = { if (it % 2 == 0) 900 else -900 })).isEqualTo(25f)
        // Gaps all over the place: nothing named.
        val wild = longArrayOf(10_000, 40_000, 25_000, 33_000, 60_000)
        var u = 0L
        val v = FrameRateEstimator()
        var w: Float? = null
        repeat(60) { i -> u += wild[i % wild.size]; w = v.onFrame(u) }
        assertThat(w).isNull()
    }

    @Test fun `a jump back or a long stall starts the measurement again`() {
        val e = FrameRateEstimator()
        assertThat(feed(e, 40_000, 40)).isEqualTo(25f)
        assertThat(e.onFrame(0)).isNull() // seek back
        assertThat(feed(e, 20_000, 10, startUs = 20_000)).isNull() // still settling
        assertThat(feed(e, 20_000, 40, startUs = 220_000)).isEqualTo(50f)
        e.reset()
        assertThat(e.onFrame(5_000_000)).isNull()
    }

    @Test fun `the stats line names both rates and warns only on a real cadence mismatch`() {
        assertThat(MotionLine.value(50f, measured = true, refreshHz = 60f)).isEqualTo("50 fps (measured)\u2003TV at 60 Hz")
        assertThat(MotionLine.value(30000f / 1001f, measured = false, refreshHz = 60000f / 1001f)).isEqualTo("29.97 fps\u2003TV at 59.94 Hz")
        assertThat(MotionLine.value(null, measured = false, refreshHz = 60f)).isNull()
        assertThat(MotionLine.note(50f, 60f)).contains("Match refresh rate to video: Always")
        assertThat(MotionLine.note(25f, 50f)).isNull()
        assertThat(MotionLine.note(24000f / 1001f, 60f)).isNotNull() // film on a 60 Hz screen: 3:2 judder
        assertThat(MotionLine.note(60000f / 1001f, 60f)).isNull() // a repeated frame every 17 s: no note
        assertThat(MotionLine.note(50f, null)).isNull()
    }
}
