@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Audio sync: moves the sound against the picture by [delayMs] (positive = sound later).
 *
 * ExoPlayer times video against the audio actually played. Writing extra silence therefore holds the sound
 * back while the picture carries on (sound later); leaving samples out brings the sound forward (sound
 * earlier). A change while playing applies only the difference, so the picture never stops; after a seek
 * or re-tune the audio output starts again from zero and the whole delay is applied once more.
 *
 * Decoded PCM only: encoded passthrough to a receiver (Dolby, DTS) never reaches audio processors.
 */
class AudioDelayProcessor : BaseAudioProcessor() {
    @Volatile var delayMs: Int = 0
        set(value) { field = com.magstrem.core.model.AudioSync.clamp(value) }

    /** Frames of shift already applied since the last flush (negative = frames left out). */
    private var appliedFrames = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) inputAudioFormat
        else AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        val wanted = delayMs.toLong() * inputAudioFormat.sampleRate / 1000
        var diff = wanted - appliedFrames
        if (diff < 0) {
            // Sound earlier: leave out whole frames from the input until the shift is reached.
            val drop = min(-diff, (inputBuffer.remaining() / bytesPerFrame).toLong())
            inputBuffer.position(inputBuffer.position() + (drop * bytesPerFrame).toInt())
            appliedFrames -= drop
            diff = 0
        }
        val silenceBytes = (diff * bytesPerFrame).toInt()
        val remaining = inputBuffer.remaining()
        if (silenceBytes == 0 && remaining == 0) return
        val out = replaceOutputBuffer(silenceBytes + remaining)
        if (silenceBytes > 0) {
            // Zero is silence for both 16-bit and float PCM.
            repeat(silenceBytes) { out.put(0) }
            appliedFrames += diff
        }
        out.put(inputBuffer)
        out.flip()
    }

    override fun onFlush(streamMetadata: androidx.media3.common.audio.AudioProcessor.StreamMetadata) { appliedFrames = 0 }

    override fun onReset() { appliedFrames = 0 }
}
