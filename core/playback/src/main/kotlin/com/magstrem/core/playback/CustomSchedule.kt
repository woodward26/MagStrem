package com.magstrem.core.playback

/** One title in a custom channel's loop, with how long it runs. */
data class LineupEntry(
    /** Stable id of the title (its media key, encoded). */
    val id: String,
    val title: String,
    val durationMs: Long,
    /** The length is a stand-in (the source did not say), so times are approximate. */
    val estimated: Boolean,
)

/** What a custom channel shows over a span: a title, from [startMs] to [stopMs]. */
data class Slot(val entry: LineupEntry, val startMs: Long, val stopMs: Long) {
    /** How far into the title the channel is at [nowMs]. */
    fun offsetAt(nowMs: Long): Long = (nowMs - startMs).coerceIn(0, entry.durationMs)
}

/**
 * The schedule of a custom channel: its titles loop end to end from [epochMs], for ever. Pure and deterministic, so
 * every screen (and every restart) agrees on what is on: the same lineup and epoch give the same slot at a time.
 *
 * The order is a shuffle seeded by the channel, fixed for a lineup: it does not reshuffle while the channel exists,
 * and a title added to the source joins the loop without moving what is on now more than it must.
 */
object CustomSchedule {
    /** Used when a source does not give a title's length. */
    const val DEFAULT_DURATION_MS = 100 * 60_000L
    private const val MIN_DURATION_MS = 60_000L

    /** [entries] in the channel's order: a stable shuffle by [seed] of the titles sorted by id. */
    fun order(entries: List<LineupEntry>, seed: Long): List<LineupEntry> =
        entries.distinctBy { it.id }.sortedBy { it.id }.sortedBy { mix(it.id.hashCode().toLong() xor seed) }

    private fun mix(x: Long): Long {
        var z = x + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    fun cycleMs(lineup: List<LineupEntry>): Long = lineup.sumOf { it.durationMs.coerceAtLeast(MIN_DURATION_MS) }

    /** The slot on air at [nowMs], or null for an empty lineup. [lineup] is already in order. */
    fun slotAt(lineup: List<LineupEntry>, epochMs: Long, nowMs: Long): Slot? {
        if (lineup.isEmpty()) return null
        val cycle = cycleMs(lineup)
        val sinceEpoch = nowMs - epochMs
        val loops = Math.floorDiv(sinceEpoch, cycle)
        var start = epochMs + loops * cycle
        val into = sinceEpoch - loops * cycle
        var acc = 0L
        for (e in lineup) {
            val d = e.durationMs.coerceAtLeast(MIN_DURATION_MS)
            if (into < acc + d) return Slot(e, start + acc, start + acc + d)
            acc += d
        }
        // Not reached (into < cycle); the last title, to be safe.
        start += cycle - lineup.last().durationMs.coerceAtLeast(MIN_DURATION_MS)
        return Slot(lineup.last(), start, start + lineup.last().durationMs.coerceAtLeast(MIN_DURATION_MS))
    }

    /** The slots covering [fromMs]–[toMs], in time order (for a guide). At most [max] of them. */
    fun slots(lineup: List<LineupEntry>, epochMs: Long, fromMs: Long, toMs: Long, max: Int = 200): List<Slot> {
        val out = ArrayList<Slot>()
        var cur = slotAt(lineup, epochMs, fromMs) ?: return out
        while (cur.startMs < toMs && out.size < max) {
            out += cur
            cur = slotAt(lineup, epochMs, cur.stopMs) ?: break
        }
        return out
    }
}
