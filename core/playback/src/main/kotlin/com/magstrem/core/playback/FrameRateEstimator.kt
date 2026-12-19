package com.magstrem.core.playback

import kotlin.math.abs

/**
 * The frame rate of a stream that does not declare one (most live MPEG-TS channels), measured from the presentation
 * times of the frames as they are shown. Without it, "Match frame rate: Always" cannot move the TV to 50 Hz for a
 * 25 or 50 fps channel, and a 60 Hz screen shows uneven motion.
 *
 * The typical gap between frames (the mean of the middle half) is snapped to a broadcast or film rate; nothing is
 * reported while the gaps vary too much to name one (variable-rate video, or a stream still settling). Frames skipped
 * by the player only make a few gaps longer, which fall outside the middle half. Thread-safe: frames arrive on the
 * playback thread.
 */
class FrameRateEstimator(private val window: Int = 48) {
    private val gaps = LongArray(window)
    private var count = 0
    private var next = 0
    private var lastUs = Long.MIN_VALUE

    /** Adds a frame's presentation time; returns the rate once it can be named (the same value until it changes). */
    @Synchronized
    fun onFrame(presentationTimeUs: Long): Float? {
        val previous = lastUs
        lastUs = presentationTimeUs
        if (previous == Long.MIN_VALUE) return null
        val gap = presentationTimeUs - previous
        // A seek, a discontinuity or a stall: start again rather than mix two streams' timings.
        if (gap <= 0 || gap > MAX_GAP_US) { count = 0; next = 0; return null }
        gaps[next] = gap
        next = (next + 1) % window
        if (count < window) count++
        return estimate()
    }

    @Synchronized
    fun reset() { count = 0; next = 0; lastUs = Long.MIN_VALUE }

    private fun estimate(): Float? {
        if (count < MIN_FRAMES) return null
        val sorted = gaps.copyOf(count).also { it.sort() }
        // The middle half's mean: skipped frames (long gaps) fall outside it, and timing jitter averages out.
        val typical = sorted.copyOfRange(count / 4, count - count / 4).average()
        // Steady: most gaps within 10% of it.
        val steady = sorted.count { abs(it - typical) <= typical * 0.10 }
        if (steady < count * 0.8) return null
        return snap(1_000_000.0 / typical)
    }

    companion object {
        const val MIN_FRAMES = 24
        private const val MAX_GAP_US = 250_000L

        /** Broadcast and film rates, exactly as displays report them. */
        val STANDARD = floatArrayOf(24000f / 1001f, 24f, 25f, 30000f / 1001f, 30f, 48f, 50f, 60000f / 1001f, 60f, 100f, 120000f / 1001f, 120f)

        /** The standard rate within 1.5% of [fps], or null when none is that close. */
        fun snap(fps: Double): Float? = STANDARD.minByOrNull { abs(it - fps) }?.takeIf { abs(it - fps) / it <= 0.015 }
    }
}

/** The stats panel's motion line: the video's frame rate against the TV's refresh rate, and when that judders. */
object MotionLine {
    /** "50 fps (measured)  TV at 60 Hz", or null when the frame rate is not known yet. */
    fun value(fps: Float?, measured: Boolean, refreshHz: Float?): String? {
        if (fps == null || fps <= 0f) return null
        val rate = rate(fps) + " fps" + if (measured) " (measured)" else ""
        return if (refreshHz == null || refreshHz <= 1f) rate else "$rate\u2003TV at ${rate(refreshHz)} Hz"
    }

    /** A note when the TV's rate is not a whole multiple of the video's (uneven motion), else null. */
    fun note(fps: Float?, refreshHz: Float?): String? {
        if (fps == null || fps < 10f || refreshHz == null || refreshHz <= 1f) return null
        // 59.94 on a 60 Hz screen (a repeated frame every 17 s) is not worth a note: only a real cadence mismatch is.
        val ratio = refreshHz / fps
        val k = Math.round(ratio)
        if (k >= 1 && kotlin.math.abs(ratio - k) / k < 0.002f) return null
        return "The TV's rate is not a multiple of the video's, so motion can look uneven. " +
            "Settings → Audio, video & codecs → Match refresh rate to video: Always."
    }

    /** 25 → "25", 29.97 → "29.97", 59.94 → "59.94". */
    private fun rate(v: Float): String =
        if (kotlin.math.abs(v - Math.round(v)) < 0.01f) Math.round(v).toString() else String.format(java.util.Locale.ROOT, "%.2f", v)
}
