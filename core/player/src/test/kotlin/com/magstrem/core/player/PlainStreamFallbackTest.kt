package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.PlaybackRequest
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

/**
 * On the real ExoPlayer pipeline: a server that answers a ".m3u8" address with the raw MPEG-TS stream (common
 * with IPTV panels) must still play — the player notices the answer is not a playlist and reads it as a stream.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlainStreamFallbackTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private val paths = CopyOnWriteArrayList<String>()
    /** Path to content type and text; every other path is the raw stream. */
    private val answers = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val hls = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:10,\n/seg.ts\n#EXT-X-ENDLIST\n"

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                answers[request.url.encodedPath]?.let { (type, text) -> return MockResponse.Builder().addHeader("Content-Type", type).body(text).build() }
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() { scope.cancel(); server.close() }

    private fun until(c: LivePlayerController, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) {
                throw java.util.concurrent.TimeoutException("phase=${c.state.value.phase} error=${c.state.value.error} requests=$paths")
            }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    @Test fun `raw MPEG-TS at a m3u8 address plays as a stream`() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url("/live/user/pass/1.m3u8").toString(), emptyMap(), null))
            until(c) { c.player.bufferedPosition > 1_000 }
            assertThat(c.state.value.phase).isNoneOf(PlaybackPhase.ERROR, PlaybackPhase.IDLE)
            assertThat(c.player.videoFormat?.sampleMimeType ?: c.player.currentTracks.groups.firstOrNull()?.getTrackFormat(0)?.sampleMimeType).isNotNull()
            // One try as a playlist, then the stream (its reader may also probe the end for a duration): no retry loop.
            assertThat(paths.size).isAtMost(4)
        } finally {
            c.release()
        }
    }

    private fun controller() = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
    private fun request(id: Long, path: String, live: Boolean = true) = PlaybackRequest(id, server.url(path).toString(), emptyMap(), null, isLive = live)

    @Test fun `an HLS playlist at an address that does not end in m3u8 plays, whatever type the server gives it`() {
        val c = controller()
        try {
            listOf("/live/user/pass/71" to "application/vnd.apple.mpegurl", "/play" to "text/plain", "/live.php" to "application/octet-stream").forEachIndexed { i, (path, type) ->
                answers[path] = type to hls
                paths.clear()
                c.play(request(7100L + i, if (path == "/live.php") "$path?extension=m3u8" else path))
                until(c) { c.player.bufferedPosition > 1_000 }
                assertThat(c.state.value.phase).isNoneOf(PlaybackPhase.ERROR, PlaybackPhase.IDLE)
                assertThat(c.state.value.error).isNull()
                // Asked once as a stream and once as a playlist.
                assertThat(paths.count { it == path }).isEqualTo(2)
            }
        } finally {
            c.release()
        }
    }

    @Test fun `a channel known to answer with a playlist is opened as one the next time`() {
        answers["/live/user/pass/72"] = "application/vnd.apple.mpegurl" to hls
        val c = controller()
        try {
            c.play(request(7200, "/live/user/pass/72"))
            until(c) { c.player.bufferedPosition > 1_000 }
            paths.clear()
            c.play(request(7200, "/live/user/pass/72"))
            until(c) { c.player.bufferedPosition > 1_000 }
            assertThat(paths.count { it == "/live/user/pass/72" }).isEqualTo(1)

            // The provider went over to the raw stream since: it is read as that.
            answers.clear()
            paths.clear()
            c.play(request(7200, "/live/user/pass/72"))
            until(c) { c.player.bufferedPosition > 1_000 }
            assertThat(c.state.value.phase).isNoneOf(PlaybackPhase.ERROR, PlaybackPhase.IDLE)
        } finally {
            c.release()
        }
    }

    @Test fun `a film served as a playlist without the ending plays too`() {
        answers["/movie/73"] = "application/vnd.apple.mpegurl" to hls
        val c = controller()
        try {
            c.play(request(7300, "/movie/73", live = false))
            until(c) { c.player.bufferedPosition > 1_000 }
            assertThat(c.state.value.error).isNull()
        } finally {
            c.release()
        }
    }

    @Test fun `a web page instead of a stream still says so, without asking again`() {
        answers["/live/user/pass/74"] = "text/html" to "<!doctype html><html><body>${"Account expired. ".repeat(200)}</body></html>"
        val c = controller()
        try {
            c.play(request(7400, "/live/user/pass/74"))
            until(c) { c.state.value.phase == PlaybackPhase.ERROR }
            assertThat(c.state.value.error).isEqualTo("Unsupported stream container.")
            assertThat(paths.count { it == "/live/user/pass/74" }).isEqualTo(1)
        } finally {
            c.release()
        }
    }
}
