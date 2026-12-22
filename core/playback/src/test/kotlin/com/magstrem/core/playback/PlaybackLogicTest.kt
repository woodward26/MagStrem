package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.StreamQuality
import org.junit.Test
import kotlin.random.Random

class SubtitlesTest {
    private val srt = "﻿1\r\n00:00:01,000 --> 00:00:03,500\r\n<i>Hello</i> there\r\n\r\n2\r\n00:00:04,250 --> 00:00:06,000\r\nTwo\r\nlines\r\n\r\n3\r\n00:00:07,000 --> 00:00:06,000\r\nbroken\r\n"
    private val vtt = "WEBVTT\n\nNOTE comment\n\n00:01.000 --> 00:03.500 align:start position:10%\nHello\n\nintro\n01:00:04.250 --> 01:00:06.000\n{\\an8}Top\n"

    @Test fun `parses srt and vtt quirks`() {
        val s = SubtitleParser.parse(srt)
        assertThat(s).containsExactly(SubtitleCue(1_000, 3_500, "Hello there"), SubtitleCue(4_250, 6_000, "Two\nlines")).inOrder()
        val v = SubtitleParser.parse(vtt)
        assertThat(v.map { it.startMs }).containsExactly(1_000L, 3_604_250L).inOrder()
        assertThat(v[1].text).isEqualTo("Top")
    }

    @Test fun `shifted webvtt round-trips`() {
        val cues = SubtitleParser.parse(srt)
        val out = SubtitleWriter.webVtt(cues, offsetMs = -1_500)
        assertThat(out).startsWith("WEBVTT")
        // The first cue now starts before 0 and is clamped; the second moves by 1.5 s.
        assertThat(SubtitleParser.parse(out)).containsExactly(SubtitleCue(0, 2_000, "Hello there"), SubtitleCue(2_750, 4_500, "Two\nlines")).inOrder()
    }

    @Test fun `auto sync finds the offset between two timelines despite noise`() {
        val rnd = Random(7)
        var t = 5_000L
        val reference = (0 until 300).map { i -> t += 1_500 + rnd.nextLong(4_000); SubtitleCue(t, t + 1_200, "line $i") }
        // Target: same dialogue 2.3 s late, timing jitter ±80 ms, 20 % of lines missing, plus 30 extra cues.
        val target = reference.filter { rnd.nextDouble() > 0.2 }.map { it.copy(startMs = it.startMs + 2_300 + rnd.nextLong(-80, 80)) } +
            (0 until 30).map { SubtitleCue(rnd.nextLong(600_000), 0, "sign") }
        val r = SubtitleSync.autoOffset(reference, target.sortedBy { it.startMs })!!
        assertThat(r.offsetMs).isIn(-2_400L..-2_200L)
        assertThat(r.confidence).isGreaterThan(0.6)
    }

    @Test fun `auto sync refuses unrelated subtitles`() {
        val rnd = Random(3)
        val a = (0 until 200).map { SubtitleCue(rnd.nextLong(3_600_000), 0, "a") }.sortedBy { it.startMs }
        val b = (0 until 200).map { SubtitleCue(rnd.nextLong(3_600_000), 0, "b") }.sortedBy { it.startMs }
        assertThat(SubtitleSync.autoOffset(a, b)).isNull()
    }

    @Test fun `sync by ear`() {
        assertThat(SubtitleSync.byEar(heardAtMs = 10_000, sawAtMs = 12_500)).isEqualTo(-2_500)
    }
}

class PlaybackLogicTest {
    private val modes = listOf(
        DisplayMode(1, 3840, 2160, 60f), DisplayMode(2, 3840, 2160, 59.94f), DisplayMode(3, 3840, 2160, 50f),
        DisplayMode(4, 3840, 2160, 24f), DisplayMode(5, 3840, 2160, 23.976f), DisplayMode(6, 1920, 1080, 25f),
    )

    @Test fun `refresh rate matching picks exact rates and keeps fitting modes`() {
        val current = modes[0]
        assertThat(DisplayModeChooser.choose(modes, current, 23.976f)?.id).isEqualTo(5)
        assertThat(DisplayModeChooser.choose(modes, current, 24f)?.id).isEqualTo(4)
        assertThat(DisplayModeChooser.choose(modes, current, 25f)?.id).isEqualTo(3) // 50 Hz, same resolution
        assertThat(DisplayModeChooser.choose(modes, current, 29.97f)?.id).isEqualTo(2)
        assertThat(DisplayModeChooser.choose(modes, current, 30f)).isNull() // 60 Hz already fits
        assertThat(DisplayModeChooser.choose(modes, current, 0f)).isNull()
        assertThat(DisplayModeChooser.fits(60f, 59.94f)).isFalse()
    }

    @Test fun `with 50-60 only, broadcast rates move between 50 and 60 Hz and film rates never switch`() {
        val at60 = modes[0]
        assertThat(DisplayModeChooser.choose(modes, at60, 25f, only5060 = true)?.id).isEqualTo(3)
        assertThat(DisplayModeChooser.choose(modes, at60, 50f, only5060 = true)?.id).isEqualTo(3)
        assertThat(DisplayModeChooser.choose(modes, at60, 29.97f, only5060 = true)?.id).isEqualTo(2)
        assertThat(DisplayModeChooser.choose(modes, at60, 23.976f, only5060 = true)).isNull() // stays on 60 Hz
        assertThat(DisplayModeChooser.choose(modes, at60, 24f, only5060 = true)).isNull()
        val at50 = modes[2]
        assertThat(DisplayModeChooser.choose(modes, at50, 60f, only5060 = true)?.id).isEqualTo(1)
        assertThat(DisplayModeChooser.choose(modes, at50, 30f, only5060 = true)?.id).isEqualTo(1)
        assertThat(DisplayModeChooser.choose(modes, at50, 25f, only5060 = true)).isNull() // already fits
        // Without the option the film rate still gets its own mode.
        assertThat(DisplayModeChooser.choose(modes, at50, 24f)?.id).isEqualTo(4)
    }

    @Test fun `retries wait longer each time, capped, and never all at the same instant`() {
        assertThat((1..5).map { RetryBackoff.delayMs(it, random = { 0.5 }) }).containsExactly(500L, 1_000L, 2_000L, 4_000L, 8_000L).inOrder()
        assertThat(RetryBackoff.delayMs(9, random = { 0.5 })).isEqualTo(8_000) // capped
        assertThat(RetryBackoff.delayMs(3, random = { 0.0 })).isEqualTo(1_600) // a fifth sooner
        assertThat(RetryBackoff.delayMs(3, random = { 1.0 })).isEqualTo(2_400) // a fifth later
        assertThat(RetryBackoff.delayMs(0, random = { 0.5 })).isEqualTo(500)
        val spread = (1..200).map { RetryBackoff.delayMs(2) }.toSet()
        assertThat(spread.size).isGreaterThan(20) // really spread out
        assertThat(spread.all { it in 800..1_200 }).isTrue()
    }

    @Test fun `gain boosts quiet audio and rounds off peaks without wrapping`() {
        val g = Gain.dbToLinear(6f)
        assertThat(g).isWithin(0.01f).of(1.995f)
        assertThat(Gain.pcm16(1_000, g).toInt()).isIn(1_990..2_000)
        val loud = Gain.pcm16(30_000, g)
        assertThat(loud.toInt()).isIn(29_000..32_767)
        assertThat(Gain.pcm16((-32768).toShort(), 4f).toInt()).isAtLeast(-32768)
        assertThat(Gain.float(0.5f, 1f)).isEqualTo(0.5f)
        // Monotonic: louder input never comes out quieter.
        var prev = -1f
        for (i in 0..100) { val y = Gain.softClip(i / 25f); assertThat(y).isAtLeast(prev); assertThat(y).isAtMost(1f); prev = y }
    }

    @Test fun `stall watchdog recovers a few times then gives up until playback resumes`() {
        val w = StallWatchdog(stallMs = 10_000, maxRecoveries = 2)
        w.onBuffering(0)
        assertThat(w.shouldRecover(9_999)).isFalse()
        assertThat(w.shouldRecover(10_000)).isTrue()
        assertThat(w.shouldRecover(15_000)).isFalse()
        assertThat(w.shouldRecover(20_000)).isTrue()
        assertThat(w.shouldRecover(40_000)).isFalse() // limit reached
        w.onPlaying()
        w.onBuffering(50_000)
        assertThat(w.shouldRecover(60_000)).isTrue()
    }

    @Test fun `sound but no picture - reopened once per channel, only while there is a picture to draw`() {
        val c = NoPictureCheck(graceMs = 8_000)
        fun run(from: Long, to: Long, playing: Boolean = true, video: Boolean = true, draw: Boolean = true, frame: Boolean = false) =
            (from..to).map { s -> c.sample(s * 1_000, playing, video, draw, frame) }
        // A frame drawn: never.
        assertThat(run(0, 30, frame = true)).doesNotContain(true)
        // No video track (radio), or nothing to draw on (no surface): never.
        assertThat(run(31, 60, video = false)).doesNotContain(true)
        assertThat(run(61, 90, draw = false)).doesNotContain(true)
        // Playing with a video track and no frame: due 8 s after it started playing, once.
        assertThat(run(100, 107)).doesNotContain(true)
        assertThat(c.sample(108_000, true, true, true, false)).isTrue()
        c.onReopen()
        assertThat(run(109, 200)).doesNotContain(true) // the one retry is used
        // Buffering resets the wait; a new channel gives the retry back.
        c.onTune()
        run(300, 305); run(306, 306, playing = false)
        assertThat(run(307, 314)).doesNotContain(true)
        assertThat(c.sample(315_000, true, true, true, false)).isTrue()
    }

    @Test fun `a live picture whose position stands still while playing is recovered`() {
        val w = StallWatchdog(frozenMs = 8_000, maxRecoveries = 2)
        // Moving: never.
        (0L..20L).forEach { s -> w.onPlayingAt(s * 1_000, s * 1_000); assertThat(w.shouldRecover(s * 1_000)).isFalse() }
        // Stands still from 21 s (last move at 20 s): frozen counted from the sample that first repeated it.
        (21L..27L).forEach { s -> w.onPlayingAt(s * 1_000, 20_000); assertThat(w.shouldRecover(s * 1_000)).isFalse() }
        w.onPlayingAt(28_000, 20_000)
        assertThat(w.shouldRecover(28_000)).isTrue()
        assertThat(w.lastWasFrozen).isTrue()
        // Re-opened: the count starts from the next samples, and a second freeze is allowed once more, then not.
        (29L..37L).forEach { s -> w.onPlayingAt(s * 1_000, 5_000) }
        assertThat(w.shouldRecover(37_000)).isTrue()
        (38L..60L).forEach { s -> w.onPlayingAt(s * 1_000, 6_000) }
        assertThat(w.shouldRecover(60_000)).isFalse() // limit reached
        // Moving again resets it.
        w.onPlayingAt(61_000, 7_000)
        (62L..70L).forEach { s -> w.onPlayingAt(s * 1_000, 7_000) }
        assertThat(w.shouldRecover(70_000)).isTrue()
    }

    @Test fun `a picture that stops while the sound goes on is reopened, twice at most`() {
        val c = FrozenPictureCheck(frozenMs = 10_000, steadyMs = 10_000, maxRecoveries = 2)
        var frames = 0
        fun moving(from: Long, to: Long) = (from..to).map { s -> frames += 50; c.sample(s * 1_000, true, true, frames) }
        fun still(from: Long, to: Long, playing: Boolean = true, draw: Boolean = true) = (from..to).map { s -> c.sample(s * 1_000, playing, draw, frames) }
        assertThat(moving(0, 30)).doesNotContain(true)
        assertThat(still(31, 39)).doesNotContain(true)
        assertThat(still(40, 40)).containsExactly(true)
        // Opened again and frozen again: once more, then left alone.
        c.onReopen(); frames = 0
        moving(42, 60)
        assertThat(still(61, 70)).contains(true)
        c.onReopen(); frames = 0
        moving(72, 90)
        assertThat(still(91, 200)).doesNotContain(true)
        // A minute of moving picture, or another channel, gives the tries back.
        moving(201, 265)
        assertThat(still(266, 275)).contains(true)
        c.onTune(); frames = 0
        moving(300, 311)
        assertThat(still(312, 322)).contains(true)
    }

    @Test fun `a still picture channel, a pause, or no screen to draw on is not a frozen picture`() {
        val c = FrozenPictureCheck(frozenMs = 10_000, steadyMs = 10_000)
        // One frame every eight seconds (a radio channel with a cover): never.
        assertThat((0L..120L).map { s -> c.sample(s * 1_000, true, true, (s / 8).toInt()) }).doesNotContain(true)
        c.onTune()
        (0L..30L).forEach { s -> c.sample(s * 1_000, true, true, s.toInt() * 50) }
        assertThat((31L..60L).map { s -> c.sample(s * 1_000, false, true, 1_500) }).doesNotContain(true)
        assertThat((61L..90L).map { s -> c.sample(s * 1_000, true, false, 1_500) }).doesNotContain(true)
    }

    @Test fun `pausing or buffering clears a freeze in progress`() {
        val w = StallWatchdog(frozenMs = 8_000, stallMs = 12_000)
        (0L..5L).forEach { s -> w.onPlayingAt(s * 1_000, 1_000) }
        w.onIdle() // paused
        (6L..10L).forEach { s -> w.onPlayingAt(s * 1_000, 1_000) }
        assertThat(w.shouldRecover(10_000)).isFalse()
        w.onBuffering(11_000)
        assertThat(w.shouldRecover(18_000)).isFalse()
        assertThat(w.shouldRecover(23_000)).isTrue()
        assertThat(w.lastWasFrozen).isFalse()
    }

    @Test fun `throughput ranking demotes versions the connection cannot carry`() {
        val q = listOf(StreamQuality.UHD, StreamQuality.HD, StreamQuality.FHD, StreamQuality.SD)
        assertThat(ThroughputRanking.order(q, null)).containsExactly(0, 2, 1, 3).inOrder()
        assertThat(ThroughputRanking.order(q, 8_000)).containsExactly(1, 3, 2, 0).inOrder() // 6.4 Mbit/s budget: HD first
        assertThat(ThroughputRanking.order(q, 40_000)).containsExactly(0, 2, 1, 3).inOrder()
        assertThat(ThroughputRanking.ewma(null, 10_000)).isEqualTo(10_000)
        assertThat(ThroughputRanking.ewma(10_000, 20_000)).isEqualTo(13_000)
    }

    @Test fun `speed steps cycle`() {
        assertThat(PlaybackSpeeds.next(1f)).isEqualTo(1.25f)
        assertThat(PlaybackSpeeds.next(2f)).isEqualTo(0.5f)
        assertThat(PlaybackSpeeds.label(1.5f)).isEqualTo("1.5×")
    }
}

class EpisodeNavigatorTest {
    private fun ep(n: Int, title: String, watched: Boolean = false) = com.magstrem.core.model.MediaItem(
        com.magstrem.core.model.MediaKey(1, "e$n"), com.magstrem.core.model.MediaType.EPISODE, title,
        seasonNumber = 2, episodeNumber = n, serverCompleted = watched,
    )
    private val eps = listOf(ep(3, "The Heist"), ep(1, "Pilot", watched = true), ep(2, "Fallout"), ep(12, "Finale"))

    @Test fun `search by number, season-episode or title`() {
        assertThat(EpisodeNavigator.apply(eps, "12").map { it.title }).containsExactly("Finale")
        assertThat(EpisodeNavigator.apply(eps, "e2").map { it.title }).containsExactly("Fallout")
        assertThat(EpisodeNavigator.apply(eps, "S2E3").map { it.title }).containsExactly("The Heist")
        assertThat(EpisodeNavigator.apply(eps, "s1e3")).isEmpty()
        assertThat(EpisodeNavigator.apply(eps, "fall").map { it.title }).containsExactly("Fallout")
    }

    @Test fun `sorting and unwatched filter`() {
        assertThat(EpisodeNavigator.apply(eps).map { it.episodeNumber }).containsExactly(1, 2, 3, 12).inOrder()
        assertThat(EpisodeNavigator.apply(eps, sort = EpisodeNavigator.Sort.NEWEST).map { it.episodeNumber }).containsExactly(12, 3, 2, 1).inOrder()
        assertThat(EpisodeNavigator.apply(eps, unwatchedOnly = true).map { it.episodeNumber }).containsExactly(2, 3, 12).inOrder()
    }
}
