package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class TimedPickTest {
    private val zone = ZoneId.of("Europe/London")
    private val now = ZonedDateTime.of(2026, 12, 22, 20, 7, 30, 0, zone)
    private val nowMs = now.toInstant().toEpochMilli()

    @Test fun `opens on a later programme's own times, else on the next five minutes for an hour`() {
        val start = now.plusHours(3).withMinute(15).withSecond(0)
        val later = TimedPick.opening(nowMs, start.toInstant().toEpochMilli(), start.plusMinutes(50).toInstant().toEpochMilli(), zone)
        assertThat(later.start.toLocalTime()).isEqualTo(LocalTime.of(23, 15))
        assertThat(later.minutes).isEqualTo(50)
        val onNow = TimedPick.opening(nowMs, nowMs - 600_000, nowMs + 600_000, zone)
        assertThat(onNow.start.toLocalTime()).isEqualTo(LocalTime.of(20, 10))
        assertThat(onNow.minutes).isEqualTo(60)
    }

    @Test fun `the start never goes into the past or beyond two weeks`() {
        val p = TimedPick.opening(nowMs, null, null, zone)
        assertThat(p.moveStart(-60, nowMs).start.toLocalTime()).isEqualTo(LocalTime.of(20, 10))
        assertThat(p.moveDay(-1, nowMs)).isEqualTo(p)
        assertThat(p.moveDay(1, nowMs).start.toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 23))
        assertThat(p.moveDay(15, nowMs)).isEqualTo(p)
        // An evening time moved past midnight is the next day.
        assertThat(p.moveStart(240, nowMs).start.toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 23))
    }

    @Test fun `another day keeps the clock time across a clock change`() {
        val saturday = ZonedDateTime.of(2027, 3, 27, 18, 0, 0, 0, zone)
        val p = TimedPick(saturday, 60)
        assertThat(p.moveDay(1, saturday.minusHours(1).toInstant().toEpochMilli()).start.toLocalTime()).isEqualTo(LocalTime.of(18, 0))
    }

    @Test fun `the length stays between five minutes and twelve hours`() {
        val p = TimedPick(now, 10)
        assertThat(p.longer(-15).minutes).isEqualTo(5)
        assertThat(p.longer(15).minutes).isEqualTo(25)
        assertThat(TimedPick(now, 715).longer(15).minutes).isEqualTo(720)
        assertThat(TimedPick(now, 90).lengthLabel).isEqualTo("1 h 30 min")
        assertThat(TimedPick(now, 45).lengthLabel).isEqualTo("45 min")
        assertThat(TimedPick(now, 120).lengthLabel).isEqualTo("2 h")
    }

    @Test fun `days are named`() {
        val today = now.toLocalDate()
        assertThat(TimedPick(now, 60).dayLabel(today, java.util.Locale.UK)).isEqualTo("Today")
        assertThat(TimedPick(now.plusDays(1), 60).dayLabel(today, java.util.Locale.UK)).isEqualTo("Tomorrow")
        assertThat(TimedPick(now.plusDays(3), 60).dayLabel(today, java.util.Locale.UK)).isEqualTo("Friday 25 December")
    }
}
