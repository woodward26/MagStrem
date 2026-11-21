package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Subtitle timing moved in the text renderer, on the real ExoPlayer pipeline: a sideloaded line due at 3 s shows
 * later or earlier by the offset, and changing the offset mid-play opens nothing new and keeps the player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SubtitleShiftTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private val srt = "1\n00:00:03,000 --> 00:00:04,500\nHello there\n\n2\n00:00:08,000 --> 00:00:09,000\nSecond line\n"
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private val paths = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return if (request.url.encodedPath.endsWith(".srt")) MockResponse.Builder().addHeader("Content-Type", "application/x-subrip").body(srt).build()
                else MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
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

    /** Media position (ms) at which "Hello there" first shows, with the subtitles moved by [offsetMs]. */
    private fun firstShownAt(offsetMs: Long): Long {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        var shownAt = -1L
        c.player.addListener(object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                if (shownAt < 0 && cueGroup.cues.any { it.text?.toString()?.contains("Hello") == true }) shownAt = c.player.currentPosition
            }
        })
        c.setSubtitleOffset(offsetMs)
        val sub = ExternalSubtitle(server.url("/subs/en.srt").toString(), ExternalSubtitle.MIME_SRT, "en", "English")
        c.play(PlaybackRequest(1, server.url("/vod/film.ts").toString(), emptyMap(), null, isLive = false, subtitles = listOf(sub)))
        until { c.player.currentTracks.groups.any { it.type == androidx.media3.common.C.TRACK_TYPE_TEXT } }
        c.player.trackSelectionParameters = c.player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage("en").build()
        until(30_000) { shownAt >= 0 }
        c.release()
        return shownAt
    }

    @Test fun `no offset shows the line on time`() {
        assertThat(firstShownAt(0)).isIn(com.google.common.collect.Range.closed(2_700L, 3_600L))
    }

    @Test fun `a positive offset shows it later`() {
        assertThat(firstShownAt(2_000)).isIn(com.google.common.collect.Range.closed(4_700L, 5_600L))
    }

    @Test fun `a negative offset shows it earlier`() {
        assertThat(firstShownAt(-2_000)).isIn(com.google.common.collect.Range.closed(700L, 1_600L))
    }

    @Test fun `changing the offset while playing opens nothing and keeps the player`() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        val sub = ExternalSubtitle(server.url("/subs/en.srt").toString(), ExternalSubtitle.MIME_SRT, "en", "English")
        c.play(PlaybackRequest(1, server.url("/vod/film.ts").toString(), emptyMap(), null, isLive = false, subtitles = listOf(sub)))
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 500 }
        val requests = paths.size
        val player = c.player
        val position = c.player.currentPosition
        c.setSubtitleOffset(1_500)
        c.setSubtitleOffset(-700)
        until { c.player.currentPosition > position + 300 }
        assertThat(paths.size).isEqualTo(requests)
        assertThat(c.player).isSameInstanceAs(player)
        assertThat(c.state.value.subtitleOffsetMs).isEqualTo(-700)
        assertThat(c.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        c.setSubtitleOffset(10 * 60_000) // clamped
        assertThat(c.state.value.subtitleOffsetMs).isEqualTo(LivePlayerController.MAX_SUBTITLE_OFFSET_MS)
        c.release()
    }

    @Test fun `the shifted position never goes below zero`() {
        assertThat(ShiftedTextRenderer.shiftedPositionUs(1_000_000, 3_000)).isEqualTo(0)
        assertThat(ShiftedTextRenderer.shiftedPositionUs(5_000_000, -2_000)).isEqualTo(7_000_000)
    }

    @Test fun `the live player count goes up on create and down once on release`() {
        val before = LivePlayerController.liveCount.get()
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        assertThat(LivePlayerController.liveCount.get()).isEqualTo(before + 1)
        c.release()
        c.release() // twice: counted once
        assertThat(LivePlayerController.liveCount.get()).isEqualTo(before)
    }
}
