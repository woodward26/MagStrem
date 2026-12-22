package com.magstrem.data.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingPlannerTest {
    private val h = 3_600_000L
    private val m = 60_000L
    private fun rec(id: Long, start: Long, stop: Long, playlist: Long = 1, pre: Long = 2 * m, post: Long = 5 * m) =
        PlannedRecording(id, playlist, "c$id", start, stop, pre, post)

    @Test fun `padding creates conflicts that unpadded windows would not`() {
        val a = rec(1, 0, h)          // records until 65 min
        val b = rec(2, h + 4 * m, 2 * h) // starts recording at 62 min
        val c = rec(3, 0, h, playlist = 2) // other account: separate limit
        val conflicts = RecordingPlanner.conflicts(listOf(a, b, c))
        assertThat(conflicts.map { it.recording.id }).containsExactly(1L, 2L)
        assertThat(RecordingPlanner.conflicts(listOf(a, b, c)) { 2 }).isEmpty() // account allows 2 streams
        assertThat(RecordingPlanner.conflicts(listOf(rec(1, 0, h), rec(2, h + 10 * m, 2 * h)))).isEmpty()
    }

    @Test fun `due and next wake`() {
        val a = rec(1, 10 * m, 20 * m)
        val b = rec(2, 60 * m, 90 * m)
        assertThat(RecordingPlanner.due(listOf(a, b), 9 * m).map { it.id }).containsExactly(1L) // pre-padding started
        assertThat(RecordingPlanner.due(listOf(a, b), 30 * m)).isEmpty()
        // Recording: the watchdog wakes within two minutes; between recordings, at the next start.
        assertThat(RecordingPlanner.nextWake(listOf(a, b), 9 * m)).isEqualTo(9 * m + RecordingPlanner.WATCHDOG_MS)
        assertThat(RecordingPlanner.nextWake(listOf(a, b), 24 * m)).isEqualTo(25 * m)
        assertThat(RecordingPlanner.nextWake(listOf(a, b), 30 * m)).isEqualTo(58 * m) // b starts with two minutes of padding
        assertThat(RecordingPlanner.nextWake(listOf(a, b), 100 * m)).isNull()
    }

    @Test fun `file names are safe and informative`() {
        val name = RecordingPlanner.fileName(1_800_000_000_000L, "UK: Sports/HD", "Match: A vs B?", zoneOffsetMs = 0)
        assertThat(name).matches("""\d{4}-\d{2}-\d{2} \d{4} - UK Sports HD - Match A vs B\.ts""")
        assertThat(RecordingPlanner.fileName(0, "C", "")).endsWith(" - C - Recording.ts")
    }

    @Test fun `series rule matches airings and skips repeats`() {
        val rule = SeriesRule(1, "The News Hour", 1, null, newOnly = false)
        val guide = listOf(
            GuideProgramme(1, "a", "The News Hour (1)", "S1 E5", 10 * h, 11 * h, true),
            GuideProgramme(1, "b", "THE NEWS HOUR", "S1 E5", 14 * h, 15 * h, false),   // repeat of the same episode
            GuideProgramme(1, "a", "The News Hour", "S1 E6", 34 * h, 35 * h, true),
            GuideProgramme(1, "a", "The News Hour", null, 58 * h, 59 * h, false),      // untagged: keyed by start
            GuideProgramme(2, "a", "The News Hour", "S1 E6", 34 * h, 35 * h, true),    // other playlist
            GuideProgramme(1, "a", "News Hour Special", null, 60 * h, 61 * h, true),   // different title
        )
        val already = listOf(PlannedRecording(9, 1, "a", 10 * h, 11 * h, 0, 0, episode = "S1 E5", title = "The News Hour"))
        val due = SeriesMatcher.newAirings(rule, guide, already, now = 0)
        assertThat(due.map { it.startMillis / h }).containsExactly(34L, 58L).inOrder()
        val newOnly = SeriesMatcher.newAirings(rule.copy(newOnly = true, channelRemoteId = "a"), guide, emptyList(), 0)
        assertThat(newOnly.map { it.startMillis / h }).containsExactly(10L, 34L).inOrder()
    }

    @Test fun `another show with the same episode tag or start time does not stop a recording`() {
        val rule = SeriesRule(1, "Harbour Lights", 1, null, newOnly = false)
        val other = listOf(PlannedRecording(9, 1, "a", 5 * h, 6 * h, 0, 0, episode = "S1 E5", title = "Space Patrol"))
        val sameTag = GuideProgramme(1, "b", "Harbour Lights", "S1 E5", 10 * h, 11 * h, true)
        val sameStart = GuideProgramme(1, "b", "Harbour Lights", "S1 E6", 5 * h, 6 * h, true)
        assertThat(SeriesMatcher.newAirings(rule, listOf(sameTag), other, now = 0)).containsExactly(sameTag)
        assertThat(SeriesMatcher.newAirings(rule, listOf(sameStart), other, now = 0)).containsExactly(sameStart)
    }

    @Test fun `the same show on two channels at once is recorded once`() {
        val rule = SeriesRule(1, "Harbour Lights", 1, null, newOnly = false)
        val hd = GuideProgramme(1, "hd", "Harbour Lights", "S1 E5", 10 * h, 11 * h, true)
        val sd = GuideProgramme(1, "sd", "Harbour Lights", null, 10 * h, 11 * h, true)
        assertThat(SeriesMatcher.newAirings(rule, listOf(hd, sd), emptyList(), now = 0)).containsExactly(hd)
        val picked = listOf(PlannedRecording(9, 1, "hd", 10 * h, 11 * h, 0, 0, episode = "S1 E5", title = "Harbour Lights"))
        assertThat(SeriesMatcher.newAirings(rule, listOf(sd), picked, now = 0)).isEmpty()
    }

    @Test fun `a word rule matches whole words in the title or episode title`() {
        val rule = SeriesRule(1, "grand prix", 1, null, newOnly = false, byWord = true)
        fun p(title: String, sub: String?, at: Long) = GuideProgramme(1, "a", title, null, at * h, (at + 1) * h, false, subTitle = sub)
        val guide = listOf(
            p("Motor racing: Grand Prix, live", null, 1), p("Motor Racing", "The Grand Prix of Harbour City", 3),
            p("The Grand Prixes", null, 5), p("Grand Designs of Prix Street", null, 7),
        )
        assertThat(SeriesMatcher.newAirings(rule, guide, emptyList(), 0).map { it.startMillis / h }).containsExactly(1L, 3L).inOrder()
        // A blank word matches nothing rather than everything.
        assertThat(SeriesMatcher.newAirings(rule.copy(title = " - "), guide, emptyList(), 0)).isEmpty()
    }

    @Test fun `a word rule never plans more at once than the account allows, and takes the repeat instead`() {
        val rule = SeriesRule(1, "football", 1, null, newOnly = false, byWord = true, prePaddingMs = m, postPaddingMs = 5 * m)
        fun p(title: String, ep: String?, at: Long) = GuideProgramme(1, "a$at$title", title, ep, at, at + h, false)
        val first = p("Football: Reds", "S1 E1", 10 * h)
        val clash = p("Football: Blues", "S1 E2", 10 * h + 30 * m)
        val clashRepeat = p("Football: Blues", "S1 E2", 20 * h)
        val guide = listOf(first, clash, clashRepeat)
        assertThat(SeriesMatcher.newAirings(rule, guide, emptyList(), 0, busy = emptyList(), maxAtOnce = 1)).containsExactly(first, clashRepeat).inOrder()
        assertThat(SeriesMatcher.newAirings(rule, guide, emptyList(), 0, busy = emptyList(), maxAtOnce = 2)).containsExactly(first, clash).inOrder()
        // Something else already planned then counts too.
        val busy = listOf(PlannedRecording(7, 1, "z", 9 * h, 10 * h, 0, 0, title = "Film"))
        assertThat(SeriesMatcher.newAirings(rule, listOf(first), busy, 0, busy = busy, maxAtOnce = 1)).isEmpty()
    }
}
