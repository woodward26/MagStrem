package com.magstrem.feature.epg

import com.magstrem.core.model.EpgProgramme
import java.time.Instant
import java.time.ZoneId

/** One line of the catch-up guide's middle pane. */
sealed interface CatchupEntry {
    /** "Tomorrow" between today's programmes and the next day's. */
    data class Divider(val label: String, val dayStartMs: Long) : CatchupEntry

    data class Item(val programme: EpgProgramme, val state: State) : CatchupEntry

    enum class State {
        /** Aired, and the channel's archive still holds it: OK plays it from the archive. */
        REPLAY,
        /** On air now: OK plays the channel live. */
        LIVE,
        /** Aired but older than the archive (or the channel keeps none): shown, not playable. */
        GONE,
        /** Not started yet. */
        UPCOMING,
    }
}

/**
 * The catch-up guide's days and the programmes shown for one of them. Days are calendar days in [zone] (so a
 * daylight-saving change does not shift them); a day holds the programmes that start on it. Today's list goes on past
 * midnight under a "Tomorrow" divider, so what follows tonight is in view.
 */
object CatchupDay {
    const val DAYS = 7

    /** Start of each of the last [DAYS] days, oldest first; the last one is today. */
    fun days(nowMs: Long, zone: ZoneId, count: Int = DAYS): List<Long> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return (count - 1 downTo 0).map { today.minusDays(it.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
    }

    /** Start of the day after the one starting at [dayStartMs]. */
    fun nextDay(dayStartMs: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /** How far to look up programmes for the day starting at [dayStartMs]: to its end, or the end of tomorrow for today. */
    fun lookupEnd(dayStartMs: Long, nowMs: Long, zone: ZoneId): Long {
        val end = nextDay(dayStartMs, zone)
        return if (nowMs in dayStartMs until end) nextDay(end, zone) else end
    }

    /**
     * The entries for the day starting at [dayStartMs]: the programmes starting on it in time order, each with what OK
     * does with it ([catchupDays] of archive), and for today, "Tomorrow" and tomorrow's programmes after them.
     */
    fun entries(programmes: List<EpgProgramme>, dayStartMs: Long, nowMs: Long, zone: ZoneId, catchupDays: Int?): List<CatchupEntry> {
        val end = nextDay(dayStartMs, zone)
        val sorted = programmes.distinctBy { it.startMillis }.sortedBy { it.startMillis }
        fun item(p: EpgProgramme) = CatchupEntry.Item(p, state(p, nowMs, catchupDays))
        val today = nowMs in dayStartMs until end
        // Today also opens on the programme on now when it began before midnight (just after midnight it is the one live).
        val out = sorted.filter { it.startMillis in dayStartMs until end || (today && it.startMillis < dayStartMs && it.stopMillis > nowMs) }
            .map(::item).toMutableList<CatchupEntry>()
        if (today) {
            val tomorrowEnd = nextDay(end, zone)
            val tomorrow = sorted.filter { it.startMillis in end until tomorrowEnd }
            if (tomorrow.isNotEmpty()) {
                out += CatchupEntry.Divider("Tomorrow", end)
                tomorrow.mapTo(out, ::item)
            }
        }
        return out
    }

    fun state(p: EpgProgramme, nowMs: Long, catchupDays: Int?): CatchupEntry.State = when {
        p.startMillis > nowMs -> CatchupEntry.State.UPCOMING
        p.stopMillis > nowMs -> CatchupEntry.State.LIVE
        com.magstrem.core.playback.Catchup.available(catchupDays, p.startMillis, nowMs) -> CatchupEntry.State.REPLAY
        else -> CatchupEntry.State.GONE
    }

    /** Where the cursor starts in [entries]: on the programme on now, else the last one that has aired, else the first. */
    fun landing(entries: List<CatchupEntry>): Int {
        val live = entries.indexOfFirst { it is CatchupEntry.Item && it.state == CatchupEntry.State.LIVE }
        if (live >= 0) return live
        val aired = entries.indexOfLast { it is CatchupEntry.Item && (it.state == CatchupEntry.State.REPLAY || it.state == CatchupEntry.State.GONE) }
        if (aired >= 0) return aired
        return entries.indexOfFirst { it is CatchupEntry.Item }.coerceAtLeast(0)
    }
}
