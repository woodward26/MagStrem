package com.magstrem.core.recommendations

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RecommenderTest {
    private val zone = ZoneId.of("Europe/London")
    private val r = LocalRecommender()
    private fun at(date: LocalDate, h: Int, m: Int = 0) = ZonedDateTime.of(date, LocalTime.of(h, m), zone).toInstant().toEpochMilli()
    private val monday = LocalDate.of(2026, 11, 2)
    private fun ch(key: String, start: Long, min: Long) = WatchEvent(WatchKind.CHANNEL, key, key, emptyList(), start, min * 60_000)

    private val channels = listOf("news", "sport", "kids", "film").map { Candidate(WatchKind.CHANNEL, it, it.uppercase(), emptyList()) }

    @Test fun `channels watched at this hour rank first, with a reason`() {
        val history = (0 until 10).flatMap { d ->
            val day = monday.plusDays(d.toLong())
            listOf(ch("news", at(day, 7, 30), 25), ch("sport", at(day, 20, 0), 90), ch("kids", at(day, 16, 0), 1)) // kids: zapping only
        }
        val now8pm = at(monday.plusDays(10), 20, 15) // a Thursday
        val evening = r.channelsForNow(history, channels, now8pm, zone, 3)
        assertThat(evening.first().key).isEqualTo("sport")
        assertThat(evening.first().reason).isEqualTo("You often watch this around 8 pm on weekdays") // 8 of the 10 days are weekdays
        assertThat(evening.map { it.key }).doesNotContain("kids")

        val morning = r.channelsForNow(history, channels, at(monday.plusDays(10), 7, 45), zone, 3)
        assertThat(morning.first().key).isEqualTo("news")
        assertThat(r.channelsForNow(history, channels, at(monday.plusDays(10), 3, 0), zone, 3)).isEmpty() // nothing near 3 am
    }

    @Test fun `old habits fade`() {
        val old = (0 until 10).map { ch("film", at(monday.minusDays(200L + it), 21, 0), 120) }
        val recent = (0 until 3).map { ch("sport", at(monday.minusDays(it.toLong() + 1), 21, 0), 60) }
        val res = r.channelsForNow(old + recent, channels, at(monday, 21, 0), zone, 2)
        assertThat(res.map { it.key }).containsExactly("sport")
    }

    @Test fun `media ranked by taste, watched titles excluded, explained`() {
        val now = at(monday, 20)
        val history = listOf(
            WatchEvent(WatchKind.MEDIA, "m1", "Alien", listOf("Sci-Fi", "Horror"), now - 86_400_000, 110 * 60_000),
            WatchEvent(WatchKind.MEDIA, "m2", "Arrival", listOf("Sci-Fi", "Drama"), now - 2 * 86_400_000, 100 * 60_000),
            WatchEvent(WatchKind.MEDIA, "m9", "Some Romcom", listOf("Romance", "Comedy"), now - 3 * 86_400_000, 60_000), // abandoned after 1 min
        )
        val candidates = listOf(
            Candidate(WatchKind.MEDIA, "c1", "Aliens", listOf("Sci-Fi", "Horror", "Action")),
            Candidate(WatchKind.MEDIA, "c2", "Notting Hill", listOf("Romance", "Comedy")),
            Candidate(WatchKind.MEDIA, "c3", "Contact", listOf("Sci-Fi", "Drama")),
            Candidate(WatchKind.MEDIA, "m1", "Alien", listOf("Sci-Fi", "Horror")),
            Candidate(WatchKind.MEDIA, "c4", "Dune", listOf("Sci-Fi"), alreadyWatched = true),
        )
        val res = r.media(history, candidates, now, 10)
        assertThat(res.map { it.key }).containsExactly("c3", "c1").inOrder()
        assertThat(res.first { it.key == "c1" }.reason).isEqualTo("Because you watched Alien")
        assertThat(res.first { it.key == "c3" }.reason).isEqualTo("Because you watched Arrival")
        assertThat(r.media(emptyList(), candidates, now, 10)).isEmpty() // no history, no guesses
    }
}
