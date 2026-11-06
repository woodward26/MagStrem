package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChannelZapperTest {
    private val ids = listOf(10L, 20L, 30L)

    @Test fun `wraps in both directions`() {
        assertThat(ChannelZapper.step(ids, 30L, +1)).isEqualTo(10L)
        assertThat(ChannelZapper.step(ids, 10L, -1)).isEqualTo(30L)
        assertThat(ChannelZapper.step(ids, 20L, +1)).isEqualTo(30L)
    }

    @Test fun `unknown current starts at an edge`() {
        assertThat(ChannelZapper.step(ids, 99L, +1)).isEqualTo(10L)
        assertThat(ChannelZapper.step(ids, null, -1)).isEqualTo(30L)
        assertThat(ChannelZapper.step(emptyList<Long>(), null, 1)).isNull()
    }

    @Test fun `number lookup falls forward to next available`() {
        val nums = listOf(1, 2, 5, 9)
        assertThat(ChannelZapper.byNumber(nums, 5) { it }).isEqualTo(5)
        assertThat(ChannelZapper.byNumber(nums, 3) { it }).isEqualTo(5)
        assertThat(ChannelZapper.byNumber(nums, 10) { it }).isNull()
    }
}
