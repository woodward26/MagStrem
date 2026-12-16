package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MultiViewTitlesTest {
    @Test fun `seeking stays inside the title`() {
        assertThat(MultiViewTitles.seekTarget(5_000, -10_000, 60_000)).isEqualTo(0)
        assertThat(MultiViewTitles.seekTarget(30_000, 10_000, 60_000)).isEqualTo(40_000)
        // Never onto the very end: one second before it.
        assertThat(MultiViewTitles.seekTarget(55_000, 10_000, 60_000)).isEqualTo(59_000)
        // Length not known yet: forward is not capped.
        assertThat(MultiViewTitles.seekTarget(55_000, 10_000, null)).isEqualTo(65_000)
    }

    @Test fun `progress and clock`() {
        assertThat(MultiViewTitles.fraction(30_000, 120_000)).isEqualTo(0.25f)
        assertThat(MultiViewTitles.fraction(30_000, null)).isEqualTo(0f)
        assertThat(MultiViewTitles.fraction(200_000, 120_000)).isEqualTo(1f)
        assertThat(MultiViewTitles.clock(2_538_000)).isEqualTo("42:18")
        assertThat(MultiViewTitles.clock(5_800_000)).isEqualTo("1:36:40")
        assertThat(MultiViewTitles.clock(-5)).isEqualTo("0:00")
    }

    @Test fun `a refreshed title picks up just before where it was`() {
        assertThat(MultiViewTitles.refreshAt(600_000)).isEqualTo(598_000)
        assertThat(MultiViewTitles.refreshAt(1_000)).isEqualTo(0)
    }

    @Test fun `a playing title is saved every ten seconds`() {
        assertThat(MultiViewTitles.dueForSave(lastSavedAtMs = 0, nowMs = 9_999)).isFalse()
        assertThat(MultiViewTitles.dueForSave(lastSavedAtMs = 0, nowMs = 10_000)).isTrue()
    }

    @Test fun `refresh live reopens live windows only, films keep playing`() {
        val kinds = listOf(WindowKind.TITLE, WindowKind.LIVE, null, WindowKind.LIVE)
        assertThat(MultiViewTitles.liveToRefresh(kinds)).containsExactly(1, 3).inOrder()
        assertThat(MultiViewTitles.liveToRefresh(listOf(WindowKind.TITLE, null))).isEmpty()
    }
}
