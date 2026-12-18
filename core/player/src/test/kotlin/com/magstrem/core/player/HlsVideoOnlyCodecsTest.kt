package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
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

/**
 * Some providers' HLS playlists declare only the video codec (`CODECS="avc1…"`) for a stream whose segments also
 * carry the sound. Trusting that declaration would leave the channel silent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HlsVideoOnlyCodecsTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    @Volatile private var declared = "avc1.42c01e"
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.endsWith("master.m3u8") -> MockResponse.Builder().addHeader("Content-Type", "application/vnd.apple.mpegurl").body(
                        "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=640x360,CODECS=\"$declared\"\nvideo.m3u8\n",
                    ).build()
                    path.endsWith("video.m3u8") -> MockResponse.Builder().addHeader("Content-Type", "application/vnd.apple.mpegurl").body(
                        "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:12\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:12.0,\nseg0.ts\n#EXT-X-ENDLIST\n",
                    ).build()
                    else -> MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
                }
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test fun `a playlist that names only the video codec still plays the sound in the segments`() = assertSound()

    @Test fun `a playlist that names both codecs plays both, as before`() {
        declared = "avc1.42c01e,mp4a.40.2"
        assertSound()
    }

    @Test fun `video-only codec lists are dropped, wherever they sit on the line`() {
        val master = "#EXTM3U\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.4d401f\",RESOLUTION=640x360\nlow.m3u8\n" +
            "#EXT-X-STREAM-INF:CODECS=\"avc1.64001f\",BANDWIDTH=2000000\nmid.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=4000000,CODECS=\"hvc1.1.6.L120.90\"\nhigh.m3u8\n"
        assertThat(HlsCodecsRepair.withoutVideoOnlyCodecs(master)).isEqualTo(
            "#EXTM3U\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\nlow.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=2000000\nmid.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=4000000\nhigh.m3u8\n",
        )
    }

    @Test fun `playlists that name the sound, have separate audio, or no codec lists are left alone`() {
        val withAudio = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.64001f,mp4a.40.2\"\na.m3u8\n"
        val ac3 = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.64001f,ac-3\"\na.m3u8\n"
        val audioOnlyVariant = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.64001f\"\na.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2,CODECS=\"mp4a.40.5\"\nb.m3u8\n"
        val rendition = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"English\",URI=\"en.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.64001f\",AUDIO=\"aud\"\nv.m3u8\n"
        val noCodecs = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\na.m3u8\n"
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg.ts\n"
        for (p in listOf(withAudio, ac3, audioOnlyVariant, rendition, noCodecs, media)) {
            assertThat(HlsCodecsRepair.withoutVideoOnlyCodecs(p)).isSameInstanceAs(p)
        }
    }

    private fun assertSound() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url("/live/master.m3u8").toString(), emptyMap(), null))
            fun hasVideo() = c.player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
            fun hasAudio() = c.player.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
            val end = System.currentTimeMillis() + 20_000
            while (!(hasVideo() && hasAudio()) && System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
                Thread.sleep(10)
            }
            val types = c.player.currentTracks.groups.map { it.type }
            assertWithMessage("track types: $types").that(hasVideo()).isTrue()
            assertWithMessage("track types: $types (no audio: the channel would be silent)").that(hasAudio()).isTrue()
        } finally { c.release() }
    }
}
