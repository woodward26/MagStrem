package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.AudioSync
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioDelayProcessorTest {
    private val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT) // 4 bytes per frame
    private val p = AudioDelayProcessor().apply { configure(format); flush(AudioProcessor.StreamMetadata.DEFAULT) }

    /** [frames] frames of a non-zero sample, so silence and sound can be told apart. */
    private fun pcm(frames: Int): ByteBuffer = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder()).apply {
        repeat(frames * 2) { putShort(1000) }
        flip()
    }

    /** Feeds [frames] frames and returns (silent frames, sound frames) that came out. */
    private fun feed(frames: Int): Pair<Int, Int> {
        p.queueInput(pcm(frames))
        val out = p.output
        var silent = 0
        var sound = 0
        while (out.remaining() >= 4) {
            val l = out.getShort(); out.getShort()
            if (l.toInt() == 0) silent++ else sound++
        }
        return silent to sound
    }

    @Test fun `sound later inserts the delay as silence once, then passes audio through`() {
        p.delayMs = 100
        assertThat(feed(480)).isEqualTo(4_800 to 480) // 100 ms at 48 kHz, then the 10 ms that came in
        assertThat(feed(480)).isEqualTo(0 to 480)
    }

    @Test fun `sound earlier leaves samples out until the shift is reached, across buffers`() {
        p.delayMs = -50 // 2400 frames
        assertThat(feed(1_000)).isEqualTo(0 to 0)
        assertThat(feed(1_000)).isEqualTo(0 to 0)
        assertThat(feed(1_000)).isEqualTo(0 to 600)
        assertThat(feed(1_000)).isEqualTo(0 to 1_000)
    }

    @Test fun `a change while playing applies only the difference`() {
        p.delayMs = 100
        feed(480)
        p.delayMs = 150
        assertThat(feed(480)).isEqualTo(2_400 to 480) // the extra 50 ms
        p.delayMs = 100
        assertThat(feed(4_800)).isEqualTo(0 to 2_400) // 50 ms taken back out
    }

    @Test fun `after a seek or re-tune the whole delay is applied again`() {
        p.delayMs = 20
        feed(480)
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertThat(feed(480)).isEqualTo(960 to 480)
    }

    @Test fun `limits and labels`() {
        p.delayMs = 99_000
        assertThat(p.delayMs).isEqualTo(AudioSync.MAX_MS)
        assertThat(AudioSync.label(0)).isEqualTo("In sync")
        assertThat(AudioSync.label(150)).isEqualTo("Sound 150 ms later")
        assertThat(AudioSync.label(-500)).isEqualTo("Sound 500 ms earlier")
        assertThat(AudioSync.label(1_500)).isEqualTo("Sound 1.5 s later")
        assertThat(AudioSync.label(-2_000)).isEqualTo("Sound 2 s earlier")
    }

    @Test fun `encoded passthrough is left alone`() {
        val q = AudioDelayProcessor()
        assertThat(q.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_AC3))).isEqualTo(AudioProcessor.AudioFormat.NOT_SET)
        assertThat(q.isActive).isFalse()
    }
}
