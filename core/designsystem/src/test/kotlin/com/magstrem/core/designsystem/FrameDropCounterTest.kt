package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FrameDropCounterTest {
    private val period = 16_666_667L // 60 Hz

    @Test fun `frames on time count nothing missed, with normal timing jitter`() {
        val c = FrameDropCounter(period)
        var t = 1_000_000_000L
        repeat(600) { i -> c.onFrame(t); t += period + if (i % 2 == 0) 900_000 else -900_000 }
        assertThat(c.frames).isEqualTo(599)
        assertThat(c.missed).isEqualTo(0)
        assertThat(c.pauses).isEqualTo(0)
    }

    @Test fun `late frames count the repeats, and three or more in a row count as a hitch`() {
        val c = FrameDropCounter(period)
        var t = 5_000_000_000L
        c.onFrame(t)
        t += period; c.onFrame(t)        // on time
        t += 2 * period; c.onFrame(t)    // one repeat
        t += 3 * period; c.onFrame(t)    // two repeats: still under the hitch threshold
        t += 4 * period; c.onFrame(t)    // three repeats: a hitch
        t += period; c.onFrame(t)
        assertThat(c.frames).isEqualTo(5)
        assertThat(c.missed).isEqualTo(1 + 2 + 3)
        assertThat(c.pauses).isEqualTo(1)
        assertThat(c.worstMs).isEqualTo(66)
        assertThat(c.summary()).contains("missed 6")
        c.reset()
        assertThat(c.frames).isEqualTo(0)
        assertThat(c.summary()).isEqualTo("UI frames: waiting")
        c.onFrame(t + 10 * period) // the first frame after a reset is a starting point, not a gap
        assertThat(c.missed).isEqualTo(0)
    }

    @Test fun `other refresh rates use their own interval`() {
        val c = FrameDropCounter(20_000_000L) // 50 Hz
        c.onFrame(1_000_000_000L); c.onFrame(1_020_000_000L); c.onFrame(1_060_000_000L)
        assertThat(c.missed).isEqualTo(1)
    }
}
