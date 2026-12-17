package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.ExternalSubtitle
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
import java.util.concurrent.TimeUnit

/**
 * Subtitle files that come with a film (from an add-on, a server) must not decide whether or when the picture
 * starts: a missing file or a slow subtitle server leaves the film playing at once, without that subtitle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SideloadedSubtitleTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private val srt = "1\n00:00:01,000 --> 00:00:04,500\nHello there\n"
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/subs/missing.srt" -> MockResponse.Builder().code(404).build()
                "/subs/slow.srt" -> MockResponse.Builder().headersDelay(8, TimeUnit.SECONDS).addHeader("Content-Type", "application/x-subrip").body(srt).build()
                "/subs/en.srt" -> MockResponse.Builder().addHeader("Content-Type", "application/x-subrip").body(srt).build()
                else -> MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() { scope.cancel(); server.close() }

    private fun until(timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw java.util.concurrent.TimeoutException("condition not met in $timeoutMs ms")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    private fun sub(path: String, lang: String) = ExternalSubtitle(server.url(path).toString(), ExternalSubtitle.MIME_SRT, lang, lang)

    /** Wall-clock ms from play() until the film is playing past half a second; fails if the player errors. */
    private fun startMs(subs: List<ExternalSubtitle>): Long {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            val t0 = System.currentTimeMillis()
            c.play(PlaybackRequest(1, server.url("/vod/film.ts").toString(), emptyMap(), null, isLive = false, subtitles = subs))
            until(30_000) {
                check(c.state.value.phase != PlaybackPhase.ERROR) { "playback failed: ${c.state.value.error}" }
                c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 500
            }
            return System.currentTimeMillis() - t0
        } finally { c.release() }
    }

    @Test fun `a subtitle file that is missing does not stop the film`() {
        startMs(listOf(sub("/subs/missing.srt", "fr"), sub("/subs/en.srt", "en")))
    }

    @Test fun `a slow subtitle server does not hold the picture`() {
        val plain = startMs(emptyList())
        val withSlow = startMs(listOf(sub("/subs/slow.srt", "fr")))
        assertThat(withSlow).isLessThan(plain + 4_000)
    }
}
