package com.magstrem.core.data.artwork

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.PosterRef
import com.magstrem.core.model.SpatialBadgeStyle
import com.magstrem.core.model.SpatialPostersPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class SpatialPostersUrlBuilderTest {
    private fun base(raw: String) = SpatialPostersUrlBuilder.normalizeBase(raw)?.toString()

    @Test fun `addresses as typed are cleaned up`() {
        assertThat(base("posters.example.com")).isEqualTo("https://posters.example.com/")
        assertThat(base("  https://posters.example.com/  ")).isEqualTo("https://posters.example.com/")
        assertThat(base("http://192.168.1.20:3000")).isEqualTo("http://192.168.1.20:3000/")
        assertThat(base("https://example.com/posters/")).isEqualTo("https://example.com/posters")
        assertThat(base("https://user:pw@example.com/?x=1#frag")).isEqualTo("https://example.com/")
        // A pasted add-on or poster address is cut back to the server itself.
        assertThat(base("https://my.vercel.app/stremio/abc/manifest.json")).isEqualTo("https://my.vercel.app/")
        assertThat(base("https://my.vercel.app/api/poster/movie/550?bs=pill")).isEqualTo("https://my.vercel.app/")
    }

    @Test fun `things that are not web addresses are refused`() {
        assertThat(base("")).isNull()
        assertThat(base("   ")).isNull()
        assertThat(base("ftp://example.com")).isNull()
        assertThat(base("my server")).isNull()
        assertThat(base("https://")).isNull()
    }

    @Test fun `film and show posters use the documented paths and parameters`() {
        val b = SpatialPostersUrlBuilder.normalizeBase("https://p.example.com/sp")!!
        val prefs = SpatialPostersPrefs(enabled = true, badgeStyle = SpatialBadgeStyle.GLASS)
        assertThat(SpatialPostersUrlBuilder.poster(b, PosterRef(tv = false, tmdbId = 550), prefs, "en", "GB").toString())
            .isEqualTo("https://p.example.com/sp/api/poster/movie/550?bs=vetro&lang=en&region=GB&fmt=webp")
        assertThat(SpatialPostersUrlBuilder.poster(b, PosterRef(tv = true, tmdbId = 1399), prefs.copy(badges = false, rankings = false, badgeStyle = SpatialBadgeStyle.SHADOW), "DE", null).toString())
            .isEqualTo("https://p.example.com/sp/api/poster/tv/1399?bs=shadow&badges=0&ranking=0&lang=de&fmt=webp")
    }

    @Test fun `ids are checked before they go into an address`() {
        val b = SpatialPostersUrlBuilder.normalizeBase("https://p.example.com")!!
        val prefs = SpatialPostersPrefs()
        fun url(ref: PosterRef) = SpatialPostersUrlBuilder.poster(b, ref, prefs, "en", null)?.encodedPath
        assertThat(url(PosterRef(tv = false, tmdbId = null, imdbId = " TT0137523 "))).isEqualTo("/api/poster/movie/tt0137523")
        assertThat(url(PosterRef(tv = false, tmdbId = 7, imdbId = "tt0137523"))).isEqualTo("/api/poster/movie/7") // TMDB id wins
        assertThat(url(PosterRef(tv = false, tmdbId = 0))).isNull()
        assertThat(url(PosterRef(tv = false, tmdbId = -4))).isNull()
        assertThat(url(PosterRef(tv = true, imdbId = "../../admin"))).isNull()
        assertThat(url(PosterRef(tv = true, imdbId = "tt12?x=1"))).isNull()
        // Odd languages fall back to English rather than the server's Italian default.
        assertThat(SpatialPostersUrlBuilder.poster(b, PosterRef(false, 1), prefs, "zh-Hant", "419")!!.query).isEqualTo("bs=shadow&lang=en&fmt=webp")
    }

    @Test fun `home-network hosts are told apart from the internet`() {
        listOf("localhost", "nas", "nas.local", "tv.lan", "192.168.1.5", "10.0.0.9", "172.16.4.4", "172.31.255.1", "127.0.0.1", "169.254.3.3")
            .forEach { assertThat(SpatialKeyInterceptor.isPrivateHost(it)).isTrue() }
        listOf("example.com", "posters.vercel.app", "8.8.8.8", "172.32.0.1", "192.169.1.1", "11.0.0.1")
            .forEach { assertThat(SpatialKeyInterceptor.isPrivateHost(it)).isFalse() }
    }
}

class SpatialBreakerTest {
    @Test fun `a failing server is left alone, then probed by one request at a time, for longer each time`() {
        var now = 0L
        val b = SpatialBreaker { now }
        assertThat(b.tryAcquire()).isTrue()
        assertThat(b.tryAcquire()).isTrue() // healthy: everyone may ask
        b.failure()
        assertThat(b.isOpen).isTrue()
        assertThat(b.tryAcquire()).isFalse()
        now = 29_999; assertThat(b.tryAcquire()).isFalse()
        now = 30_000
        assertThat(b.tryAcquire()).isTrue()  // the probe
        assertThat(b.tryAcquire()).isFalse() // everyone else keeps their ordinary artwork meanwhile
        b.failure()                          // still down: 60 s now
        now = 30_000 + 59_999; assertThat(b.tryAcquire()).isFalse()
        now = 30_000 + 60_000; assertThat(b.tryAcquire()).isTrue()
        b.success()
        assertThat(b.isOpen).isFalse()
        assertThat(b.tryAcquire()).isTrue()
        assertThat(b.tryAcquire()).isTrue()
    }

    @Test fun `a probe that says nothing about the server lets the next one through, and pauses stop growing at ten minutes`() {
        var now = 0L
        val b = SpatialBreaker { now }
        b.failure(); now = 30_000
        assertThat(b.tryAcquire()).isTrue()
        b.release() // cancelled, or the server simply has no poster for that title
        assertThat(b.tryAcquire()).isTrue()
        repeat(20) { b.failure() }
        val start = now
        now = start + 599_999; assertThat(b.tryAcquire()).isFalse()
        now = start + 600_000; assertThat(b.tryAcquire()).isTrue()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpatialPostersServerTest {
    private class Secrets : SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private lateinit var server: MockWebServer
    private lateinit var other: MockWebServer
    private lateinit var settings: SettingsRepository
    private lateinit var vault: ByokCredentialStore
    private lateinit var posters: SpatialPosters
    private val http = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before fun setUp() = runBlocking {
        server = MockWebServer().apply { start() }
        other = MockWebServer().apply { start() }
        settings = SettingsRepository(ApplicationProvider.getApplicationContext<Context>())
        settings.setSpatialPosters(SpatialPostersPrefs())
        vault = ByokCredentialStore(Secrets(), scope, Dispatchers.IO)
        vault.awaitLoaded()
        vault.setTmdb("tmdbkey-v3-1234", null)
        posters = SpatialPosters(settings, http, vault, scope)
    }

    @After fun tearDown() { server.close(); other.close() }

    private fun address() = server.url("/").toString()
    private suspend fun save(prefs: SpatialPostersPrefs) { posters.save(prefs); posters.config.first { it.prefs == prefs.copy(baseUrl = prefs.baseUrl.trim()) } }
    private fun image() = MockResponse.Builder().code(200).addHeader("Content-Type", "image/webp").body("RIFF").build()
    private fun health() = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"status":"healthy","tmdb":{"apiKey":false}}""").build()

    @Test fun `off or without an address nothing is ever asked from a server`() = runBlocking {
        assertThat(posters.config.value.active).isFalse()
        assertThat(posters.posterUrl(PosterRef(false, 550))).isNull()
        save(SpatialPostersPrefs(enabled = true, baseUrl = "not an address"))
        assertThat(posters.config.value.active).isFalse()
        assertThat(posters.posterUrl(PosterRef(false, 550))).isNull()
        save(SpatialPostersPrefs(enabled = false, baseUrl = address()))
        assertThat(posters.posterUrl(PosterRef(false, 550))).isNull()
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test fun `the test asks the status page and one real poster, and reports each kind of trouble`() = runBlocking {
        val prefs = SpatialPostersPrefs(enabled = true, baseUrl = address())
        server.enqueue(health()); server.enqueue(image())
        val ok = posters.test(prefs)
        assertThat(ok.ok).isTrue()
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.REACHABLE)
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/api/health")
        val poster = server.takeRequest()
        assertThat(poster.url.encodedPath).isEqualTo("/api/poster/movie/550")
        assertThat(poster.headers["x-api-key"]).isNull() // not shared unless asked

        server.enqueue(health()); server.enqueue(MockResponse.Builder().code(404).body("Poster not found").build())
        val noKey = posters.test(prefs)
        assertThat(noKey.ok).isFalse()
        assertThat(noKey.message).contains("TMDB key")
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.UNREACHABLE)

        server.enqueue(MockResponse.Builder().code(200).body("<html>some other site</html>").build())
        assertThat(posters.test(prefs).message).contains("not like a SpatialPosters server")

        assertThat(posters.test(prefs.copy(baseUrl = "nonsense address")).ok).isFalse()
        server.close()
        val down = posters.test(prefs)
        assertThat(down.ok).isFalse()
        assertThat(down.message).contains("No answer")
    }

    @Test fun `the TMDB key goes only to the viewer's server, only when switched on, and never follows a redirect`() = runBlocking {
        val client = http.newBuilder().addNetworkInterceptor(SpatialKeyInterceptor(posters)).build()
        fun get(url: String) = client.newCall(Request.Builder().url(url).build()).execute().use { it.code }
        save(SpatialPostersPrefs(enabled = true, baseUrl = address(), shareTmdbKey = false))
        val url = posters.posterUrl(PosterRef(false, 550))!!
        server.enqueue(image()); get(url)
        assertThat(server.takeRequest().headers["x-api-key"]).isNull()

        save(SpatialPostersPrefs(enabled = true, baseUrl = address(), shareTmdbKey = true))
        // The server redirects a finished poster to an image host: the key must stay behind.
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", other.url("/i/abc.webp").toString()).build())
        other.enqueue(image())
        assertThat(get(url)).isEqualTo(200)
        assertThat(server.takeRequest().headers["x-api-key"]).isEqualTo("tmdbkey-v3-1234")
        assertThat(other.takeRequest().headers["x-api-key"]).isNull()
        // Other paths on the same server, and other hosts, never get it.
        server.enqueue(health()); get(server.url("/api/health").toString())
        assertThat(server.takeRequest().headers["x-api-key"]).isNull()
        other.enqueue(image()); get(other.url("/api/poster/movie/550").toString())
        assertThat(other.takeRequest().headers["x-api-key"]).isNull()

        // A different server address withdraws the consent.
        posters.save(SpatialPostersPrefs(enabled = true, baseUrl = other.url("/").toString(), shareTmdbKey = true))
        assertThat(posters.config.first { it.prefs.baseUrl == other.url("/").toString() }.prefs.shareTmdbKey).isFalse()
    }

    @Test fun `after a server failure posters stop being asked from it, until it works again`() = runBlocking {
        save(SpatialPostersPrefs(enabled = true, baseUrl = address()))
        val ref = PosterRef(true, 1399)
        assertThat(posters.posterUrl(ref)).contains("/api/poster/tv/1399")
        posters.failed(SpatialFailure.TITLE)
        assertThat(posters.posterUrl(ref)).isNotNull() // one missing title does not condemn the server
        posters.failed(SpatialFailure.SERVER)
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.UNREACHABLE)
        assertThat(posters.posterUrl(ref)).isNull()
        server.enqueue(health()); server.enqueue(image())
        assertThat(posters.test(posters.config.value.prefs).ok).isTrue() // a passing test reopens it at once
        assertThat(posters.posterUrl(ref)).isNotNull()
        posters.loaded()
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.REACHABLE)
    }
}
