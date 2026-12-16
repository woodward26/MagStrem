package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.feature.livetv.NoticeLanes.Box
import com.magstrem.feature.livetv.NoticeLanes.Lane
import org.junit.Test

class NoticeLanesTest {
    // As on a 1280 x 720 dp TV: the score bug top left, the live stats card (220 dp) top right.
    private val score = Box(left = 30f, right = 367f, bottom = 64f)
    private val stats = Box(left = 1030f, right = 1250f, bottom = 300f)

    @Test fun `nothing up - centred between the margins at the top`() {
        assertThat(NoticeLanes.place(1280f, 32f, null, null)).isEqualTo(Lane(32f, 32f, 32f))
    }

    @Test fun `beside the score bug and left of the stats card when the strip is wide enough`() {
        val lane = NoticeLanes.place(1280f, 32f, score, stats)
        assertThat(lane).isEqualTo(Lane(start = 383f, end = 266f, top = 32f))
        // Clear of both, and wide enough not to wrap into a column.
        assertThat(lane.start).isGreaterThan(score.right)
        assertThat(1280f - lane.end).isLessThan(stats.left)
        assertThat(1280f - lane.start - lane.end).isAtLeast(NoticeLanes.MIN_WIDTH)
    }

    @Test fun `a narrower screen - under the score bug, still left of the stats card`() {
        // 960 dp wide: beside the score bug only 311 dp would be left between it and the stats card.
        val narrowStats = stats.copy(left = 710f, right = 930f)
        assertThat(NoticeLanes.place(960f, 32f, score, narrowStats)).isEqualTo(Lane(start = 32f, end = 266f, top = 76f))
    }

    @Test fun `too narrow even under the score bug - under both, full width`() {
        val wideStats = Box(left = 300f, right = 620f, bottom = 300f)
        assertThat(NoticeLanes.place(640f, 32f, score, wideStats)).isEqualTo(Lane(start = 32f, end = 32f, top = 312f))
    }

    @Test fun `never above the top it is given`() {
        // The title bar pushes the top down; a short score bug above that line changes nothing.
        assertThat(NoticeLanes.place(960f, 120f, score, stats.copy(left = 710f)).top).isEqualTo(120f)
    }
}
