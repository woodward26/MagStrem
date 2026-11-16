package com.magstrem.tv.images

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.artwork.SpatialHealth
import com.magstrem.core.data.artwork.SpatialPosters
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.PosterRefKey
import com.magstrem.core.designsystem.isFromPosterServer
import com.magstrem.core.model.PosterRef
import com.magstrem.core.model.SpatialPostersPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The real Coil pipeline against two local servers: one plays the viewer's SpatialPosters server, the other the
 * ordinary artwork host (TMDB / the playlist's own images).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class SpatialPostersInterceptorTest {
    private class Secrets : SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()
    private lateinit var spatial: MockWebServer
    private lateinit var ordinary: MockWebServer
    private lateinit var posters: SpatialPosters
    private lateinit var loader: ImageLoader

    /** What the SpatialPosters server does with a poster request; swapped per test. */
    @Volatile private var spatialAnswer: (RecordedRequest) -> MockResponse = { png(SPATIAL_W) }
    private val spatialHits = AtomicInteger()
    private val ordinaryHits = AtomicInteger()

    private fun png(width: Int): MockResponse {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(width, 12, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return MockResponse.Builder().code(200).addHeader("Content-Type", "image/png").body(Buffer().write(out.toByteArray())).build()
    }

    @Before fun setUp() = runBlocking {
        spatial = MockWebServer().apply {
            dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { spatialHits.incrementAndGet(); return spatialAnswer(request) } }
            start()
        }
        ordinary = MockWebServer().apply {
            dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { ordinaryHits.incrementAndGet(); return png(ORDINARY_W) } }
            start()
        }
        val settings = SettingsRepository(context)
        val vault = ByokCredentialStore(Secrets(), scope, Dispatchers.IO)
        posters = SpatialPosters(settings, http, vault, scope)
        val prefs = SpatialPostersPrefs(enabled = true, baseUrl = spatial.url("/").toString())
        posters.save(prefs)
        posters.config.first { it.prefs == prefs }
        loader = ImageLoader.Builder(context).allowHardware(false).memoryCache(null).diskCache(null).components {
            add(SpatialPostersInterceptor(posters, timeoutMs = 600))
            add(coil3.decode.BitmapFactoryDecoder.Factory())
            add(OkHttpNetworkFetcherFactory(callFactory = { http }))
        }.build()
    }

    @After fun tearDown() { loader.shutdown(); spatial.close(); ordinary.close() }

    private fun poster(n: Int, ref: PosterRef? = PosterRef(tv = false, tmdbId = 550)) =
        ImageRequest.Builder(context).data(ordinary.url("/t/p/w342/poster-$n.jpg").toString()).apply { if (ref != null) extras[PosterRefKey] = ref }.build()

    private fun width(result: coil3.request.ImageResult) = (result as SuccessResult).image.width

    @Test fun `a title's poster comes from the server, and the ordinary artwork is not even downloaded`() = runBlocking {
        val result = loader.execute(poster(1))
        assertThat(width(result)).isEqualTo(SPATIAL_W)
        assertThat((result as SuccessResult).isFromPosterServer).isTrue()
        assertThat(spatial.takeRequest().url.encodedPath).isEqualTo("/api/poster/movie/550")
        assertThat(ordinaryHits.get()).isEqualTo(0)
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.REACHABLE)
    }

    @Test fun `images that are not a title's poster, and titles without an id, are left alone`() = runBlocking {
        val plain = loader.execute(poster(2, ref = null))
        assertThat(width(plain)).isEqualTo(ORDINARY_W)
        assertThat((plain as SuccessResult).isFromPosterServer).isFalse()
        assertThat(width(loader.execute(poster(3, PosterRef(tv = true, tmdbId = null, imdbId = "bogus"))))).isEqualTo(ORDINARY_W)
        assertThat(spatialHits.get()).isEqualTo(0)
    }

    @Test fun `a title the server has no poster for falls back, without giving up on the server`() = runBlocking {
        spatialAnswer = { r -> if (r.url.encodedPath.endsWith("/550")) MockResponse.Builder().code(404).body("Poster not found").build() else png(SPATIAL_W) }
        val missing = loader.execute(poster(4))
        assertThat(width(missing)).isEqualTo(ORDINARY_W)
        assertThat((missing as SuccessResult).isFromPosterServer).isFalse()
        assertThat(width(loader.execute(poster(5, PosterRef(tv = true, tmdbId = 1399))))).isEqualTo(SPATIAL_W)
    }

    @Test fun `a server that hangs costs one timeout, then posters go straight to the ordinary artwork`() = runBlocking {
        spatialAnswer = { MockResponse.Builder().code(200).addHeader("Content-Type", "image/png").body("late").headersDelay(5, TimeUnit.SECONDS).build() }
        val started = System.nanoTime()
        val first = loader.execute(poster(6))
        val firstMs = (System.nanoTime() - started) / 1_000_000
        assertThat(width(first)).isEqualTo(ORDINARY_W)
        assertThat(firstMs).isAtLeast(550)
        assertThat(firstMs).isLessThan(3_000) // the fallback did not wait for the server's 5 seconds
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.UNREACHABLE)

        val hitsAfterFirst = spatialHits.get()
        val again = System.nanoTime()
        repeat(8) { assertThat(width(loader.execute(poster(10 + it, PosterRef(tv = false, tmdbId = 600L + it))))).isEqualTo(ORDINARY_W) }
        assertThat((System.nanoTime() - again) / 1_000_000).isLessThan(550) // eight posters, no timeout between them
        assertThat(spatialHits.get()).isEqualTo(hitsAfterFirst)
    }

    @Test fun `server errors and a dead server fall back too, and switching the feature off stops all requests`() = runBlocking {
        spatialAnswer = { MockResponse.Builder().code(503).addHeader("Retry-After", "2").body("Poster temporarily unavailable").build() }
        assertThat(width(loader.execute(poster(20)))).isEqualTo(ORDINARY_W)
        assertThat(posters.status.value.health).isEqualTo(SpatialHealth.UNREACHABLE)

        // A passing connection test (or the pause running out) lets posters through again.
        spatialAnswer = { r -> if (r.url.encodedPath == "/api/health") MockResponse.Builder().code(200).body("""{"status":"healthy"}""").build() else png(SPATIAL_W) }
        assertThat(posters.test(posters.config.value.prefs).ok).isTrue()
        assertThat(width(loader.execute(poster(21)))).isEqualTo(SPATIAL_W)

        val off = posters.config.value.prefs.copy(enabled = false)
        posters.save(off); posters.config.first { it.prefs == off }
        val hits = spatialHits.get()
        assertThat(width(loader.execute(poster(22)))).isEqualTo(ORDINARY_W)
        assertThat(spatialHits.get()).isEqualTo(hits)

        val on = off.copy(enabled = true)
        posters.save(on); posters.config.first { it.prefs == on }
        spatial.close()
        val dead = loader.execute(poster(23))
        assertThat(dead).isNotInstanceOf(ErrorResult::class.java)
        assertThat(width(dead)).isEqualTo(ORDINARY_W)
    }

    private companion object {
        const val SPATIAL_W = 20
        const val ORDINARY_W = 8
    }
}
