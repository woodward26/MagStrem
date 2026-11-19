package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CatchupClockTest {
    // A 30-minute programme from 20:00.
    private val start = 1_800_000_000_000L
    private val stop = start + 30 * 60_000L

    @Test fun `elapsed and remaining on a 30-minute programme`() {
        val t = ArchiveTimeline(start, stop, archiveStartMs = start, nowMs = stop + 3_600_000)
        val shown = start + 19 * 60_000 + 34_000 // 20:19:34
        assertThat(CatchupClock.elapsedMs(t, shown)).isEqualTo(19 * 60_000L + 34_000)
        assertThat(CatchupClock.remainingMs(t, shown)).isEqualTo(10 * 60_000L + 26_000)
        assertThat(CatchupClock.elapsedOfLength(t, shown)).isEqualTo("19:34 / 30:00")
        // Never below zero or past the length, whatever the clock says.
        assertThat(CatchupClock.elapsedOfLength(t, start - 60_000)).isEqualTo("0:00 / 30:00")
        assertThat(CatchupClock.remainingMs(t, stop + 60_000)).isEqualTo(0)
    }

    @Test fun `delay from live, and the live edge of a programme still on air`() {
        // Ended an hour ago: 1 h 12 m behind live at 20:18.
        val ended = ArchiveTimeline(start, stop, archiveStartMs = start, nowMs = start + 90 * 60_000)
        assertThat(CatchupClock.behindLive(ended, start + 18 * 60_000)).isEqualTo("−1h 12m from live")
        assertThat(CatchupClock.atLiveEdge(ended, stop)).isFalse() // an ended programme has no live edge

        // Still on air at 20:20: at the edge (within 30 s) there is no delay badge and no "Jump to live".
        val onAir = ArchiveTimeline(start, stop, archiveStartMs = start, nowMs = start + 20 * 60_000)
        assertThat(CatchupClock.atLiveEdge(onAir, onAir.nowMs - 20_000)).isTrue()
        assertThat(CatchupClock.behindLive(onAir, onAir.nowMs - 20_000)).isNull()
        assertThat(CatchupClock.atLiveEdge(onAir, onAir.nowMs - 8 * 60_000)).isFalse()
        assertThat(CatchupClock.behindLive(onAir, onAir.nowMs - 8 * 60_000)).isEqualTo("−8m from live")
    }

    @Test fun `durations over an hour show hours`() {
        assertThat(CatchupClock.duration(3_909_000)).isEqualTo("1:05:09")
        assertThat(CatchupClock.duration(-5)).isEqualTo("0:00")
    }
}
