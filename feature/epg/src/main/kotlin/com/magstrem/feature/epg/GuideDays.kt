package com.magstrem.feature.epg

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The guide's day tabs: every day the guide holds, from the oldest catch-up archive to the last day downloaded. */
internal object GuideDays {
    /** The start of each day from the day of [from] to the day of [to], oldest first (at most [max] days). */
    fun days(from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault(), max: Int = 14): List<Long> {
        if (to <= from) return emptyList()
        var d = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(to - 1).atZone(zone).toLocalDate()
        val out = ArrayList<Long>()
        while (!d.isAfter(last) && out.size < max) { out += d.atStartOfDay(zone).toInstant().toEpochMilli(); d = d.plusDays(1) }
        return out
    }

    /** "Now" for today, "Yesterday", "Tomorrow", else the weekday and date ("Wed 10"). */
    fun label(dayStart: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = Instant.ofEpochMilli(dayStart).atZone(zone).toLocalDate()
        return when (ChronoUnit.DAYS.between(LocalDate.ofInstant(Instant.ofEpochMilli(now), zone), day)) {
            0L -> "Now"
            -1L -> "Yesterday"
            1L -> "Tomorrow"
            else -> day.format(DateTimeFormatter.ofPattern("EEE d", Locale.getDefault()))
        }
    }

    /** The start of the day holding [at]. */
    fun dayOf(at: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(at).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
}
