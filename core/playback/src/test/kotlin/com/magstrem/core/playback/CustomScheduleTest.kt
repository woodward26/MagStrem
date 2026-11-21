package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CustomScheduleTest {
    private val min = 60_000L
    private val a = LineupEntry("a", "A", 90 * min, false)
    private val b = LineupEntry("b", "B", 30 * min, false)
    private val c = LineupEntry("c", "C", 60 * min, true)
    private val lineup = listOf(a, b, c) // 3 h cycle
    private val epoch = 1_700_000_000_000L

    @Test fun `the slot on air and how far into it`() {
        val s = CustomSchedule.slotAt(lineup, epoch, epoch + 100 * min)!!
        assertThat(s.entry).isEqualTo(b)
        assertThat(s.startMs).isEqualTo(epoch + 90 * min)
        assertThat(s.offsetAt(epoch + 100 * min)).isEqualTo(10 * min)
        // A loop later, the same answer; before the epoch, the loop runs backwards in step.
        assertThat(CustomSchedule.slotAt(lineup, epoch, epoch + 180 * min + 100 * min)!!.entry).isEqualTo(b)
        assertThat(CustomSchedule.slotAt(lineup, epoch, epoch - 60 * min)!!.entry).isEqualTo(c)
        assertThat(CustomSchedule.slotAt(emptyList(), epoch, epoch)).isNull()
    }

    @Test fun `slots for a guide window are back to back`() {
        val slots = CustomSchedule.slots(lineup, epoch, epoch + 80 * min, epoch + 300 * min)
        assertThat(slots.map { it.entry.id }).containsExactly("a", "b", "c", "a", "b").inOrder()
        slots.zipWithNext().forEach { (x, y) -> assertThat(y.startMs).isEqualTo(x.stopMs) }
        assertThat(CustomSchedule.slots(lineup, epoch, epoch, epoch + 10_000 * min, max = 7)).hasSize(7)
    }

    @Test fun `the order is a fixed shuffle - same seed same order, duplicates dropped`() {
        val many = (1..40).map { LineupEntry("t$it", "T$it", 60 * min, false) }
        val one = CustomSchedule.order(many, seed = 7)
        assertThat(CustomSchedule.order(many.shuffled(), seed = 7)).isEqualTo(one)
        assertThat(CustomSchedule.order(many, seed = 8)).isNotEqualTo(one)
        assertThat(CustomSchedule.order(many + many.first(), seed = 7)).hasSize(40)
        assertThat(one.map { it.id }).isNotEqualTo(many.map { it.id }.sorted())
    }
}
