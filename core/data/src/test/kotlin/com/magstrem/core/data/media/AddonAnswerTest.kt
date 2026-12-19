package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.data.addons.AddonManifests
import com.magstrem.data.addons.StremioAddonClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * What the Sources list says about each add-on: links, none, the add-on's error or no answer in time, in words the
 * viewer can act on, and never the address asked (it carries the add-on's configuration and debrid key).
 */
class AddonAnswerTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val manifest = AddonManifests.parse(
        """{"id":"org.test.scraper","version":"1.0.0","name":"Test Scraper","resources":["stream"],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[]}""",
    )

    @Before fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath.substringAfterLast('/')) {
                    "tt0000001.json" -> json("""{"streams":[{"name":"Test 4K","url":"https://cdn.example/a.mkv"},{"name":"Test 1080p","url":"https://cdn.example/b.mkv"}]}""")
                    "tt0000002.json" -> json("""{"streams":[]}""")
                    "tt0000003.json" -> MockResponse.Builder().code(404).build()
                    "tt0000004.json" -> MockResponse.Builder().code(500).body("oops").build()
                    "tt0000005.json" -> json("""{"streams":[]}""").newBuilder().headersDelay(5, TimeUnit.SECONDS).build()
                    "tt0000006.json" -> json("not json")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
            start()
        }
    }

    @After fun tearDown() { runCatching { server.close() } }

    private fun json(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()

    /** The add-on as installed with a secret in its address, the way debrid-configured add-ons are. */
    private fun client() = StremioAddonClient(http, 1, server.url("/secret-debrid-key-123/manifest.json").toString(), manifest)

    private fun ask(id: String, waitMs: Long = 3_000) = runBlocking { askAddon(client(), "movie", id, waitMs, Dispatchers.IO) }

    @Test fun `links are counted with the time taken`() {
        val (a, streams) = ask("tt0000001")
        assertThat(a.outcome).isEqualTo(AddonAnswer.Outcome.LINKS)
        assertThat(a.links).isEqualTo(2)
        assertThat(streams).hasSize(2)
        assertThat(a.text).startsWith("Test Scraper: 2 links in ")
    }

    @Test fun `an empty list and a 404 both mean no links for this title`() {
        assertThat(ask("tt0000002").first.text).startsWith("Test Scraper: no links for this title")
        assertThat(ask("tt0000003").first.outcome).isEqualTo(AddonAnswer.Outcome.NONE)
    }

    @Test fun `an error says what the add-on answered, without its address`() {
        val (a, streams) = ask("tt0000004")
        assertThat(a.outcome).isEqualTo(AddonAnswer.Outcome.FAILED)
        assertThat(a.text).isEqualTo("Test Scraper: the add-on returned HTTP 500")
        assertThat(streams).isEmpty()
        val bad = ask("tt0000006").first
        assertThat(bad.outcome).isEqualTo(AddonAnswer.Outcome.FAILED)
        assertThat(bad.text).contains("malformed")
        for (t in listOf(a.text, bad.text)) {
            assertThat(t).doesNotContain("secret-debrid-key")
            assertThat(t).doesNotContain(server.hostName)
        }
    }

    @Test fun `an add-on that takes too long is reported as no answer in time, and the wait is not longer than asked`() {
        val started = System.nanoTime()
        val (a, _) = ask("tt0000005", waitMs = 400)
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertThat(a.outcome).isEqualTo(AddonAnswer.Outcome.TIMED_OUT)
        assertThat(a.text).isEqualTo("Test Scraper: no answer within 0.4 s")
        assertThat(tookMs).isLessThan(2_500)
    }

    @Test fun `the report names where the IMDb id came from`() {
        assertThat(AddonReport("tt0111161", ImdbFrom.METADATA, emptyList()).imdbLine).isEqualTo("IMDb tt0111161 (from TMDB)")
        assertThat(AddonReport("tt0111161", ImdbFrom.SOURCE, emptyList()).imdbLine).isEqualTo("IMDb tt0111161 (from your source)")
        assertThat(AddonReport(null, null, emptyList()).imdbLine).isNull()
    }
}
