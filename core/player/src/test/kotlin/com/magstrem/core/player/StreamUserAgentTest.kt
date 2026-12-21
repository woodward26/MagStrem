package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.HttpIdentity
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.UserAgentChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Streams are opened with the user agent picked in Settings, unless the channel asks for its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StreamUserAgentTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    /** Path and user agent of every request; each opening asks for its own path, so a late retry from the
     *  player released before it (still in flight on the server thread) is never counted for the next one. */
    private val requests = CopyOnWriteArrayList<Pair<String, String?>>()
    private var openings = 0
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.url.encodedPath to request.headers["User-Agent"]
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() {
        HttpIdentity.chosen = null
        scope.cancel()
        server.close()
    }

    private fun agentsWhenOpening(own: String?): List<String?> {
        val path = "/live/${++openings}.ts"
        fun agents() = requests.filter { it.first == path }.map { it.second }
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url(path).toString(), emptyMap(), own))
            val end = System.currentTimeMillis() + 20_000
            while (agents().isEmpty() && System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
                Thread.sleep(10)
            }
        } finally { c.release() }
        return agents()
    }

    @Test fun `the stream is opened with the picked user agent, or the channel's own`() {
        assertThat(agentsWhenOpening(null).first()).isEqualTo(HttpIdentity.APP_DEFAULT)
        HttpIdentity.chosen = UserAgentChoice.VLC.value
        assertThat(agentsWhenOpening(null).first()).isEqualTo(UserAgentChoice.VLC.value)
        assertThat(agentsWhenOpening("Box/1.0").first()).isEqualTo("Box/1.0")
    }
}
