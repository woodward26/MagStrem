package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.Chapter
import com.magstrem.core.model.PlaybackRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * On the real ExoPlayer pipeline, with a real file (made with ffmpeg: 10-bit HEVC, Dolby Digital+ 5.1, three chapters,
 * the last one without a name): what the film player shows about a film comes from the file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FilmFactsFromFileTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()
    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @After fun tearDown() = scope.cancel()

    @Test fun `chapters, bit depth, range and sound are read from the file, and forgotten with it`() {
        val file = folder.newFile("film.mkv").apply { writeBytes(this@FilmFactsFromFileTest.javaClass.getResource("/film/film-chapters.mkv")!!.readBytes()) }
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        // The picture's facts come from its decoder, which waits for somewhere to draw.
        c.player.setVideoSurface(android.view.Surface(android.graphics.SurfaceTexture(0)))
        try {
            c.play(PlaybackRequest(channelId = -1, url = file.toURI().toString(), headers = emptyMap(), userAgent = null, isLive = false))
            until(c) { c.state.value.chapters.isNotEmpty() && c.state.value.video?.bitDepth != null && c.state.value.sound != null }
            val s = c.state.value
            assertThat(s.chapters).containsExactly(Chapter(0, "Scene 1"), Chapter(700, "The door"), Chapter(1_400, null)).inOrder()
            assertThat(s.video!!.sdr).isTrue()
            assertThat(s.audioSummary).isEqualTo("Dolby Digital+ 5.1")
            assertThat(s.filmFacts().badges("WEB-DL").map { it.words }).containsExactly("SD", "WEB-DL", "SDR", "10bit", "HEVC", "Dolby Digital+", "5.1").inOrder()

            c.play(PlaybackRequest(channelId = -1, url = "file:///nothing-here.mkv", headers = emptyMap(), userAgent = null, isLive = false))
            until(c) { c.state.value.chapters.isEmpty() && c.state.value.sound == null }
        } finally {
            c.release()
        }
    }

    @Test fun `the picture's facts are known from the file's header, before its decoder has started`() {
        val file = folder.newFile("film.mkv").apply { writeBytes(this@FilmFactsFromFileTest.javaClass.getResource("/film/film-chapters.mkv")!!.readBytes()) }
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            // Nowhere to draw: the picture's decoder never starts.
            c.play(PlaybackRequest(channelId = -1, url = file.toURI().toString(), headers = emptyMap(), userAgent = null, isLive = false))
            until(c) { c.state.value.chapters.isNotEmpty() && c.state.value.video != null }
            assertThat(c.player.videoFormat).isNull()
            assertThat(c.state.value.filmFacts().badges(null).map { it.words }).containsAtLeast("SD", "SDR", "10bit", "HEVC").inOrder()
        } finally {
            c.release()
        }
    }

    @Test fun `bit depth from the colour description, else from the codec string, else unknown`() {
        fun depth(codecs: String?, luma: Int = Format.NO_VALUE) = LivePlayerController.bitDepth(
            Format.Builder().setCodecs(codecs).setColorInfo(ColorInfo.Builder().setLumaBitdepth(luma).setChromaBitdepth(luma).build()).build(),
        )
        assertThat(depth(null, luma = 10)).isEqualTo(10)
        assertThat(depth("hvc1.2.4.L153.B0")).isEqualTo(10)
        assertThat(depth("hev1.1.6.L120.90")).isEqualTo(8)
        assertThat(depth("avc1.6E0028")).isEqualTo(10)
        assertThat(depth("avc1.640028")).isEqualTo(8)
        assertThat(depth("av01.0.13M.10.0.110")).isEqualTo(10)
        assertThat(depth("vp09.02.51.12")).isEqualTo(12)
        assertThat(depth("vp09.00.51")).isNull()
        assertThat(depth("something")).isNull()
        assertThat(depth(null)).isNull()
    }

    private fun until(c: LivePlayerController, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw java.util.concurrent.TimeoutException("state=${c.state.value}")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }
}
