package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class StereoDownmixTest {
    private fun mix(vararg frame: Float): FloatArray = FloatArray(2).also { Downmix.mix(frame, 0, frame.size, it) }

    @Test fun `dialogue in the centre reaches both sides at full level, the bass channel is left out`() {
        // FL FR FC LFE SL SR
        val centre = mix(0f, 0f, 0.5f, 0f, 0f, 0f)
        assertThat(centre[0]).isWithin(1e-6f).of(0.5f * Downmix.HEADROOM)
        assertThat(centre[1]).isWithin(1e-6f).of(0.5f * Downmix.HEADROOM)
        val lfe = mix(0f, 0f, 0f, 0.9f, 0f, 0f)
        assertThat(lfe[0]).isEqualTo(0f)
        assertThat(lfe[1]).isEqualTo(0f)
    }

    @Test fun `fronts stay on their side, surrounds join at half level`() {
        val left = mix(0.5f, 0f, 0f, 0f, 0.4f, 0f)
        assertThat(left[0]).isWithin(1e-6f).of((0.5f + 0.2f) * Downmix.HEADROOM)
        assertThat(left[1]).isEqualTo(0f)
        // 7.1: FL FR FC LFE BL BR SL SR — both surround pairs join their side.
        val right71 = mix(0f, 0f, 0f, 0f, 0f, 0.2f, 0f, 0.2f)
        assertThat(right71[0]).isEqualTo(0f)
        assertThat(right71[1]).isWithin(1e-6f).of(0.2f * Downmix.HEADROOM)
    }

    @Test fun `loud scenes are rounded off below full scale, quiet sound is untouched`() {
        val loud = mix(1f, 1f, 1f, 1f, 1f, 1f)
        assertThat(loud[0]).isLessThan(1f)
        assertThat(loud[0]).isGreaterThan(0.8f)
        assertThat(Downmix.limit(0.3f)).isEqualTo(0.3f)
        assertThat(Downmix.limit(-5f)).isAtLeast(-1f)
        assertThat(Downmix.limit(-5f)).isLessThan(-0.95f)
    }

    @Test fun `only 5_1 and 7_1 are mixed`() {
        assertThat(Downmix.handles(6)).isTrue()
        assertThat(Downmix.handles(8)).isTrue()
        assertThat(Downmix.handles(2)).isFalse()
        assertThat(Downmix.handles(1)).isFalse()
        assertThat(Downmix.handles(4)).isFalse()
    }

    @Test fun `the processor turns 16-bit 5_1 into stereo only while switched on`() {
        var on = false
        val p = StereoDownmixProcessor { on }
        val surround = AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT)
        p.configure(surround); p.flush()
        assertThat(p.isActive).isFalse()

        on = true
        val out = p.configure(surround)
        p.flush()
        assertThat(p.isActive).isTrue()
        assertThat(out.channelCount).isEqualTo(2)

        // Two frames: centre only, then front-left only.
        val input = ByteBuffer.allocateDirect(2 * 6 * 2).order(ByteOrder.nativeOrder())
        shortArrayOf(0, 0, 16384, 0, 0, 0, 16384, 0, 0, 0, 0, 0).forEach { input.putShort(it) }
        input.flip()
        p.queueInput(input)
        val o = p.output
        assertThat(o.remaining()).isEqualTo(2 * 2 * 2)
        val expected = (0.5f * Downmix.HEADROOM * 32767f).toInt()
        assertThat(o.getShort().toInt()).isWithin(1).of(expected)
        assertThat(o.getShort().toInt()).isWithin(1).of(expected)
        assertThat(o.getShort().toInt()).isWithin(1).of(expected)
        assertThat(o.getShort().toInt()).isEqualTo(0)
    }

    @Test fun `stereo and encoded sound pass through untouched`() {
        val p = StereoDownmixProcessor { true }
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)); p.flush()
        assertThat(p.isActive).isFalse()
        p.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_AC3)); p.flush()
        assertThat(p.isActive).isFalse()
    }
}
