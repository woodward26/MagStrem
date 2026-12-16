package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackHoldTest {
    @Test fun `a press acts on release, a hold acts once when long enough, with or without repeats`() {
        val b = BackHold(holdMs = 700)
        b.down(1_000)
        assertThat(b.pressed).isTrue()
        assertThat(b.up(1_150)).isEqualTo(BackHold.Release.TAP)
        assertThat(b.pressed).isFalse()
        // Held with repeats: acts at the first repeat past 700 ms, once; the release then does nothing.
        b.down(2_000)
        assertThat(b.held(2_500)).isFalse()
        assertThat(b.held(2_720)).isTrue()
        assertThat(b.held(2_800)).isFalse()
        assertThat(b.up(3_000)).isEqualTo(BackHold.Release.NONE)
        // A remote that sends no repeats: read from the release.
        b.down(4_000)
        assertThat(b.up(4_900)).isEqualTo(BackHold.Release.HOLD)
        // A release without a press taken here.
        assertThat(b.up(5_000)).isEqualTo(BackHold.Release.NONE)
    }
}
