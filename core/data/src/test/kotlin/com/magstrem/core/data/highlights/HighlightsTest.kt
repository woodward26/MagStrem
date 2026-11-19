package com.magstrem.core.data.highlights

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import org.junit.Test

class HighlightsTest {
    // The shape of a YouTube Data API v3 search answer (part=snippet, type=video), trimmed.
    private val youtube = """{"kind":"youtube#searchListResponse","items":[
        {"id":{"kind":"youtube#video","videoId":"Ab3_x-9QwEr"},"snippet":{"publishedAt":"2026-11-19T04:10:00Z","channelTitle":"NBA",
          "title":"PISTONS at LAKERS | FULL GAME HIGHLIGHTS | November 18, 2026","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/Ab3_x-9QwEr/hqdefault.jpg"}}}},
        {"id":{"kind":"youtube#video","videoId":"Zz9_y-1PtXw"},"snippet":{"publishedAt":"2026-11-19T05:30:00Z","channelTitle":"House of Highlights",
          "title":"Doncic &amp; Reaves combine for 60","thumbnails":{"default":{"url":"https://i.ytimg.com/vi/Zz9_y-1PtXw/default.jpg"}}}},
        {"id":{"kind":"youtube#channel","channelId":"UC123"},"snippet":{"title":"A channel, not a video"}}
    ]}"""

    @Test fun `YouTube answers become highlights, titles unescaped, channels skipped`() {
        val items = Highlights.parseYouTube(youtube)
        assertThat(items.map { it.id }).containsExactly("yt:Ab3_x-9QwEr", "yt:Zz9_y-1PtXw").inOrder()
        assertThat(items[1].title).isEqualTo("Doncic & Reaves combine for 60")
        assertThat(items.all { it.source == HighlightSource.YOUTUBE }).isTrue()
        assertThat(items[0].imageUrl).startsWith("https://i.ytimg.com/")
        assertThat(Highlights.parseYouTube("""{"error":{"code":403,"message":"quota"}}""")).isEmpty()
        assertThat(Highlights.parseYouTube("not json")).isEmpty()
    }

    @Test fun `only sports and replay catalogs of an add-on are used`() {
        fun lib(id: String, name: String) = MediaLibrary(1, id, name, MediaType.MOVIE)
        assertThat(Highlights.isSportsCatalog(lib("nba_replays", "Full games"))).isTrue()
        assertThat(Highlights.isSportsCatalog(lib("x", "Football Highlights"))).isTrue()
        assertThat(Highlights.isSportsCatalog(lib("top", "Popular movies"))).isFalse()
        assertThat(Highlights.isSportsCatalog(lib("sportsman", "Sportsman films"))).isFalse() // whole words only
    }

    @Test fun `one list from both sources, newest first, undated add-on items after`() {
        val yt = Highlights.parseYouTube(youtube)
        val addon = listOf(
            HighlightItem("addon:5:a", "Lakers v Pistons replay", HighlightSource.ADDON, "Sports Replays", null, null, HighlightPlayback.Media("5:a")),
            HighlightItem("addon:5:b", "Old classic", HighlightSource.ADDON, "Sports Replays", null, 1_000L, HighlightPlayback.Media("5:b")),
        )
        val merged = Highlights.merge(yt, addon)
        assertThat(merged.map { it.id }).containsExactly("yt:Zz9_y-1PtXw", "yt:Ab3_x-9QwEr", "addon:5:b", "addon:5:a").inOrder()
        assertThat(merged.map { it.source }.toSet()).containsExactly(HighlightSource.YOUTUBE, HighlightSource.ADDON)
    }

    @Test fun `the router sends YouTube to the YouTube app and add-on titles to the player`() {
        val merged = Highlights.merge(Highlights.parseYouTube(youtube), listOf(HighlightItem("addon:5:a", "Replay", HighlightSource.ADDON, "A", null, null, HighlightPlayback.Media("5:a"))))
        assertThat(PlaybackRouter.route(merged.first())).isEqualTo(PlaybackRouter.Route.OpenYouTubeApp("Zz9_y-1PtXw"))
        assertThat(PlaybackRouter.route(merged.last())).isEqualTo(PlaybackRouter.Route.PlayInPlayer("5:a"))
    }
}
