package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId

class CatchupTest {
    // 2026-11-15 18:30:00 UTC, a 90-minute programme, watched at 21:00 UTC.
    private val start = 1_794_767_400_000L
    private val end = start + 90 * 60_000L
    private val now = start + 150 * 60_000L

    @Test fun `archive window`() {
        assertThat(Catchup.available(3, start, now)).isTrue()
        assertThat(Catchup.available(0, start, now)).isFalse()
        assertThat(Catchup.available(null, start, now)).isFalse()
        assertThat(Catchup.available(1, start - 2 * 86_400_000L, now)).isFalse() // older than the archive
        assertThat(Catchup.available(3, now + 60_000, now)).isFalse() // not started yet
    }

    @Test fun `xtream archive uses the panel's time zone and whole minutes`() {
        val url = Catchup.xtream("http://panel.example:8080/", "me", "p@ss word", 1234, start, end + 10_000, ZoneId.of("America/New_York"))
        assertThat(url).isEqualTo("http://panel.example:8080/timeshift/me/p%40ss%20word/91/2026-11-15:13-30/1234.ts")
    }

    @Test fun `default and append fill the template`() {
        assertThat(Catchup.m3u("http://x/live/1.ts", "default", "http://x/arch/1.ts?start={utc}&end={utcend}&d={duration:60}", start, end, now))
            .isEqualTo("http://x/arch/1.ts?start=1794767400&end=1794772800&d=90")
        assertThat(Catchup.m3u("http://x/live/1.m3u8", "append", "?utc=\${start}&lutc=\${now}", start, end, now))
            .isEqualTo("http://x/live/1.m3u8?utc=1794767400&lutc=1794776400")
        assertThat(Catchup.m3u("http://x/1.ts", "default", "http://x/{Y}/{m}/{d}/{H}-{M}.ts?o={offset:60}", start, end, now))
            .isEqualTo("http://x/2026/11/15/18-30.ts?o=150")
        assertThat(Catchup.fill("\${start:Y-m-d H:M:S}|{utcend:YmdHMS}", start, end, now)).isEqualTo("2026-11-15 18:30:00|20261115200000")
        assertThat(Catchup.fill("{unknown}", start, end, now)).isEqualTo("{unknown}")
    }

    @Test fun `shift adds utc and lutc to the live address`() {
        assertThat(Catchup.m3u("http://x/live.m3u8?token=a", "shift", null, start, end, now))
            .isEqualTo("http://x/live.m3u8?token=a&utc=1794767400&lutc=1794776400")
    }

    @Test fun `flussonic paths for hls and mpeg-ts`() {
        assertThat(Catchup.m3u("http://fs.example/ch1/index.m3u8?token=t", "flussonic", null, start, end, now))
            .isEqualTo("http://fs.example/ch1/index-1794767400-5400.m3u8?token=t")
        assertThat(Catchup.m3u("http://fs.example/ch1/mpegts?token=t", "fs", null, start, end, now))
            .isEqualTo("http://fs.example/ch1/timeshift_abs-1794767400.ts?token=t")
    }

    @Test fun `xc paths in an m3u, and no rule means no address`() {
        assertThat(Catchup.m3u("http://h:80/live/u/p/42.m3u8", "xc", null, start, end, now))
            .isEqualTo("http://h:80/timeshift/u/p/90/2026-11-15:18-30/42.m3u8")
        assertThat(Catchup.m3u("http://h/u/p/42", "xc", null, start, end, now)).isEqualTo("http://h/timeshift/u/p/90/2026-11-15:18-30/42.ts")
        assertThat(Catchup.m3u("http://x/1.ts", "default", null, start, end, now)).isNull()
        assertThat(Catchup.m3u("http://x/weird", "flussonic", null, start, end, now)).isNull()
    }

    @Test fun `archive days without a template use xtream paths only for xtream-shaped addresses`() {
        // get.php playlists: catch-up days, no type, no source.
        assertThat(Catchup.m3u("http://panel.tv:8080/u/p/42.ts", null, null, start, end, now)).isEqualTo("http://panel.tv:8080/timeshift/u/p/90/2026-11-15:18-30/42.ts")
        assertThat(Catchup.m3u("http://panel.tv/live/u/p/42.m3u8", "default", null, start, end, now)).isEqualTo("http://panel.tv/timeshift/u/p/90/2026-11-15:18-30/42.m3u8")
        // A CDN path with three segments is not guessed at.
        assertThat(Catchup.m3u("http://cdn.example/channels/hd/42.ts", null, null, start, end, now)).isNull()
        // "append" without a template falls back to the utc/lutc query.
        assertThat(Catchup.m3u("http://x/live.m3u8", "append", null, start, end, now)).isEqualTo("http://x/live.m3u8?utc=1794767400&lutc=1794776400")
    }

    @Test fun `start granularity follows what the address can express`() {
        assertThat(Catchup.startGranularityMs(xtream = true, type = null, source = null)).isEqualTo(60_000)
        assertThat(Catchup.startGranularityMs(false, "shift", null)).isEqualTo(1_000)
        assertThat(Catchup.startGranularityMs(false, "xc", null)).isEqualTo(60_000)
        assertThat(Catchup.startGranularityMs(false, "default", "http://x/a.ts?start={utc}")).isEqualTo(1_000)
        assertThat(Catchup.startGranularityMs(false, "default", "http://x/{Y}{m}{d}/{H}-{M}.ts")).isEqualTo(60_000)
        assertThat(Catchup.startGranularityMs(false, "default", "http://x/\${start:Y-m-d H:M:S}.ts")).isEqualTo(1_000)
        assertThat(Catchup.startGranularityMs(false, null, null, "http://panel.tv:8080/u/p/42.ts")).isEqualTo(60_000)
    }
}

class CatchupFlussonicTest {
    private val start = 1_794_767_400_000L // 2026-11-15 18:30 UTC
    private val end = start + 90 * 60_000L
    private val after = start + 150 * 60_000L // the programme has ended
    private val during = start + 30 * 60_000L // still on air

    private fun fs(live: String, type: String = "flussonic", now: Long = after) = Catchup.m3u(live, type, null, start, end, now)

    @Test fun `ended programmes get a fixed window, programmes on air a window up to now`() {
        assertThat(fs("https://fs.example/sport1/index.m3u8?token=t")).isEqualTo("https://fs.example/sport1/index-1794767400-5400.m3u8?token=t")
        assertThat(fs("https://fs.example/sport1/index.m3u8?token=t", now = during)).isEqualTo("https://fs.example/sport1/index-1794767400-now.m3u8?token=t")
        assertThat(fs("https://fs.example/sport1/video.m3u8")).isEqualTo("https://fs.example/sport1/video-1794767400-5400.m3u8")
        assertThat(fs("https://fs.example/sport1/tracks-v1a1/mono.m3u8")).isEqualTo("https://fs.example/sport1/tracks-v1a1/mono-1794767400-5400.m3u8")
    }

    @Test fun `dash and mpeg-ts outputs`() {
        assertThat(fs("https://fs.example/sport1/index.mpd")).isEqualTo("https://fs.example/sport1/index-1794767400-5400.mpd")
        assertThat(fs("https://fs.example/sport1/index.mpd", now = during)).isEqualTo("https://fs.example/sport1/index-1794767400-now.mpd")
        assertThat(fs("http://fs.example:8080/sport1/mpegts?token=t")).isEqualTo("http://fs.example:8080/sport1/timeshift_abs-1794767400.ts?token=t")
        assertThat(fs("http://fs.example/sport1/index.ts")).isEqualTo("http://fs.example/sport1/timeshift_abs-1794767400.ts")
    }

    @Test fun `flussonic-hls and flussonic-ts ask for that form whatever the live address uses`() {
        assertThat(fs("http://fs.example/sport1/mpegts?token=t", "flussonic-hls")).isEqualTo("http://fs.example/sport1/index-1794767400-5400.m3u8?token=t")
        assertThat(fs("http://fs.example/sport1/index.m3u8?token=t", "flussonic-ts")).isEqualTo("http://fs.example/sport1/timeshift_abs-1794767400.ts?token=t")
        assertThat(fs("http://fs.example/sport1/index.m3u8", "flussonic-hls")).isEqualTo("http://fs.example/sport1/index-1794767400-5400.m3u8")
        assertThat(fs("http://fs.example/sport1", "flussonic")).isNull() // no output name: nothing to build on
    }

    @Test fun `flussonic is recognised without a catchup type only from names nobody else uses`() {
        assertThat(Catchup.m3u("http://fs.example/sport1/mpegts", null, null, start, end, after)).isEqualTo("http://fs.example/sport1/timeshift_abs-1794767400.ts")
        assertThat(Catchup.m3u("http://fs.example/sport1/video.m3u8", "default", null, start, end, after)).isEqualTo("http://fs.example/sport1/video-1794767400-5400.m3u8")
        assertThat(Catchup.m3u("http://cdn.example/sport1/index.m3u8", null, null, start, end, after)).isNull() // too common a name to guess
        assertThat(Catchup.startGranularityMs(false, null, null, "http://fs.example/sport1/mpegts")).isEqualTo(1_000)
    }

    @Test fun `the style of each channel is told apart`() {
        assertThat(Catchup.style(true, null, null, "xtream://42")).isEqualTo(CatchupStyle.XTREAM)
        assertThat(Catchup.style(false, "fs", null, "http://x/a/index.m3u8")).isEqualTo(CatchupStyle.FLUSSONIC)
        assertThat(Catchup.style(false, "flussonic-ts", null, "http://x/a/index.m3u8")).isEqualTo(CatchupStyle.FLUSSONIC)
        assertThat(Catchup.style(false, "shift", null, "http://x/a.m3u8")).isEqualTo(CatchupStyle.SHIFT)
        assertThat(Catchup.style(false, "append", "?utc={utc}", "http://x/a.m3u8")).isEqualTo(CatchupStyle.APPEND)
        assertThat(Catchup.style(false, "append", null, "http://x/a.m3u8")).isEqualTo(CatchupStyle.SHIFT)
        assertThat(Catchup.style(false, "default", "http://x/{utc}.ts", "http://x/a.m3u8")).isEqualTo(CatchupStyle.TEMPLATE)
        assertThat(Catchup.style(false, null, null, "http://panel.tv:8080/u/p/42.ts")).isEqualTo(CatchupStyle.XC)
        assertThat(Catchup.style(false, null, null, "http://fs.example/sport1/mpegts")).isEqualTo(CatchupStyle.FLUSSONIC)
        assertThat(Catchup.style(false, null, null, "http://cdn.example/a/index.m3u8")).isEqualTo(CatchupStyle.UNKNOWN)
    }

    @Test fun `the archive window says why a programme cannot be played`() {
        val now = start + 60_000
        assertThat(Catchup.check(7, start - 6 * 86_400_000L, now)).isEqualTo(ArchiveCheck.Ok)
        assertThat(Catchup.check(3, start - 4 * 86_400_000L, now)).isEqualTo(ArchiveCheck.Expired(3))
        assertThat(ArchiveCheck.Expired(3).message).isEqualTo("This programme is older than the channel's 3-day archive")
        assertThat(ArchiveCheck.Expired(1).message).isEqualTo("This programme is older than the channel's 1-day archive")
        assertThat(Catchup.check(0, start, now)).isEqualTo(ArchiveCheck.NoArchive)
        assertThat(Catchup.check(null, start, now)).isEqualTo(ArchiveCheck.NoArchive)
        assertThat(Catchup.check(3, now + 1, now)).isEqualTo(ArchiveCheck.NotStarted)
        assertThat(ArchiveCheck.Ok.message).isNull()
    }

    @Test fun `xtream zones to try when the panel says none`() {
        assertThat(Catchup.xtreamZoneCandidates(java.time.ZoneId.of("America/New_York")))
            .containsExactly(java.time.ZoneId.of("America/New_York"), java.time.ZoneOffset.UTC).inOrder()
        assertThat(Catchup.xtreamZoneCandidates(java.time.ZoneId.of("UTC"))).hasSize(1)
    }
}
