package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BufferBudgetTest {
    private val mb = 1024 * 1024

    @Test fun `a quarter of the heap for one player`() {
        assertThat(BufferBudget.targetBytes(192, lowRam = false)).isEqualTo(48 * mb)
        assertThat(BufferBudget.targetBytes(256, lowRam = false)).isEqualTo(64 * mb)
    }

    @Test fun `low-RAM devices get an eighth`() {
        assertThat(BufferBudget.targetBytes(192, lowRam = true)).isEqualTo(24 * mb)
    }

    @Test fun `players share the pool but never drop below the floor`() {
        assertThat(BufferBudget.targetBytes(192, lowRam = false, players = 2)).isEqualTo(24 * mb)
        assertThat(BufferBudget.targetBytes(192, lowRam = false, players = 8)).isEqualTo(BufferBudget.MIN_BYTES)
        assertThat(BufferBudget.targetBytes(128, lowRam = true, players = 4)).isEqualTo(BufferBudget.MIN_BYTES)
    }

    @Test fun `big heaps are capped`() {
        assertThat(BufferBudget.targetBytes(1024, lowRam = false)).isEqualTo(BufferBudget.MAX_BYTES)
        assertThat(BufferBudget.targetBytes(0, lowRam = false, players = 0)).isEqualTo(16 * mb)
    }
}
