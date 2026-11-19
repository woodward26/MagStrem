package com.magstrem.data.metadata

import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class IntroDbClientTest {
    // The documented v4 example answer (theintrodb.org/docs).
    private val sample = """{"tvdb_id":71663,"type":"tv",
        "intro":[{"start_ms":null,"end_ms":23000}],
        "recap":[{"start_ms":25000,"end_ms":134000}],
        "credits":[{"start_ms":5801777,"end_ms":6371111},{"start_ms":6408000,"end_ms":null}],
        "preview":[{"start_ms":1680000,"end_ms":1740000}]}"""

    @Test fun `parses every kind, open starts and ends, in time order`() {
        val s = IntroDbClient.parse(sample, durationMs = 6_500_000)
        assertThat(s.map { it.kind }).containsExactly(SkipKind.INTRO, SkipKind.RECAP, SkipKind.PREVIEW, SkipKind.CREDITS, SkipKind.CREDITS).inOrder()
        assertThat(s.first()).isEqualTo(SkipSegment(SkipKind.INTRO, 0, 23_000))
        assertThat(s.last()).isEqualTo(SkipSegment(SkipKind.CREDITS, 6_408_000, 6_500_000))
        // Without the duration an open end cannot be placed: that segment is left out.
        assertThat(IntroDbClient.parse(sample, durationMs = null).count { it.kind == SkipKind.CREDITS }).isEqualTo(1)
        assertThat(IntroDbClient.parse("not json", 1)).isEmpty()
    }

    @Test fun `the active segment follows the playhead and stops a second before the end`() {
        val s = IntroDbClient.parse(sample, 6_500_000)
        assertThat(IntroDbClient.active(s, 10_000)?.kind).isEqualTo(SkipKind.INTRO)
        assertThat(IntroDbClient.active(s, 22_500)).isNull()
        assertThat(IntroDbClient.active(s, 24_000)).isNull()
        assertThat(IntroDbClient.active(s, 30_000)?.kind).isEqualTo(SkipKind.RECAP)
    }

    @Test fun `asks by tmdb id with season, episode and duration, and treats 404 as no data`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(sample))
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no submissions for this media","code":"no_submissions"}"""))
            val c = IntroDbClient(OkHttpClient(), server.url("/v4/"))
            assertThat(c.segments(1399, null, 1, 2, 3_600_000)).isNotEmpty()
            val req = server.takeRequest()
            assertThat(req.path).isEqualTo("/v4/media?tmdb_id=1399&season=1&episode=2&duration_ms=3600000")
            assertThat(req.getHeader("Authorization")).isNull() // no key, nothing identifying
            assertThat(c.segments(null, "tt0111161", null, null, null)).isEmpty()
            assertThat(server.takeRequest().path).isEqualTo("/v4/media?imdb_id=tt0111161")
            assertThat(c.segments(null, null, null, null, null)).isEmpty() // no id: no request
            assertThat(server.requestCount).isEqualTo(2)
        }
    }
}
