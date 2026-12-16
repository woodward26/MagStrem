package com.magstrem.core.data.homescreen

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.StreamQuality
import com.magstrem.core.model.WatchProgress
import org.junit.Test

class WatchNextCardsTest {
    private val channel = Channel(
        id = 7, playlistId = 2, remoteId = "r7", number = 7, name = "News 24", categoryId = null, categoryName = null,
        logoUrl = "https://logos.example/news.png", tvgId = null, epgChannelId = null, variantKey = "news24",
        quality = StreamQuality.HD, isFavorite = false, catchupDays = null,
    )

    private fun entry(id: String, type: MediaType, at: Long, pos: Long = 600_000, dur: Long = 6_000_000, done: Boolean = false, poster: String? = null, series: String? = null) =
        ResumeEntry(
            MediaKey(3, id), type, "Title $id", series, if (type == MediaType.EPISODE) 1 else null, if (type == MediaType.EPISODE) 4 else null,
            poster, null, WatchProgress(MediaKey(3, id), pos, dur, at, done),
        )

    @Test fun `last channel first, then unfinished titles newest first - no live card when live TV is off`() {
        val cards = WatchNextCards.build(
            channel, 99, listOf(entry("a", MediaType.MOVIE, 10), entry("b", MediaType.EPISODE, 20, series = "The Show"), entry("c", MediaType.MOVIE, 30, done = true), entry("d", MediaType.SERIES, 40)),
            liveTvOff = false,
        )
        assertThat(cards.map { it.id }).containsExactly("live", "vod:3:b", "vod:3:a").inOrder()
        assertThat(cards[0].channel).isEqualTo(2L to "r7")
        assertThat(cards[0].image).isEqualTo("https://logos.example/news.png")
        val ep = cards[1]
        assertThat(ep.kind).isEqualTo(WatchNextCard.Kind.EPISODE)
        assertThat(ep.title).isEqualTo("The Show")
        assertThat(ep.episodeTitle).isEqualTo("Title b")
        assertThat(ep.season to ep.episode).isEqualTo(1 to 4)
        assertThat(ep.mediaKey).isEqualTo("3:b")
        assertThat(WatchNextCards.build(channel, 99, emptyList(), liveTvOff = true)).isEmpty()
    }

    @Test fun `artwork with a login, token or key is never handed to the launcher`() {
        assertThat(WatchNextCards.safeImage("https://image.tmdb.org/t/p/w500/abc.jpg")).isEqualTo("https://image.tmdb.org/t/p/w500/abc.jpg")
        assertThat(WatchNextCards.safeImage("http://192.168.1.5:8096/Items/1/Images/Primary?tag=9")).isNotNull()
        assertThat(WatchNextCards.safeImage("http://jf.local/Items/1/Images/Primary?api_key=SECRET")).isNull()
        assertThat(WatchNextCards.safeImage("http://plex.local/photo?X-Plex-Token=SECRET")).isNull()
        assertThat(WatchNextCards.safeImage("http://user:pw@host/logo.png")).isNull()
        assertThat(WatchNextCards.safeImage("http://host/live/user/pass/1.png")).isNull()
        assertThat(WatchNextCards.safeImage("file:///data/rec/thumb.jpg")).isNull()
        assertThat(WatchNextCards.safeImage(" ")).isNull()
    }

    @Test fun `plan updates cards in place, adds new ones and removes the rest`() {
        val a = WatchNextCard("live", WatchNextCard.Kind.LIVE_CHANNEL, "News", engagedAt = 1)
        val b = WatchNextCard("vod:3:b", WatchNextCard.Kind.MOVIE, "B", engagedAt = 2)
        val plan = WatchNextCards.plan(mapOf("live" to 11L, "vod:3:old" to 12L), listOf(a, b))
        assertThat(plan.update).containsExactly(11L to a)
        assertThat(plan.insert).containsExactly(b)
        assertThat(plan.delete).containsExactly(12L)
        assertThat(WatchNextCards.plan(mapOf("live" to 11L), emptyList()).delete).containsExactly(11L) // switched off
    }
}
