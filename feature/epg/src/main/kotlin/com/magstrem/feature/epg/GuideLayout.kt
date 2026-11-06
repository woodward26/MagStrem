package com.magstrem.feature.epg

import com.magstrem.core.model.EpgProgramme

/** One cell in a guide row: a programme clipped to the window, or a "no information" gap. */
data class GuideSlot(val start: Long, val stop: Long, val programme: EpgProgramme?)

/** Pure guide geometry and D-pad navigation (no Android types; unit-tested). */
object GuideLayout {
    const val HALF_HOUR = 30 * 60_000L
    private const val GAP_BLOCK = 60 * 60_000L

    fun floorToHalfHour(t: Long) = t - Math.floorMod(t, HALF_HOUR)

    /**
     * Continuous slots covering [from, to): overlapping programmes are clipped so they never overlap,
     * holes become gap slots split into hour blocks so empty rows remain navigable.
     */
    fun slots(programmes: List<EpgProgramme>, from: Long, to: Long): List<GuideSlot> {
        val out = ArrayList<GuideSlot>()
        var cursor = from
        fun gap(until: Long) {
            while (cursor < until) {
                val end = minOf(until, (cursor / GAP_BLOCK + 1) * GAP_BLOCK)
                out += GuideSlot(cursor, end, null)
                cursor = end
            }
        }
        for (p in programmes.sortedBy { it.startMillis }) {
            if (p.stopMillis <= cursor || p.startMillis >= to) continue
            val start = maxOf(p.startMillis, cursor)
            gap(start)
            val end = minOf(p.stopMillis, to)
            if (end > start) {
                out += GuideSlot(start, end, p)
                cursor = end
            }
        }
        gap(to)
        return out
    }

    /** Index of the slot covering [anchor] (or the nearest one). */
    fun indexAt(slots: List<GuideSlot>, anchor: Long): Int {
        if (slots.isEmpty()) return -1
        val i = slots.indexOfFirst { anchor >= it.start && anchor < it.stop }
        return when {
            i >= 0 -> i
            anchor < slots.first().start -> 0
            else -> slots.lastIndex
        }
    }

    /**
     * New view start so the focused slot is visible: keeps the view when the slot is already (partly)
     * on screen, otherwise snaps to the slot's half hour. Clamped to [from, to - span].
     */
    fun viewStartFor(slot: GuideSlot, viewStart: Long, span: Long, from: Long, to: Long): Long {
        val viewEnd = viewStart + span
        val visible = slot.stop > viewStart && slot.start < viewEnd && slot.start >= viewStart - span / 2
        val target = if (visible && slot.start >= viewStart) viewStart else floorToHalfHour(slot.start)
        return target.coerceIn(from, maxOf(from, to - span))
    }
}
