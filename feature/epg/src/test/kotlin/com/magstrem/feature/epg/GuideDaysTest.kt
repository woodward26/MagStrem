package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class GuideDaysTest {
    private val zone = ZoneId.of("America/New_York")
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()

    @Test fun `days run from the oldest archive day to the last downloaded`() {
        val days = GuideDays.days(at(6, 20), at(11, 3), zone)
        assertThat(days).containsExactly(at(6, 0), at(7, 0), at(8, 0), at(9, 0), at(10, 0), at(11, 0)).inOrder()
        assertThat(GuideDays.days(at(8, 20), at(8, 19), zone)).isEmpty()
    }

    @Test fun `labels read Now, Yesterday, Tomorrow, then weekday and date`() {
        val now = at(8, 20, 30)
        assertThat(GuideDays.label(at(8, 0), now, zone)).isEqualTo("Now")
        assertThat(GuideDays.label(at(7, 0), now, zone)).isEqualTo("Yesterday")
        assertThat(GuideDays.label(at(9, 0), now, zone)).isEqualTo("Tomorrow")
        assertThat(GuideDays.label(at(10, 0), now, zone)).startsWith("Thu")
        assertThat(GuideDays.dayOf(now, zone)).isEqualTo(at(8, 0))
    }
}
