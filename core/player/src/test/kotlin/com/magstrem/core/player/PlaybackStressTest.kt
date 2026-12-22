package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Playback stress on the host: the real [LivePlayerController] and ExoPlayer pipeline (extractors, buffering,
 * renderers over Robolectric's emulated MediaCodec) play a real H.264/AAC MPEG-TS clip from a local server.
 * Decoding speed and display are not represented; the control logic (tuning, zapping, retries, lifecycle,
 * release) is exercised for real.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackStressTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val ts = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    private val sound = javaClass.getResource("/ts/sound_only.ts")!!.readBytes()
    /** The picture ends after four seconds, the sound goes on to sixteen. */
    private val freeze = javaClass.getResource("/ts/picture_stops.ts")!!.readBytes()
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val requests = AtomicInteger()
    private val paths = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile private var failuresLeft = 0

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                paths.add(request.url.encodedPath)
                // An archive the server no longer has.
                if (request.url.encodedPath.startsWith("/gone")) return MockResponse.Builder().code(if (request.url.encodedPath.contains("410")) 410 else 404).build()
                if (request.url.encodedPath.startsWith("/sound")) return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(sound)).build()
                if (request.url.encodedPath.startsWith("/freeze")) return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").chunkedBody(Buffer().write(freeze), 16_384).build() // no length, as live streams come
                if (failuresLeft > 0) { failuresLeft--; return MockResponse.Builder().code(503).build() }
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(ts)).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() { scope.cancel(); server.close() }

    private val http = OkHttpClient() // the app shares one client; so does this test
    private fun controller() = LivePlayerController(context, http, scope, BufferProfile.BALANCED).also { lastController = it }
    private fun request(ch: Long) = PlaybackRequest(ch, server.url("/ch$ch.ts").toString(), emptyMap(), null)
    /**
     * Advances Robolectric's clock in step with wall time while the real network and ExoPlayer threads work.
     * (Media3's runMainLooperUntil fast-forwards time, which trips ExoPlayer's stuck-buffering detector before
     * real network data can arrive.)
     */
    private fun until(timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw java.util.concurrent.TimeoutException("condition not met in $timeoutMs ms; phase=" + lastPhase())
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }
    private var lastController: LivePlayerController? = null
    private fun lastPhase() = lastController?.state?.value?.let { "${it.phase} ${it.error}" }

    @Test fun `tunes, renders a first frame and reports the stream`() {
        val c = controller()
        c.play(request(1))
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 1_000 } // media time advancing
        assertThat(c.player.videoFormat?.sampleMimeType).isEqualTo("video/avc")
        assertThat(c.player.audioFormat?.sampleMimeType).isEqualTo("audio/mp4a-latm")
        assertThat(c.state.value.audioTracks).isNotEmpty()
        c.release()
    }

    /** A preview as the guide makes it: its own scope, capped size, no frame-rate switching. */
    private fun preview() = LivePlayerController(
        context, http, CoroutineScope(SupervisorJob() + Dispatchers.Main), BufferProfile.BALANCED,
        options = PlayerOptions(com.magstrem.core.model.FrameRateMode.OFF, vodDiskCache = false), ownsScope = true,
    ).also { it.setMaxVideoHeight(540); lastController = it }

    @Test fun `a preview handed to the full-screen player keeps its stream, without a new request`() {
        val p = preview()
        p.play(request(5))
        until { p.state.value.phase == PlaybackPhase.PLAYING && p.player.currentPosition > 500 }
        val requestsBefore = requests.get()
        val positionBefore = p.player.currentPosition

        val handoff = PlayerHandoff()
        handoff.park(p)
        val taken = handoff.take(5)
        assertThat(taken).isSameInstanceAs(p)
        taken!!.useFullScreen(com.magstrem.core.model.FrameRateMode.OFF)
        assertThat(taken.player.trackSelectionParameters.maxVideoHeight).isEqualTo(Int.MAX_VALUE)
        until { taken.player.currentPosition > positionBefore + 300 }
        assertThat(taken.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        assertThat(taken.state.value.channelId).isEqualTo(5L)
        assertThat(requests.get()).isEqualTo(requestsBefore) // no re-tune: same connection, still playing
        taken.release()
    }

    @Test fun `a parked preview for another channel, or one nobody takes, is released`() {
        val handoff = PlayerHandoff()
        val a = preview()
        a.play(request(1))
        handoff.park(a)
        assertThat(handoff.take(2)).isNull() // the player opens channel 2 itself
        assertThat(a.player.isReleased).isTrue()

        val b = preview()
        b.play(request(3))
        handoff.park(b)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(PlayerHandoff.TIMEOUT_MS + 1))
        assertThat(b.player.isReleased).isTrue()
        assertThat(handoff.take(3)).isNull()
    }

    @Test fun `audio sync shifts keep playback running, set before and changed during play`() {
        val c = controller()
        c.setAudioDelayMs(300)
        c.play(request(4))
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 800 }
        val before = c.player.currentPosition
        c.setAudioDelayMs(-300)
        until { c.player.currentPosition > before + 600 }
        assertThat(c.state.value.phase).isEqualTo(PlaybackPhase.PLAYING)
        assertThat(c.state.value.audioDelayMs).isEqualTo(-300)
        assertThat(c.state.value.error).isNull()
        c.release()
    }

    @Test fun `preferred audio and subtitle languages reach track selection`() {
        val c = controller()
        c.setLanguagePreferences("de", "en")
        val p = c.player.trackSelectionParameters
        assertThat(p.preferredAudioLanguages).containsExactly("de")
        assertThat(p.preferredTextLanguages).containsExactly("en")
        assertThat(p.selectUndeterminedTextLanguage).isFalse()
        c.setLanguagePreferences(null, null)
        assertThat(c.player.trackSelectionParameters.preferredAudioLanguages).isEmpty()
        assertThat(c.player.trackSelectionParameters.preferredTextLanguages).isEmpty()
        c.release()
    }

    @Test fun `zapping 60 times quickly ends on the last channel, playing`() {
        val c = controller()
        for (i in 1..60) {
            c.play(request(i.toLong()))
            shadowOf(Looper.getMainLooper()).idle() // no time to start: the next zap interrupts it
        }
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 500 }
        assertThat(c.state.value.channelId).isEqualTo(60L)
        assertThat(c.state.value.error).isNull()
        c.release()
    }

    @Test fun `server errors are retried and playback recovers`() {
        failuresLeft = 2
        val c = controller()
        c.play(request(7))
        until { c.state.value.phase == PlaybackPhase.PLAYING }
        // ExoPlayer's load-retry absorbs short outages; the controller's own retry covers fatal ones (next test).
        assertThat(requests.get()).isAtLeast(3)
        assertThat(c.state.value.error).isNull()
        c.release()
    }

    @Test fun `the statistics know the kind of stream and its server, and say when a stream cannot tell how far behind it is`() {
        val c = controller()
        c.play(request(2))
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition > 300 }
        val facts = c.streamFacts()
        assertThat(facts.kind).isEqualTo("MPEG-TS")
        assertThat(facts.host).isEqualTo(server.hostName) // the host only: no path, no login
        assertThat(c.liveOffsetMs()).isNull() // a plain transport stream carries no live clock
        assertThat(c.state.value.recoveryNote).isNull()
        assertThat(c.state.value.qualityLowered).isFalse()
        c.release()
    }

    @Test fun `a channel marked low latency aims closer to the live edge than the buffer profile, and only that channel`() {
        val c = controller() // Balanced: six seconds behind
        c.play(request(3))
        assertThat(c.player.currentMediaItem!!.liveConfiguration.targetOffsetMs).isEqualTo(BufferProfile.BALANCED.liveTargetOffsetMs)
        c.play(request(4).copy(lowLatency = true))
        assertThat(c.player.currentMediaItem!!.liveConfiguration.targetOffsetMs).isEqualTo(BufferProfile.LOW_LATENCY.liveTargetOffsetMs)
        c.play(request(3))
        assertThat(c.player.currentMediaItem!!.liveConfiguration.targetOffsetMs).isEqualTo(BufferProfile.BALANCED.liveTargetOffsetMs)
        c.release()
    }

    @Test fun `while a dead stream is retried the viewer is told which attempt it is, and the note goes when it plays`() {
        failuresLeft = Int.MAX_VALUE
        val c = controller()
        c.play(request(8))
        until(60_000) { c.state.value.phase == PlaybackPhase.RECOVERING }
        assertThat(c.state.value.recoveryNote).matches("Connection lost: reconnecting \\(attempt \\d of 4\\)")
        failuresLeft = 0 // the provider is back
        until(60_000) { c.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(c.state.value.recoveryNote).isNull()
        assertThat(c.state.value.error).isNull()
        c.release()
    }

    @Test fun `an archive the server does not have fails at once with its reason, without four retries`() {
        for (path in listOf("/gone/404/a.ts", "/gone/410/b.ts")) {
            val c = controller()
            val before = requests.get()
            c.play(PlaybackRequest(1, server.url(path).toString(), emptyMap(), null, isLive = false, archive = true))
            until(20_000) { c.state.value.phase == PlaybackPhase.ERROR }
            assertThat(c.state.value.errorKind).isEqualTo(PlaybackErrorKind.ARCHIVE_UNAVAILABLE)
            assertThat(c.state.value.error).contains(if ("410" in path) "HTTP 410" else "HTTP 404")
            assertThat(c.state.value.retryAttempt).isEqualTo(0)
            // The loader's own opening attempts only: no reconnect rounds afterwards.
            val atError = requests.get()
            assertThat(atError - before).isAtMost(4)
            repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); Thread.sleep(2) }
            assertThat(requests.get()).isEqualTo(atError)
            c.release()
        }
        // The same answer for a live channel is a server problem, handled by the ordinary retries.
        val live = controller()
        live.play(PlaybackRequest(2, server.url("/gone/404/live.ts").toString(), emptyMap(), null))
        until(60_000) { live.state.value.phase == PlaybackPhase.ERROR || live.state.value.phase == PlaybackPhase.RECOVERING }
        assertThat(live.state.value.errorKind).isNotEqualTo(PlaybackErrorKind.ARCHIVE_UNAVAILABLE)
        live.release()
    }

    @Test fun `a film that keeps failing ends in a readable error, not a crash or a retry loop`() {
        failuresLeft = Int.MAX_VALUE
        val c = controller()
        c.play(request(9).copy(isLive = false))
        until(60_000) { c.state.value.phase == PlaybackPhase.ERROR }
        assertThat(c.state.value.error).isNotEmpty()
        assertThat(c.state.value.reconnectInSec).isNull()
        val count = requests.get()
        repeat(300) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); Thread.sleep(2) }
        assertThat(requests.get()).isEqualTo(count) // gave up: no hidden retry loop
        c.release()
    }

    @Test fun `a live channel that fails is opened again every five seconds, counting down, and plays once the provider is back`() {
        failuresLeft = Int.MAX_VALUE
        val c = controller()
        c.play(request(10))
        until(60_000) { c.state.value.phase == PlaybackPhase.ERROR && c.state.value.reconnectInSec != null }
        assertThat(c.state.value.error).isNotEmpty()
        val atError = requests.get()
        val shown = linkedSetOf<Int>()
        until(20_000) { c.state.value.reconnectInSec?.let(shown::add); c.state.value.phase != PlaybackPhase.ERROR }
        assertThat(shown).containsExactly(5, 4, 3, 2, 1).inOrder()
        assertThat(c.state.value.recoveryNote).isEqualTo("Trying the channel again (automatic try 1)")
        until(20_000) { requests.get() > atError } // really asked the server again
        // Still failing: the quick retries were spent, so it fails again and counts down again.
        until(60_000) { c.state.value.phase == PlaybackPhase.ERROR && c.state.value.reconnectInSec != null }
        failuresLeft = 0 // the provider is back
        until(60_000) { c.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(c.state.value.error).isNull()
        assertThat(c.state.value.reconnectInSec).isNull()
        assertThat(c.state.value.recoveryNote).isNull()
        c.release()
    }

    private fun surface() = android.view.Surface(android.graphics.SurfaceTexture(1))
    private fun request(ch: Long, path: String, picture: Boolean) = PlaybackRequest(ch, server.url("/$path$ch.ts").toString(), emptyMap(), null, expectsPicture = picture)

    /** Runs until the sound has played [ms] and says which notes the viewer saw on the way. */
    private fun notesWhilePlaying(c: LivePlayerController, ms: Long): Set<String> {
        val notes = linkedSetOf<String>()
        until(40_000) { c.state.value.recoveryNote?.let(notes::add); c.player.currentPosition > ms }
        return notes
    }

    @Test fun `a channel that starts with sound only is opened once more, and never again when it stays that way`() {
        val c = controller()
        c.player.setVideoSurface(surface())
        c.play(request(901, "sound", picture = true))
        // Opened again after eight seconds; then it plays past that point without another interruption.
        assertThat(notesWhilePlaying(c, 9_500)).containsExactly("Sound but no picture: opening the channel again")
        // It is a radio station under a plain name: the next visit is not interrupted at all.
        c.play(request(902, "ch", picture = true))
        until { c.state.value.phase == PlaybackPhase.PLAYING }
        c.play(request(901, "sound", picture = true))
        assertThat(notesWhilePlaying(c, 9_500)).isEmpty()
        c.release()
    }

    @Test fun `radio is left alone`() {
        val c = controller()
        c.player.setVideoSurface(surface())
        c.play(request(903, "sound", picture = false))
        assertThat(notesWhilePlaying(c, 9_500)).isEmpty()
        c.release()
    }

    @Test fun `a picture that stops while the sound goes on opens the channel again`() {
        val c = controller()
        c.frozenPicture = com.magstrem.core.playback.FrozenPictureCheck(frozenMs = 4_000, steadyMs = 2_000)
        c.player.setVideoSurface(surface())
        c.play(request(904, "freeze", picture = true))
        until(40_000) { c.state.value.recoveryNote != null }
        assertThat(c.state.value.recoveryNote).isEqualTo("The picture froze: opening the channel again")
        assertThat(c.state.value.error).isNull()
        until { c.state.value.phase == PlaybackPhase.PLAYING && c.player.currentPosition in 500..3_500 } // from the start again
        c.release()
    }

    @Test fun `changing channel during the countdown cancels the automatic try`() {
        failuresLeft = Int.MAX_VALUE
        val c = controller()
        c.play(request(11))
        until(60_000) { c.state.value.phase == PlaybackPhase.ERROR && c.state.value.reconnectInSec != null }
        failuresLeft = 0
        c.play(request(12))
        paths.clear()
        until(20_000) { c.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(c.state.value.reconnectInSec).isNull()
        repeat(80) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); Thread.sleep(2) }
        assertThat(c.state.value.channelId).isEqualTo(12L)
        assertThat(paths).doesNotContain("/ch11.ts") // the old channel was not opened again
        assertThat(c.state.value.recoveryNote.orEmpty()).doesNotContain("Trying the channel again")
        c.release()
    }

    @Test fun `background and foreground release and re-acquire the stream`() {
        val c = controller()
        c.play(request(3))
        until { c.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(c.mediaBufferBytes).isGreaterThan(0)
        c.suspendPlayback()
        until { c.player.playbackState == androidx.media3.common.Player.STATE_IDLE }
        // Going to the background hands the media memory back (the allocator trims on the player's reset).
        until { c.mediaBufferBytes == 0 }
        val before = requests.get()
        c.resumePlayback()
        until { c.state.value.phase == PlaybackPhase.PLAYING }
        assertThat(requests.get()).isGreaterThan(before) // re-tuned, not resumed from a dead connection
        c.release()
    }

    @Test fun `creating and releasing many players does not leak threads`() {
        // Warm-up so lazily created shared threads (OkHttp, Media3) exist before counting.
        controller().also { it.play(request(1)); until { it.state.value.phase == PlaybackPhase.PLAYING }; it.release() }
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        val baseline = Thread.activeCount()
        repeat(20) { i ->
            val c = controller()
            c.play(request(i.toLong()))
            until { c.state.value.phase == PlaybackPhase.PLAYING }
            c.release()
        }
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(500)
        // Each player owns a playback thread; after release they must be gone (small slack for pools).
        val leftover = Thread.getAllStackTraces().keys.map { it.name }.groupingBy { it.replace(Regex("\\d+"), "#") }.eachCount()
        assertWithMessage("threads: %s", leftover).that(Thread.activeCount()).isAtMost(baseline + 4)
    }
}
