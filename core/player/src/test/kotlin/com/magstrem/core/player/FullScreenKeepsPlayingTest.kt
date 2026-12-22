package com.magstrem.core.player

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.PlaybackRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import org.robolectric.shadows.AudioDeviceInfoBuilder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A channel playing in a small window goes full screen and must simply keep playing: no pause, no second request.
 * The clip is sent the way a provider sends a live channel (no length, a little faster than it plays); it has two
 * sound tracks, Spanish first and then English, and an English subtitle track with nothing to show most of the time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FullScreenKeepsPlayingTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/live_tracks.ts")!!.readBytes()
    private val requests = AtomicInteger()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: MockWebServer
    private lateinit var player: LivePlayerController

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t")
                    .chunkedBody(Buffer().write(clip), 4_096).throttleBody(6_144, 100, TimeUnit.MILLISECONDS).build()
            }
        }
        server.start()
    }

    @After fun tearDown() { player.release(); server.close() }

    private fun until(what: String, timeoutMs: Long = 15_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) error("$what: not within $timeoutMs ms (${player.state.value.phase}, position ${player.player.currentPosition}, requests $requests)")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    /** The guide's window, playing. */
    private fun window() {
        player = LivePlayerController(
            context, OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.Main), BufferProfile.BALANCED,
            options = PlayerOptions(FrameRateMode.OFF, vodDiskCache = false, audioFocus = true, memoryShare = 2), ownsScope = true,
        )
        player.play(PlaybackRequest(1, server.url("/ch1").toString(), emptyMap(), null))
        until("the window plays") { player.state.value.phase == PlaybackPhase.PLAYING && player.player.currentPosition > 3_000 }
        assertThat(requests.get()).isEqualTo(1)
    }

    private fun stillGoing(what: String) {
        val from = player.player.currentPosition
        until("$what: it goes on") { player.state.value.phase == PlaybackPhase.PLAYING && player.player.currentPosition > from + 1_000 }
        assertWithMessage("$what: requests to the provider").that(requests.get()).isEqualTo(1)
    }

    @Test fun `with preferred languages it switches tracks on the provider's same connection`() {
        window()
        player.useFullScreen(FrameRateMode.OFF, newSurface = false)
        player.setLanguagePreferences("en", "en")
        stillGoing("English sound and subtitles chosen by themselves")
        fun chosen(type: Int) = player.player.currentTracks.groups.filter { it.type == type && it.isSelected }.map { it.getTrackFormat(0).language }
        assertThat(chosen(C.TRACK_TYPE_AUDIO)).containsExactly("en")
        assertThat(chosen(C.TRACK_TYPE_TEXT)).containsExactly("en")
    }

    @Test fun `the TV's HDMI sound dropping out while it changes its picture mode does not pause the channel`() {
        window()
        player.useFullScreen(FrameRateMode.OFF, newSurface = false)
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        stillGoing("after the HDMI sound dropped out")
    }

    @Test fun `headphones that disconnect still pause it`() {
        val phones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        shadowOf(context.getSystemService(AudioManager::class.java)).setOutputDevices(listOf(phones))
        window()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        until("paused when the headphones go") { player.state.value.phase == PlaybackPhase.PAUSED }
    }

    private val audio get() = shadowOf(context.getSystemService(AudioManager::class.java))

    /** Another player (an app, or one of our own started by mistake) takes the sound for good. */
    private fun soundTaken() = audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)

    @Test fun `sound taken just as it goes full screen is taken back, the viewer asked to watch this`() {
        window()
        player.useFullScreen(FrameRateMode.OFF, newSurface = false)
        soundTaken()
        until("paused by it") { player.state.value.phase == PlaybackPhase.PAUSED }
        stillGoing("after the sound was taken")
    }

    @Test fun `a player stopped just as it goes full screen is opened again`() {
        window()
        player.useFullScreen(FrameRateMode.OFF, newSurface = false)
        player.player.stop()
        until("it plays again") { player.state.value.phase == PlaybackPhase.PLAYING && requests.get() == 2 }
    }

    @Test fun `the viewer's own pause right after going full screen is left alone`() {
        window()
        player.useFullScreen(FrameRateMode.OFF, newSurface = false)
        player.togglePause()
        val end = System.currentTimeMillis() + 2 * LivePlayerController.FULL_SCREEN_CHECK_MS
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(10) }
        assertThat(player.state.value.phase).isEqualTo(PlaybackPhase.PAUSED)
        assertThat(player.state.value.pausedBy).isEqualTo(PauseCause.VIEWER)
    }

    @Test fun `later on a pause says why, so a still picture is never unexplained`() {
        window()
        soundTaken()
        until("paused") { player.state.value.phase == PlaybackPhase.PAUSED }
        assertThat(player.state.value.pausedBy).isEqualTo(PauseCause.SOUND_TAKEN)
        player.togglePause()
        until("resumed") { player.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(player.state.value.pausedBy).isNull()
    }

    @Test fun `a sound output that failed because the TV was switching is tried again at once`() {
        window()
        val write = PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        val init = PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
        assertThat(LivePlayerController.soundOutputLost(write, outputChanged = false)).isTrue()
        assertThat(LivePlayerController.soundOutputLost(init, outputChanged = true)).isTrue()
        // Nothing changed on the TV: a format its output does not take, which the software decoder answers.
        assertThat(LivePlayerController.soundOutputLost(init, outputChanged = false)).isFalse()
        assertThat(LivePlayerController.soundOutputLost(PlaybackException.ERROR_CODE_DECODING_FAILED, outputChanged = true)).isFalse()
    }
}
