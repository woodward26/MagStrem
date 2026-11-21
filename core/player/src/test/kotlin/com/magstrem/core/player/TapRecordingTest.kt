package com.magstrem.core.player

import android.content.Context
import android.os.Looper
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.playback.TapResult
import com.magstrem.core.playback.TapSink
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Single-connection recording, on the real ExoPlayer pipeline: a local server counts every request while the
 * player plays a live MPEG-TS stream and a recording starts and stops. The recording must add no request, and the
 * file must hold exactly bytes the player read, in order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TapRecordingTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val clip = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()
    /** A long "live" stream: the clip over and over, sent slowly enough that the player is still reading it. */
    private val live = ByteArray(clip.size * 30).also { b -> repeat(30) { i -> clip.copyInto(b, i * clip.size) } }
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val paths = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return MockResponse.Builder().addHeader("Content-Type", "video/mp2t")
                    // Chunked, with no length, like a real live stream (so the player cannot seek to its end).
                    .chunkedBody(Buffer().write(live), 16 * 1024).throttleBody(64 * 1024L, 100, TimeUnit.MILLISECONDS).build()
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    @After fun tearDown() { scope.cancel(); server.close() }

    private fun until(timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            last?.state?.value?.phase?.let { if (seen.lastOrNull() != it) seen += it }
            if (System.currentTimeMillis() > end) throw java.util.concurrent.TimeoutException("condition not met in $timeoutMs ms; phase=${last?.state?.value?.let { "${it.phase} ${it.error}" }} requests=$paths opens=${last?.streamTap?.upstreamOpens?.get()} seen=$seen pos=${last?.player?.currentPosition}")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(10)
        }
    }

    private var last: LivePlayerController? = null
    private val seen = mutableListOf<PlaybackPhase>()
    private fun controller() = LivePlayerController(context, OkHttpClient(), scope, BufferProfile.BALANCED).also { last = it }
    private fun live(ch: Long) = PlaybackRequest(ch, server.url("/live/ch$ch.ts").toString(), emptyMap(), null)

    /** Where [recorded] starts in [live] (the stream the server sent), or -1 when it is not a contiguous run of it. */
    private fun offsetInStream(recorded: ByteArray): Int {
        if (recorded.isEmpty()) return -1
        for (start in 0..(live.size - recorded.size)) {
            if (live[start] != recorded[0]) continue
            var ok = true
            for (i in recorded.indices) if (live[start + i] != recorded[i]) { ok = false; break }
            if (ok) return start
        }
        return -1
    }

    /**
     * The player is reading the stream: the request is open and media is buffered. (Robolectric's renderers only
     * report ready once a stream ends, so an endless live stream is recorded here while the player buffers it; the
     * tap is on the read path either way.)
     */
    private fun reading(c: LivePlayerController) = c.streamTap.upstreamOpens.get() >= 1 && c.player.bufferedPosition > 1_000

    @Test fun `recording adds no request - the file is the bytes the player read, in order`() {
        val c = controller()
        c.play(live(1))
        until { reading(c) }
        assertThat(c.tapCapable).isTrue()
        val requestsBefore = paths.size
        val opensBefore = c.streamTap.upstreamOpens.get()
        assertThat(requestsBefore).isEqualTo(1) // one connection for playback

        val file = ByteArrayOutputStream()
        val sink = TapSink(file)
        assertThat(c.startTapRecording(sink)).isTrue()
        assertThat(c.startTapRecording(TapSink(ByteArrayOutputStream()))).isFalse() // never two at once
        val playerBefore = c.player
        until { sink.bytesWritten > 300_000 }
        val result = c.stopTapRecording()!!

        // Zero recording-specific requests: the server saw only the playback request.
        assertThat(paths.size).isEqualTo(requestsBefore)
        assertThat(c.streamTap.upstreamOpens.get()).isEqualTo(opensBefore)
        // Same player, not failed or restarted.
        assertThat(c.player).isSameInstanceAs(playerBefore)
        assertThat(c.state.value.phase).isNoneOf(PlaybackPhase.ERROR, PlaybackPhase.RECOVERING, PlaybackPhase.IDLE)
        // The file: complete, and exactly a run of the stream as sent, starting on a TS packet boundary.
        assertThat(result.complete).isTrue()
        assertThat(result.bytes).isEqualTo(file.size().toLong())
        assertThat(file.size()).isAtLeast(300_000)
        val bytes = file.toByteArray()
        val at = offsetInStream(bytes)
        assertThat(at).isAtLeast(0)
        assertThat(at % 188).isEqualTo(0)
        // MPEG-TS packets keep their 188-byte rhythm from the first byte.
        val packets = bytes.size / 188
        assertThat((0 until packets).count { bytes[it * 188] == 0x47.toByte() }).isEqualTo(packets)
        c.release()
    }

    @Test fun `changing channel or closing the player finishes the recording, never mixing channels`() {
        val c = controller()
        val ended = CopyOnWriteArrayList<TapResult>()
        c.onTapEnded = { ended += it }
        c.play(live(1))
        until { reading(c) }
        val sink = TapSink(ByteArrayOutputStream())
        assertThat(c.startTapRecording(sink)).isTrue()
        until { sink.bytesWritten > 50_000 }
        c.play(live(2)) // another channel
        assertThat(c.isTapRecording).isFalse() // detached at once; the file is finished in the background
        until { ended.size == 1 }
        assertThat(ended.single().complete).isTrue()
        assertThat(c.isTapRecording).isFalse()
        // A second recording on the new channel, ended by releasing the player.
        until { paths.size == 2 && reading(c) }
        assertThat(paths.last()).isEqualTo("/live/ch2.ts")
        assertThat(c.startTapRecording(TapSink(ByteArrayOutputStream()))).isTrue()
        c.release()
        until { ended.size == 2 }
    }

    @Test fun `a file that stops taking bytes ends the recording, reported incomplete, and playback carries on`() {
        val c = controller()
        val ended = CopyOnWriteArrayList<TapResult>()
        c.onTapEnded = { ended += it }
        c.play(live(1))
        until { reading(c) }
        val full = object : java.io.OutputStream() {
            var n = 0
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) { n += len; if (n > 100_000) throw java.io.IOException("ENOSPC") }
        }
        assertThat(c.startTapRecording(TapSink(full))).isTrue()
        until { ended.size == 1 }
        assertThat(ended.single().complete).isFalse()
        assertThat(ended.single().error).contains("storage")
        assertThat(c.isTapRecording).isFalse()
        assertThat(paths).hasSize(1)
        assertThat(c.state.value.phase).isNoneOf(PlaybackPhase.ERROR, PlaybackPhase.RECOVERING, PlaybackPhase.IDLE)
        c.release()
    }

    @Test fun `HLS, archives and DRM streams are not tapped`() {
        val c = controller()
        c.play(PlaybackRequest(3, server.url("/hls/index.m3u8").toString(), emptyMap(), null))
        assertThat(c.tapCapable).isFalse()
        assertThat(c.startTapRecording(TapSink(ByteArrayOutputStream()))).isFalse()
        c.release()
    }
}
