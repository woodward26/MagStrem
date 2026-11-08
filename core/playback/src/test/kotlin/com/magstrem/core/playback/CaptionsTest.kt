package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CaptionsTest {
    private fun tone(seconds: Double, rate: Int, channels: Int, hz: Double, amp: Double): ShortArray {
        val frames = (seconds * rate).toInt()
        return ShortArray(frames * channels) { i -> (sin(2 * PI * hz * (i / channels) / rate) * amp).toInt().toShort() }
    }

    @Test fun `48 kHz stereo becomes 16 kHz mono with pitch and level kept`() {
        val r = SpeechResampler(48_000, 2)
        val out = tone(1.0, 48_000, 2, 440.0, 10_000.0).toList().chunked(4_801).flatMap { r.feed16(it.toShortArray()).toList() } // odd buffer sizes
        assertThat(out.size).isIn(15_990..16_010)
        val crossings = out.zipWithNext().count { (a, b) -> (a < 0) != (b < 0) }
        assertThat(crossings).isIn(870..890) // 440 Hz → 880 sign changes per second
        assertThat(out.drop(100).maxOf { it.toInt() }).isIn(9_000..10_100)
    }

    @Test fun `chunker drops silence and cuts at pauses`() {
        val c = CaptionChunker(minMs = 2_000, maxMs = 6_000)
        val silence = ShortArray(16_000)
        val speech = tone(3.0, 16_000, 1, 220.0, 4_000.0)
        val chunks = c.add(silence, 0) + c.add(speech, 1_000) + c.add(ShortArray(8_000), 4_000)
        assertThat(chunks).hasSize(1)
        assertThat(chunks[0].startMs).isEqualTo(0)
        assertThat(chunks[0].durationMs).isIn(4_250L..4_400L) // 1 s lead-in + 3 s speech + the 300 ms pause that closed it

        val quiet = CaptionChunker()
        val none = (0 until 10).flatMap { quiet.add(ShortArray(16_000) { (it % 7 - 3).toShort() }, it * 1_000L) }
        assertThat(none).isEmpty() // 10 s of near-silence: nothing to transcribe or send
    }

    @Test fun `long speech is split at the maximum length`() {
        val c = CaptionChunker(maxMs = 6_000)
        val chunks = c.add(tone(14.0, 16_000, 1, 300.0, 5_000.0), 10_000)
        assertThat(chunks.map { it.startMs }).containsExactly(10_000L, 16_000L).inOrder()
        assertThat(chunks.all { it.durationMs == 6_000L }).isTrue()
    }

    @Test fun `wav header is valid`() {
        val wav = WavEncoder.encode(ShortArray(16_000))
        assertThat(String(wav, 0, 4)).isEqualTo("RIFF")
        assertThat(String(wav, 8, 4)).isEqualTo("WAVE")
        assertThat(wav.size).isEqualTo(44 + 32_000)
        assertThat(java.nio.ByteBuffer.wrap(wav, 24, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int).isEqualTo(16_000)
    }

    @Test fun `timeline shows late captions at their media time plus delay`() {
        val t = CaptionTimeline()
        t.add(listOf(CaptionSegment(10_000, 11_000, "Hello."), CaptionSegment(11_200, 14_000, "How are you?")))
        assertThat(t.visibleAt(10_500)).containsExactly("Hello.")
        assertThat(t.visibleAt(11_500)).containsExactly("Hello.", "How are you?").inOrder() // short line held for 2.5 s
        assertThat(t.visibleAt(13_000, delayMs = 3_000)).containsExactly("Hello.")
        assertThat(t.visibleAt(20_000)).isEmpty()
        assertThat(CaptionTimeline.wrap("one two three four five six seven", 14)).containsExactly("one two three", "four five six", "seven").inOrder()
    }
}
