@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.playback.SubtitleParser
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PlaybackExtrasTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun run(p: GainAudioProcessor, samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        p.queueInput(input)
        val out = p.output
        return ShortArray(out.remaining() / 2) { out.getShort() }
    }

    @Test fun `gain processor boosts pcm16 and is inactive for encoded audio`() {
        val p = GainAudioProcessor()
        assertThat(p.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))).isEqualTo(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        assertThat(run(p, shortArrayOf(1000, -1000, 0))).isEqualTo(shortArrayOf(1000, -1000, 0)) // 0 dB passes through
        p.gain = 2f
        val boosted = run(p, shortArrayOf(1000, -1000, 30000))
        assertThat(boosted[0].toInt()).isEqualTo(2000)
        assertThat(boosted[1].toInt()).isEqualTo(-2000)
        assertThat(boosted[2].toInt()).isIn(29_000..32_767) // soft-clipped, not wrapped

        val ac3 = GainAudioProcessor()
        assertThat(ac3.configure(AudioFormat(48_000, 6, C.ENCODING_AC3))).isEqualTo(AudioFormat.NOT_SET)
    }

    @Test fun `decoder errors are classified for transcode fallback`() {
        assertThat(LivePlayerController.errorKind(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)).isEqualTo(PlaybackErrorKind.UNSUPPORTED_FORMAT)
        assertThat(LivePlayerController.errorKind(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)).isEqualTo(PlaybackErrorKind.UNSUPPORTED_FORMAT)
        assertThat(LivePlayerController.errorKind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)).isEqualTo(PlaybackErrorKind.NETWORK)
        assertThat(LivePlayerController.errorKind(PlaybackException.ERROR_CODE_DRM_UNSPECIFIED)).isEqualTo(PlaybackErrorKind.OTHER)
    }

    @Test fun `only progressive http files use the disk cache`() {
        assertThat(LivePlayerController.isProgressiveHttp("https://jf/Videos/1/stream?static=true&api_key=x")).isTrue()
        assertThat(LivePlayerController.isProgressiveHttp("http://x/movie/u/p/5.mkv")).isTrue()
        assertThat(LivePlayerController.isProgressiveHttp("http://x/master.m3u8?a=1")).isFalse()
        assertThat(LivePlayerController.isProgressiveHttp("smb://3/Movies/a.mkv")).isFalse()
        assertThat(LivePlayerController.isProgressiveHttp("file:///data/rec.ts")).isFalse()
    }

    @Test fun `subtitle loader decodes legacy encodings and writes shifted webvtt`() {
        val srt = File(tmp.root, "film.en.srt")
        srt.writeBytes("1\n00:00:05,000 --> 00:00:06,000\nCafé\n".toByteArray(charset("windows-1252")))
        val loader = SubtitleLoader(OkHttpClient(), emptySet(), File(tmp.root, "cache"))
        val sub = ExternalSubtitle(srt.toURI().toString(), ExternalSubtitle.MIME_SRT, "en", "English")
        assertThat(loader.cues(sub).single().text).isEqualTo("Café")
        val shifted = loader.shifted(sub, -2_000)
        assertThat(shifted.mimeType).isEqualTo(ExternalSubtitle.MIME_VTT)
        val cue = SubtitleParser.parse(File(java.net.URI(shifted.url)).readText()).single()
        assertThat(cue.startMs).isEqualTo(3_000)
        assertThat(loader.shifted(sub, 0)).isSameInstanceAs(sub)
    }
}

class AudioTapTest {
    @Test fun `tap passes audio through unchanged and writes 16 kHz mono with media time`() {
        val tap = AudioTapProcessor()
        tap.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        tap.flush()
        val ring = com.magstrem.core.playback.SpscShortRing(16_000)
        tap.ring = ring
        tap.anchor(5_000)
        val frames = 4_800 // 100 ms
        repeat(3) {
            val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
            repeat(frames * 2) { i -> input.putShort((i % 100).toShort()) }
            input.flip()
            val copy = ByteArray(input.remaining()).also { input.duplicate().get(it) }
            tap.queueInput(input)
            val out = tap.output
            assertThat(ByteArray(out.remaining()).also { out.get(it) }).isEqualTo(copy)
        }
        val got = ShortArray(16_000)
        val n = ring.read(got)
        assertThat(n).isIn(4_790..4_810) // 300 ms at 16 kHz
        assertThat(tap.positionOf(0)).isEqualTo(5_000L)
        assertThat(tap.positionOf(1_600)).isEqualTo(5_100L)
        tap.ring = null
    }

    @Test fun `samples are read in the platform byte order whatever the buffer says`() {
        val tap = AudioTapProcessor()
        tap.configure(AudioFormat(16_000, 1, C.ENCODING_PCM_16BIT))
        tap.flush()
        val ring = com.magstrem.core.playback.SpscShortRing(4_096)
        tap.ring = ring
        tap.anchor(0)
        val native = ByteBuffer.allocate(3_200).order(ByteOrder.nativeOrder())
        repeat(1_600) { native.putShort(1_000) }
        native.flip()
        // Same bytes, labelled with the other order.
        val other = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        tap.queueInput(native.duplicate().order(other))
        val got = ShortArray(4_096)
        val n = ring.read(got)
        assertThat(n).isGreaterThan(1_000)
        // Past the low-pass warm-up every sample is the original value.
        assertThat(got.copyOfRange(100, n).toSet()).containsExactly(1_000.toShort())
    }
}

class SubtitleLimitTest {
    @Test fun `oversized subtitle downloads are refused, even without a content length`() {
        val server = mockwebserver3.MockWebServer().apply { start() }
        val big = okio.Buffer().write(ByteArray(9 * 1024 * 1024) { 'a'.code.toByte() })
        server.enqueue(mockwebserver3.MockResponse.Builder().chunkedBody(big, 64 * 1024).build()) // no Content-Length
        server.enqueue(mockwebserver3.MockResponse.Builder().body("1\n00:00:01,000 --> 00:00:02,000\nok\n").build())
        val loader = SubtitleLoader(OkHttpClient(), emptySet(), File(System.getProperty("java.io.tmpdir"), "subs-limit"))
        fun sub() = ExternalSubtitle(server.url("/s.srt").toString(), ExternalSubtitle.MIME_SRT, null, "x")
        val e = runCatching { loader.text(sub()) }.exceptionOrNull()
        assertThat(e).hasMessageThat().contains("too large")
        assertThat(loader.cues(sub()).single().text).isEqualTo("ok")
        server.close()
    }
}
