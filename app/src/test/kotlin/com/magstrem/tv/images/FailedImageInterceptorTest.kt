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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The real Coil pipeline against a local server that plays a playlist's logo host. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class FailedImageInterceptorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var loader: ImageLoader
    private lateinit var memory: FailedImageInterceptor
    private var nowMs = 1_000_000L
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    @Volatile private var answer: (String) -> MockResponse = { png() }

    private fun png(): MockResponse {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return MockResponse.Builder().code(200).addHeader("Content-Type", "image/png").body(Buffer().write(out.toByteArray())).build()
    }
    private fun status(code: Int) = MockResponse.Builder().code(code).body("no").build()

    @Before fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
                    return answer(path)
                }
            }
            start()
        }
        memory = FailedImageInterceptor(now = { nowMs })
        loader = ImageLoader.Builder(context).allowHardware(false).memoryCache(null).diskCache(null).components {
            add(memory)
            add(coil3.decode.BitmapFactoryDecoder.Factory())
            add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient() }))
        }.build()
    }

    @After fun tearDown() { loader.shutdown(); runCatching { server.close() } }

    private fun load(path: String) = runBlocking { loader.execute(ImageRequest.Builder(context).data(server.url(path).toString()).build()) }
    private fun hits(path: String) = hits[path]?.get() ?: 0

    @Test fun `a logo the server says is gone is asked for once, then again only after six hours`() {
        answer = { if (it == "/logos/dead.png") status(404) else png() }
        assertThat(load("/logos/dead.png")).isInstanceOf(ErrorResult::class.java)
        repeat(20) {
            val again = load("/logos/dead.png") as ErrorResult
            assertThat((again.throwable as RememberedImageFailure).code).isEqualTo(404)
        }
        assertThat(hits("/logos/dead.png")).isEqualTo(1) // scrolling past it twenty more times sent nothing
        assertThat(load("/logos/fine.png")).isInstanceOf(SuccessResult::class.java) // other addresses on the same host are untouched
        assertThat(memory.remembered).isEqualTo(1)

        nowMs += 6 * 60 * 60_000L - 1
        load("/logos/dead.png")
        assertThat(hits("/logos/dead.png")).isEqualTo(1)
        nowMs += 1
        answer = { png() } // the provider fixed the link meanwhile
        assertThat(load("/logos/dead.png")).isInstanceOf(SuccessResult::class.java)
        assertThat(hits("/logos/dead.png")).isEqualTo(2)
        assertThat(memory.remembered).isEqualTo(0)
    }

    @Test fun `a server error is retried after five minutes, and refusals of other kinds are remembered like not-found`() {
        answer = { p -> if (p == "/a.png") status(503) else if (p == "/b.png") status(403) else png() }
        load("/a.png"); load("/a.png"); load("/b.png"); load("/b.png")
        assertThat(hits("/a.png")).isEqualTo(1)
        assertThat(hits("/b.png")).isEqualTo(1)
        nowMs += 5 * 60_000L
        load("/a.png"); load("/b.png")
        assertThat(hits("/a.png")).isEqualTo(2) // the short pause is over
        assertThat(hits("/b.png")).isEqualTo(1) // "not allowed" waits the long one
    }

    @Test fun `trouble on the TV's side is never remembered, and neither are answers that say try again`() {
        answer = { status(429) }
        load("/busy.png"); load("/busy.png")
        assertThat(hits("/busy.png")).isEqualTo(2)
        assertThat(memory.remembered).isEqualTo(0)

        val url = server.url("/logos/x.png").toString()
        server.close() // nothing listening: the same error a TV without network sees
        runBlocking {
            assertThat(loader.execute(ImageRequest.Builder(context).data(url).build())).isInstanceOf(ErrorResult::class.java)
            val second = loader.execute(ImageRequest.Builder(context).data(url).build()) as ErrorResult
            assertThat(second.throwable).isNotInstanceOf(RememberedImageFailure::class.java) // it really tried again
        }
        assertThat(memory.remembered).isEqualTo(0)
        // Things that are not web addresses pass straight through.
        runBlocking { loader.execute(ImageRequest.Builder(context).data("file:///nowhere.png").build()) }
        assertThat(memory.remembered).isEqualTo(0)
    }
}
