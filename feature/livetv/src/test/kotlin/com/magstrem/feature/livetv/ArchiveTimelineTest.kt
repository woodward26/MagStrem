package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ArchiveTimelineTest {
    // A 60-minute programme from 20:00; the stream in hand starts at 20:14:00 (an Xtream address names whole minutes).
    private val start = 1_800_000_000_000L
    private val stop = start + 3_600_000
    private val t = ArchiveTimeline(start, stop, archiveStartMs = start + 14 * 60_000, nowMs = stop + 3_600_000)

    @Test fun `stream positions map onto the programme clock`() {
        assertThat(t.clockAt(37_000)).isEqualTo(start + 14 * 60_000 + 37_000)
        assertThat(t.clockAt(10 * 3_600_000L)).isEqualTo(stop) // never past the end
        assertThat(t.onAir).isFalse()
    }

    @Test fun `jumps seek inside the stream when they can and re-open the archive when they cannot`() {
        val duration = 46 * 60_000L // 20:14 to 21:00
        assertThat(t.inStream(start + 30 * 60_000, duration)).isEqualTo(16 * 60_000L)
        assertThat(t.inStream(start + 5 * 60_000, duration)).isNull() // before this stream begins
        assertThat(t.inStream(start + 30 * 60_000, null)).isNull() // length unknown: cannot seek
        assertThat(t.inStream(stop, duration)).isNull() // too close to the stream's end
    }

    @Test fun `jumps stay inside the programme and behind the live edge`() {
        assertThat(t.clamp(start - 60_000)).isEqualTo(start)
        assertThat(t.clamp(stop + 60_000)).isEqualTo(stop - ArchiveTimeline.LIVE_GUARD_MS)
        val onAir = t.copy(nowMs = start + 20 * 60_000)
        assertThat(onAir.onAir).isTrue()
        assertThat(onAir.availableUntilMs).isEqualTo(start + 20 * 60_000)
        assertThat(onAir.clamp(start + 50 * 60_000)).isEqualTo(start + 20 * 60_000 - ArchiveTimeline.LIVE_GUARD_MS)
    }
}
