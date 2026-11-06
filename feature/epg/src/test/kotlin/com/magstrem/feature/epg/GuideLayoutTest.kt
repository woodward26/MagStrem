package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgProgramme
import org.junit.Test

class GuideLayoutTest {
    private val h = 3_600_000L
    private val base = 1_800_000_000_000L - Math.floorMod(1_800_000_000_000L, h) // aligned to the hour
    private fun p(startH: Double, stopH: Double, title: String) =
        EpgProgramme("c", base + (startH * h).toLong(), base + (stopH * h).toLong(), title)

    @Test fun `fills gaps, clips to window and resolves overlaps`() {
        val slots = GuideLayout.slots(listOf(p(-1.0, 0.5, "Early"), p(1.0, 2.0, "Show"), p(1.5, 2.5, "Overlap")), base, base + 3 * h)
        assertThat(slots.map { (it.programme?.title ?: "-") to ((it.stop - it.start) / 60_000) }).containsExactly(
            "Early" to 30L, "-" to 30L, "Show" to 60L, "Overlap" to 30L, "-" to 30L,
        ).inOrder()
        assertThat(slots.first().start).isEqualTo(base)
        assertThat(slots.last().stop).isEqualTo(base + 3 * h)
    }

    @Test fun `empty channels get hour blocks so they stay navigable`() {
        val slots = GuideLayout.slots(emptyList(), base + h / 2, base + 3 * h)
        assertThat(slots.map { (it.stop - it.start) / 60_000 }).containsExactly(30L, 60L, 60L).inOrder()
    }

    @Test fun `index lookup and view scrolling`() {
        val slots = GuideLayout.slots(listOf(p(0.0, 1.0, "A"), p(1.0, 4.0, "B"), p(4.0, 5.0, "C")), base, base + 6 * h)
        assertThat(GuideLayout.indexAt(slots, base + 2 * h)).isEqualTo(1)
        assertThat(GuideLayout.indexAt(slots, base - h)).isEqualTo(0)
        val span = 2 * h
        // B is partly visible from a view starting at the window start: view does not move.
        assertThat(GuideLayout.viewStartFor(slots[1], base, span, base, base + 6 * h)).isEqualTo(base)
        // C starts beyond the view: snap to its half hour.
        assertThat(GuideLayout.viewStartFor(slots[2], base, span, base, base + 6 * h)).isEqualTo(base + 4 * h)
        // Clamped so the view never runs past the window end.
        assertThat(GuideLayout.viewStartFor(slots.last(), base, span, base, base + 6 * h)).isEqualTo(base + 4 * h)
    }
}
