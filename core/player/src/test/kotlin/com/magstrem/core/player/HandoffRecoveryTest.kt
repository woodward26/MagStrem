package com.magstrem.core.player

import android.content.Context
import android.os.Looper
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Going full screen from a preview (guide, Live TV, Home) must never leave a dead screen: a preview that has stopped
 * is not taken over, a live stream the provider closes is opened again, and a picture that does not reach the
 * full-screen surface after the move is re-opened.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HandoffRecoveryTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private val requests = CopyOnWriteArrayList<String>()
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.url.encodedPath
                // A finite answer: the provider closes the connection after about 12 seconds of picture.
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(clip)).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    /** Robolectric's clock in step with wall time while the real network and ExoPlayer threads work (see PlaybackStressTest). */
    private fun step() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(10) }

    @Test fun `a preview is taken over only while it plays or is on its way to playing`() {
        for (p in listOf(PlaybackPhase.PLAYING, PlaybackPhase.LOADING, PlaybackPhase.BUFFERING, PlaybackPhase.RECOVERING)) {
            assertWithMessage("$p").that(PlayerHandoff.adoptable(p)).isTrue()
        }
        // Ended (the provider closed it), paused (audio focus lost), stopped or failed: full screen opens the channel afresh.
        for (p in listOf(PlaybackPhase.ENDED, PlaybackPhase.PAUSED, PlaybackPhase.IDLE, PlaybackPhase.ERROR)) {
            assertWithMessage("$p").that(PlayerHandoff.adoptable(p)).isFalse()
        }
    }

    @Test fun `no picture on the new surface a few seconds after the move reopens the channel`() {
        val wait = HandoverCheck.FRAME_WAIT_MS
        fun reopen(armed: Boolean = true, framed: Boolean = false, surfaceForMs: Long = wait, video: Boolean = true, wanted: Boolean = true, failed: Boolean = false) =
            HandoverCheck.shouldReopen(armed, framed, surfaceForMs, video, wanted, failed)
        assertThat(reopen()).isTrue()
        assertThat(reopen(surfaceForMs = wait - 1)).isFalse() // still within the wait
        assertThat(reopen(framed = true)).isFalse() // the first frame reached the full-screen surface
        assertThat(reopen(armed = false)).isFalse() // no move happened
        assertThat(reopen(surfaceForMs = 0)).isFalse() // the full-screen surface is not there yet: nothing to draw into
        assertThat(reopen(video = false)).isFalse() // radio: no picture to wait for
        assertThat(reopen(wanted = false)).isFalse() // paused by the viewer
        assertThat(reopen(failed = true)).isFalse() // an error has its own reconnect
    }

    @Test fun `a live stream that played and then ended is opened again`() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            // Sound only: the host has no surface to draw on, so the picture is left out (the "sound but no picture"
            // check would re-open the stream for its own reason otherwise).
            c.player.trackSelectionParameters = c.player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, true).build()
            c.play(PlaybackRequest(1, server.url("/ch1.ts").toString(), emptyMap(), null))
            var end = System.currentTimeMillis() + 20_000
            while (c.state.value.phase != PlaybackPhase.PLAYING && System.currentTimeMillis() < end) step()
            assertWithMessage("the clip should play first").that(c.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
            val whilePlaying = requests.size
            val phases = mutableListOf<PlaybackPhase>()
            // The clip has about 12 seconds of picture; after that the channel should be asked for again.
            end = System.currentTimeMillis() + 40_000
            while (requests.size == whilePlaying && System.currentTimeMillis() < end) { step(); phases += c.state.value.phase }
            assertWithMessage("requests after the stream ended (phases ${phases.distinct()})").that(requests.size).isGreaterThan(whilePlaying)
        } finally { c.release() }
    }

    @Test fun `a film that ends is left at its end`() {
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url("/film.ts").toString(), emptyMap(), null, isLive = false))
            val end = System.currentTimeMillis() + 40_000
            while (c.state.value.phase != PlaybackPhase.ENDED && System.currentTimeMillis() < end) step()
            assertThat(c.state.value.phase).isEqualTo(PlaybackPhase.ENDED)
            val atEnd = requests.size
            repeat(300) { step() }
            assertThat(c.state.value.phase).isEqualTo(PlaybackPhase.ENDED)
            assertThat(requests.size).isEqualTo(atEnd)
        } finally { c.release() }
    }

    @Test fun `with one shared surface a hand-over does not wait for a new first picture`() {
        val handoff = PlayerHandoff()
        val c = LivePlayerController(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), scope, BufferProfile.BALANCED)
        try {
            c.play(PlaybackRequest(1, server.url("/ch1.ts").toString(), emptyMap(), null))
            step()
            // The player goes to the shared picture's next place: the same surface, so no first frame comes again.
            handoff.sharedSurface = true
            handoff.park(c)
            assertThat(handoff.takeAny()).isSameInstanceAs(c)
            assertWithMessage("back into the window on the shared surface").that(c.pictureCheckArmed).isFalse()
            c.useFullScreen(com.magstrem.core.model.FrameRateMode.OFF, newSurface = false)
            assertWithMessage("full screen on the shared surface").that(c.pictureCheckArmed).isFalse()
            // Separate views (no stage): the move is a new surface, and the check waits for its first picture.
            handoff.sharedSurface = false
            handoff.park(c)
            assertThat(handoff.takeAny()).isSameInstanceAs(c)
            assertWithMessage("back into the window on a new surface").that(c.pictureCheckArmed).isTrue()
        } finally { c.release() }
    }
}
