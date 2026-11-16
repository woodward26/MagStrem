package com.magstrem.core.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Mono 16 kHz PCM, the format every speech recogniser accepts. [startMs] is the media position of the first sample. */
class AudioChunk(val samples: ShortArray, val startMs: Long) {
    val durationMs: Long get() = samples.size * 1000L / SPEECH_RATE
    companion object { const val SPEECH_RATE = 16_000 }
}

/** One recognised line, in media time. */
data class CaptionSegment(val startMs: Long, val endMs: Long, val text: String)

/**
 * Extension point for live captions. Implementations: on-device Android recogniser, an OpenAI-compatible
 * transcription endpoint (cloud; requires explicit consent), or others added later.
 */
interface TranscriptionProvider {
    val name: String
    /** Host that audio is sent to, or null for on-device providers (no audio leaves the TV). */
    val remoteHost: String?
    suspend fun transcribe(chunk: AudioChunk, language: String?, translateToEnglish: Boolean): List<CaptionSegment>
}

/**
 * Downmixes interleaved PCM to mono and resamples to 16 kHz (linear interpolation after a box low-pass of
 * the decimation width, enough for speech). Stateful across buffers so there are no clicks at boundaries.
 */
class SpeechResampler(private val inRate: Int, private val channels: Int) {
    private val step = inRate.toDouble() / AudioChunk.SPEECH_RATE
    private var pos = 0.0
    private var prev = 0f
    private val window = maxOf(1, (step).toInt())
    private val history = FloatArray(window)
    private var hIndex = 0
    private var hSum = 0f
    // Primitive output buffer: this runs on the audio thread, where boxing every sample would feed the GC.
    private var produced = ShortArray(4096)
    private var producedCount = 0

    /** Feeds interleaved 16-bit frames; returns the 16 kHz mono samples produced. */
    fun feed16(pcm: ShortArray, frames: Int = pcm.size / channels): ShortArray {
        producedCount = 0
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += pcm[f * channels + c]
            push(sum / channels)
        }
        return produced.copyOf(producedCount)
    }

    private var target: SpscShortRing? = null

    /**
     * The audio-thread path: reads interleaved PCM (16-bit, or float in [-1, 1] when [float]) straight from the
     * player's [buf] between its position and limit, and writes 16 kHz mono into [out]. Allocates nothing.
     * The samples are taken in the platform's byte order, whatever order [buf] is labelled with.
     */
    fun feed(buf: java.nio.ByteBuffer, float: Boolean, out: SpscShortRing) {
        target = out
        val swap = buf.order() != java.nio.ByteOrder.nativeOrder()
        val bytes = if (float) 4 else 2
        val frameBytes = bytes * channels
        var at = buf.position()
        val end = buf.limit() - frameBytes + 1
        while (at < end) {
            var sum = 0f
            for (c in 0 until channels) {
                val i = at + c * bytes
                sum += if (float) {
                    val raw = buf.getInt(i)
                    Float.fromBits(if (swap) Integer.reverseBytes(raw) else raw) * 32767f
                } else {
                    val raw = buf.getShort(i)
                    (if (swap) java.lang.Short.reverseBytes(raw) else raw).toFloat()
                }
            }
            push(sum / channels)
            at += frameBytes
        }
        target = null
    }

    /** Same for float PCM in [-1, 1]. */
    fun feedFloat(pcm: FloatArray, frames: Int = pcm.size / channels): ShortArray {
        producedCount = 0
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += pcm[f * channels + c]
            push(sum / channels * 32767f)
        }
        return produced.copyOf(producedCount)
    }

    private fun push(sample: Float) {
        // Moving-average low-pass over one output period avoids aliasing from 48 kHz down to 16 kHz.
        hSum += sample - history[hIndex]
        history[hIndex] = sample
        hIndex = (hIndex + 1) % window
        val filtered = hSum / window
        // Emit every output sample whose time falls between prev and this input sample.
        while (pos < 1.0) {
            val v = prev + (filtered - prev) * pos.toFloat()
            val sample = v.toInt().coerceIn(-32768, 32767).toShort()
            val ring = target
            if (ring != null) ring.write(sample)
            else {
                if (producedCount == produced.size) produced = produced.copyOf(produced.size * 2)
                produced[producedCount++] = sample
            }
            pos += step
        }
        pos -= 1.0
        prev = filtered
    }
}

/**
 * Cuts the 16 kHz stream into chunks for recognition. A chunk closes after [maxMs], or earlier at a pause in
 * speech once it holds [minMs]; chunks without speech energy are dropped so silence and music beds are never
 * transcribed (or sent anywhere).
 */
class CaptionChunker(private val minMs: Long = 2_000, private val maxMs: Long = 6_000, private val silenceRms: Double = 300.0) {
    private var buffer = ShortArray(AudioChunk.SPEECH_RATE * 6)
    private var size = 0
    private var startMs = -1L
    private var quietMs = 0L
    private var voicedMs = 0L

    /** [positionMs] = media time of the first sample in [samples]; only the first [length] samples are used. */
    fun add(samples: ShortArray, positionMs: Long, length: Int = samples.size): List<AudioChunk> {
        val out = ArrayList<AudioChunk>()
        if (startMs < 0) startMs = positionMs
        // 20 ms frames for the voice/silence decision.
        val frame = AudioChunk.SPEECH_RATE / 50
        var i = 0
        while (i < length) {
            val end = minOf(length, i + frame)
            var sq = 0.0
            if (size + (end - i) > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + (end - i)))
            for (k in i until end) { buffer[size++] = samples[k]; sq += samples[k].toDouble() * samples[k] }
            val rms = sqrt(sq / (end - i))
            val ms = (end - i) * 1000L / AudioChunk.SPEECH_RATE
            if (rms < silenceRms) quietMs += ms else { quietMs = 0; voicedMs += ms }
            val dur = size * 1000L / AudioChunk.SPEECH_RATE
            if (dur >= maxMs || (dur >= minMs && quietMs >= 300)) emit()?.let { out += it; startMs = positionMs + end * 1000L / AudioChunk.SPEECH_RATE }
            i = end
        }
        return out
    }

    /** Discards buffered audio (seek, channel change). */
    fun reset() { size = 0; startMs = -1; quietMs = 0; voicedMs = 0 }

    private fun emit(): AudioChunk? {
        val chunk = if (voicedMs >= 300) AudioChunk(buffer.copyOf(size), startMs) else null
        size = 0; quietMs = 0; voicedMs = 0
        return chunk
    }
}

object WavEncoder {
    /** 16-bit mono WAV at 16 kHz. */
    fun encode(samples: ShortArray, rate: Int = AudioChunk.SPEECH_RATE): ByteArray {
        val data = samples.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        samples.forEach { b.putShort(it) }
        return b.array()
    }
}

/**
 * Captions on screen. Segments arrive late (recognition takes time), so each is shown from its media time
 * plus a user [delay][visibleAt]; at most [maxLines] recent lines, each for at least [minShowMs].
 */
class CaptionTimeline(private val maxLines: Int = 2, private val minShowMs: Long = 2_500, private val keepMs: Long = 60_000) {
    private val segments = ArrayList<CaptionSegment>()

    @Synchronized fun add(list: List<CaptionSegment>) {
        list.filter { it.text.isNotBlank() }.forEach { s -> if (segments.none { it.startMs == s.startMs && it.text == s.text }) segments += s }
        segments.sortBy { it.startMs }
    }

    @Synchronized fun visibleAt(positionMs: Long, delayMs: Long = 0): List<String> {
        val t = positionMs - delayMs
        segments.removeAll { it.endMs < t - keepMs }
        return segments.filter { it.startMs <= t && t < maxOf(it.endMs, it.startMs + minShowMs) }.takeLast(maxLines).map { it.text.trim() }
    }

    @Synchronized fun clear() = segments.clear()

    companion object {
        /** Sentence-safe wrap for the overlay. */
        fun wrap(text: String, width: Int = 42): List<String> {
            val lines = ArrayList<String>()
            val sb = StringBuilder()
            for (word in text.split(Regex("\\s+"))) {
                if (sb.isNotEmpty() && sb.length + 1 + word.length > width) { lines += sb.toString(); sb.clear() }
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(word)
            }
            if (sb.isNotEmpty()) lines += sb.toString()
            return lines
        }
    }
}
