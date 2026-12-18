package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GuidePagingTest {
    @Test fun `a page moves by the rows on screen and stops at the ends`() {
        assertThat(GuidePaging.target(current = 0, delta = 9, count = 40)).isEqualTo(9)
        assertThat(GuidePaging.target(current = 20, delta = -9, count = 40)).isEqualTo(11)
        // Fewer than a page left: the last (or first) channel, not nowhere.
        assertThat(GuidePaging.target(current = 35, delta = 9, count = 40)).isEqualTo(39)
        assertThat(GuidePaging.target(current = 3, delta = -9, count = 40)).isEqualTo(0)
        assertThat(GuidePaging.target(current = 2, delta = 9, count = 5)).isEqualTo(4)
        assertThat(GuidePaging.target(current = 0, delta = 9, count = 0)).isEqualTo(0)
    }
}
