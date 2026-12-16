@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/**
 * The mix used to turn 5.1 and 7.1 sound into stereo, kept apart from Android so it can be tested directly.
 *
 * Channel order is Android's (and FFmpeg's) for these layouts: 5.1 = FL FR FC LFE SL SR and
 * 7.1 = FL FR FC LFE BL BR SL SR. The centre channel, which carries the dialogue, goes into both sides at full
 * level (a plain downmix lowers it by 3 dB, which is why speech often sinks under music and effects on TV
 * speakers); the surrounds go in at half level and the LFE channel is left out, as in the usual broadcast mix.
 * Everything is scaled by [HEADROOM] and peaks are rounded off by [limit], so loud scenes do not crackle.
 */
object Downmix {
    const val HEADROOM = 0.6f
    private const val CENTRE = 1f
    private const val SURROUND = 0.5f

    /** Layouts this mixes; others (mono, stereo, unusual counts) pass through for Android to handle. */
    fun handles(channels: Int): Boolean = channels == 6 || channels == 8

    /** Left and right for one frame of [channels] samples starting at [frame][offset]. */
    fun mix(frame: FloatArray, offset: Int, channels: Int, out: FloatArray) {
        val fl = frame[offset]
        val fr = frame[offset + 1]
        val c = frame[offset + 2] * CENTRE
        // frame[offset + 3] is the LFE channel: left out.
        var l = fl + c
        var r = fr + c
        for (i in 4 until channels step 2) {
            l += frame[offset + i] * SURROUND
            r += frame[offset + i + 1] * SURROUND
        }
        out[0] = limit(l * HEADROOM)
        out[1] = limit(r * HEADROOM)
    }

    /** Leaves quiet and normal sound alone; above 0.8 it bends smoothly so the result never passes full scale. */
    fun limit(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        return sign(x) * (KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE)))
    }

    private const val KNEE = 0.8f
}

/**
 * Mixes 5.1 and 7.1 decoded sound down to stereo while [enabled] says so (read when a track starts, so a change
 * applies from the next stream). Encoded sound never reaches it: while it is on, [AudioOutputPolicy] has the
 * player decode Dolby and DTS instead of passing them on.
 */
class StereoDownmixProcessor(private val enabled: () -> Boolean) : BaseAudioProcessor() {
    private var frameIn = FloatArray(0)
    private val frameOut = FloatArray(2)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val pcm = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!pcm || !Downmix.handles(inputAudioFormat.channelCount) || !enabled()) return AudioFormat.NOT_SET // inactive
        frameIn = FloatArray(inputAudioFormat.channelCount)
        return AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerFrame = channels * if (float) 4 else 2
        val frames = inputBuffer.remaining() / bytesPerFrame
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * 2 * if (float) 4 else 2)
        repeat(frames) {
            for (ch in 0 until channels) frameIn[ch] = if (float) inputBuffer.getFloat() else inputBuffer.getShort() / 32768f
            Downmix.mix(frameIn, 0, channels, frameOut)
            if (float) { out.putFloat(frameOut[0]); out.putFloat(frameOut[1]) }
            else { out.putShort(toShort(frameOut[0])); out.putShort(toShort(frameOut[1])) }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    private fun toShort(x: Float): Short = (x * 32767f).toInt().coerceIn(-32768, 32767).toShort()
}
