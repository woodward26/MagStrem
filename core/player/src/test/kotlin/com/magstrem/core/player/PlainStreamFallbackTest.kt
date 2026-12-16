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

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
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
}
