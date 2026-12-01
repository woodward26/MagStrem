package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgProgramme
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CatchupDayTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun p(title: String, start: Long, minutes: Int) = EpgProgramme("bbc", start, start + minutes * 60_000L, title)

    // "Now" is 19 Nov 2026, 20:30 in London; the channel keeps a 2-day archive.
    private val now = at(19, 20, 30)
    private val listing = listOf(
        p("Late film", at(16, 23, 30), 120),      // three days ago: past the archive
        p("Breakfast", at(18, 7), 180),           // yesterday morning: in the archive
        p("News at Six", at(19, 18), 30),         // today: aired
        p("Quiz", at(19, 20), 60),                // on now
        p("Late news", at(19, 22, 30), 45),       // later today
        p("Overnight", at(20, 0, 15), 300),       // tomorrow
        p("Breakfast", at(20, 7), 180),           // tomorrow
        p("Two days on", at(21, 9), 60),          // beyond tomorrow: never listed
    )

    @Test fun `seven calendar days ending today`() {
        val days = CatchupDay.days(now, zone)
        assertThat(days).hasSize(7)
        assertThat(days.last()).isEqualTo(at(19, 0))
        assertThat(days.first()).isEqualTo(at(13, 0))
    }

    @Test fun `a past day lists only the programmes that start on it, with what OK does`() {
        val e = CatchupDay.entries(listing, at(18, 0), now, zone, catchupDays = 2)
        assertThat(e).containsExactly(CatchupEntry.Item(listing[1], CatchupEntry.State.REPLAY))
        // A programme that started the evening before and runs past midnight belongs to the day it started.
        val older = CatchupDay.entries(listing, at(16, 0), now, zone, catchupDays = 2)
        assertThat(older.map { (it as CatchupEntry.Item).state }).containsExactly(CatchupEntry.State.GONE)
        assertThat(CatchupDay.entries(listing, at(17, 0), now, zone, catchupDays = 2)).isEmpty()
    }

    @Test fun `today runs on into tomorrow under a divider, and lands on what is on now`() {
        val e = CatchupDay.entries(listing, at(19, 0), now, zone, catchupDays = 2)
        assertThat(e.map { if (it is CatchupEntry.Item) it.programme.title + ":" + it.state else (it as CatchupEntry.Divider).label }).containsExactly(
            "News at Six:REPLAY", "Quiz:LIVE", "Late news:UPCOMING", "Tomorrow", "Overnight:UPCOMING", "Breakfast:UPCOMING",
        ).inOrder()
        assertThat((e[3] as CatchupEntry.Divider).dayStartMs).isEqualTo(at(20, 0))
        assertThat(CatchupDay.landing(e)).isEqualTo(1)
        assertThat(CatchupDay.lookupEnd(at(19, 0), now, zone)).isEqualTo(at(21, 0))
        assertThat(CatchupDay.lookupEnd(at(18, 0), now, zone)).isEqualTo(at(19, 0))
    }

    @Test fun `just after midnight today opens on the programme on now that began before it`() {
        val late = listOf(p("Late film", at(19, 23, 30), 90), p("News", at(20, 1), 30), p("Overnight", at(20, 1, 30), 120))
        val now = at(20, 0, 20)
        val e = CatchupDay.entries(late, at(20, 0), now, zone, catchupDays = 2)
        assertThat(e.filterIsInstance<CatchupEntry.Item>().map { it.programme.title + ":" + it.state })
            .containsExactly("Late film:LIVE", "News:UPCOMING", "Overnight:UPCOMING").inOrder()
        assertThat(CatchupDay.landing(e)).isEqualTo(0)
        // Once it has ended it belongs to yesterday only.
        assertThat(CatchupDay.entries(late, at(20, 0), at(20, 1, 10), zone, catchupDays = 2).filterIsInstance<CatchupEntry.Item>().map { it.programme.title })
            .containsExactly("News", "Overnight").inOrder()
    }

    @Test fun `without an archive nothing aired is replayable`() {
        val e = CatchupDay.entries(listing, at(19, 0), now, zone, catchupDays = null)
        assertThat((e.first() as CatchupEntry.Item).state).isEqualTo(CatchupEntry.State.GONE)
    }

    @Test fun `days stay calendar days across the clocks going back`() {
        // British Summer Time ends on 25 Oct 2026: that day is 25 hours long.
        val days = CatchupDay.days(LocalDateTime.of(2026, 10, 26, 12, 0).atZone(zone).toInstant().toEpochMilli(), zone)
        val oct25 = LocalDateTime.of(2026, 10, 25, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertThat(days).contains(oct25)
        assertThat(CatchupDay.nextDay(oct25, zone) - oct25).isEqualTo(25 * 3_600_000L)
    }
}
