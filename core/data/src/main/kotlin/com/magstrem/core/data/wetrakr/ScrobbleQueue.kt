package com.magstrem.core.data.wetrakr

/**
 * What to leave out when a backlog of scrobble events is finally sent (the TV was offline, or WeTrakr was not set
 * up yet). Events are facts about the past: replaying every pause and resume of last night's film hours later
 * would flick the account through "watching", "paused", "watching" for nothing.
 *
 * For each viewing of a title (its events up to and including a stop) only the first and the last event are kept:
 * `start … stop` or, for a viewing that never stopped, `start … pause`. Those are sequences the app sends anyway,
 * so WeTrakr sees nothing it would not see from a TV that was online. An event queued twice in a row (same title,
 * same action, same progress) is sent once. Two viewings of the same title stay two viewings.
 *
 * With one event waiting, the normal case while online, nothing is ever left out. Pure: no Android types.
 */
object ScrobbleQueue {
    /** One waiting event. [media] is the stored description of the title (equal text means the same title). */
    data class Entry(val id: Long, val action: String, val media: String, val progress: Double)

    /** Ids of the entries to drop; [entries] in the order they were queued. */
    fun redundant(entries: List<Entry>): Set<Long> {
        val drop = HashSet<Long>()
        entries.groupBy { it.media }.values.forEach { ofTitle ->
            var run = ArrayList<Entry>()
            fun close() {
                // Exact repeats first, so a doubled stop does not count as a second viewing's end.
                val distinct = run.filterIndexed { i, e -> i == 0 || run[i - 1].let { p -> p.action != e.action || p.progress != e.progress } }
                drop += run.map { it.id } - distinct.map { it.id }.toSet()
                if (distinct.size > 2) drop += distinct.subList(1, distinct.size - 1).map { it.id }
                run = ArrayList()
            }
            var lastStop: Entry? = null
            for (e in ofTitle) {
                // A repeat of the stop that just closed a viewing is that same stop queued twice, not a new viewing.
                if (run.isEmpty() && e.action == STOP && lastStop?.progress == e.progress) { drop += e.id; continue }
                run += e
                if (e.action == STOP) { lastStop = e; close() } else lastStop = null
            }
            close()
        }
        return drop
    }

    private const val STOP = "stop"
}
