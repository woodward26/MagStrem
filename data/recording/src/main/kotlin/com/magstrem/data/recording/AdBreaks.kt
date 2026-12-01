package com.magstrem.data.recording

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** A stretch of a recording that looks like an ad break, in ms from the start of the file. */
data class AdBreak(val startMs: Long, val endMs: Long)

/** How a recording's breaks were found. Only [CUES] is exact; the others are a guess from the picture and sound. */
enum class AdBreakSource(val label: String) {
    CUES("the channel's own ad markers"),
    PICTURE_AND_SOUND("black frames with silence"),
    PICTURE("black frames"),
}

/** The result of looking a recording over; [source] is null when nothing was found. */
data class AdBreakScan(val source: AdBreakSource?, val breaks: List<AdBreak>) {
    companion object {
        val NONE = AdBreakScan(null, emptyList())
    }
}

/**
 * Turns what a scan saw into ad breaks.
 *
 * Without the channel's own markers, a break is guessed the way commercial detectors do it: ads are separated by a
 * moment of black picture (with silence, when the sound could be checked), and ad spots run whole multiples of
 * 5 seconds (10, 15, 20, 30, 60 s…). Two or more such spots in a row, 20 s to 10 min in all, make a break. A
 * programme cut that happens to look the same is possible; that is why skipping by itself is off unless chosen.
 */
object AdBreakFinder {
    private const val MERGE_MS = 2_000L
    private const val SILENCE_SLACK_MS = 1_000L
    private const val SPOT_MIN_MS = 5_000L
    private const val SPOT_MAX_MS = 125_000L
    private const val SPOT_STEP_MS = 5_000L
    private const val SPOT_SLACK_MS = 700L
    private const val BREAK_MIN_MS = 20_000L
    private const val BREAK_MAX_MS = 600_000L

    /** Breaks between [dark] moments (ms) that line up with [silent] spans; null [silent]: the sound was not checked. */
    fun fromSignals(dark: List<Long>, silent: List<LongRange>?): AdBreakScan {
        val boundaries = dark.sorted()
            .filter { d -> silent == null || silent.any { d >= it.first - SILENCE_SLACK_MS && d <= it.last + SILENCE_SLACK_MS } }
            .fold(ArrayList<Long>()) { acc, d -> if (acc.isEmpty() || d - acc.last() > MERGE_MS) acc += d; acc }
        val breaks = fromBoundaries(boundaries)
        if (breaks.isEmpty()) return AdBreakScan.NONE
        return AdBreakScan(if (silent == null) AdBreakSource.PICTURE else AdBreakSource.PICTURE_AND_SOUND, breaks)
    }

    internal fun fromBoundaries(b: List<Long>): List<AdBreak> {
        val out = ArrayList<AdBreak>()
        var i = 0
        while (i < b.size - 1) {
            var j = i
            while (j < b.size - 1 && isSpot(b[j + 1] - b[j])) j++
            val spots = j - i
            val length = b[j] - b[i]
            if (spots >= 2 && length in BREAK_MIN_MS..BREAK_MAX_MS) out += AdBreak(b[i], b[j])
            i = if (j > i) j else i + 1
        }
        return out
    }

    internal fun isSpot(ms: Long): Boolean {
        if (ms !in SPOT_MIN_MS..SPOT_MAX_MS) return false
        val nearest = (ms.toDouble() / SPOT_STEP_MS).roundToLong() * SPOT_STEP_MS
        return abs(ms - nearest) <= SPOT_SLACK_MS
    }

    /** Ad cues paired into breaks: an out with a duration, or an out closed by the next in. Repeats are merged. */
    fun fromCues(cues: List<TsBreakSignals.Cue>, durationMs: Long): AdBreakScan {
        val raw = ArrayList<AdBreak>()
        var open: Long? = null
        for (c in cues.sortedBy { it.ms }) {
            if (c.out) {
                if (c.durationMs != null) { raw += AdBreak(c.ms, c.ms + c.durationMs); open = null }
                else if (open == null) open = c.ms
            } else open?.let { raw += AdBreak(it, c.ms); open = null }
        }
        open?.let { if (durationMs > it) raw += AdBreak(it, durationMs) }
        val merged = ArrayList<AdBreak>()
        for (b in raw.sortedBy { it.startMs }) {
            val last = merged.lastOrNull()
            if (last != null && b.startMs <= last.endMs + 1_000) merged[merged.size - 1] = last.copy(endMs = maxOf(last.endMs, b.endMs))
            else merged += b
        }
        val kept = merged.filter { it.endMs - it.startMs in SPOT_MIN_MS..BREAK_MAX_MS * 2 }
        return if (kept.isEmpty()) AdBreakScan.NONE else AdBreakScan(AdBreakSource.CUES, kept)
    }

    /** The file kept next to a recording, so it is looked over once. */
    fun sidecarPath(recordingPath: String) = "$recordingPath.breaks"

    fun encode(scan: AdBreakScan): String = buildString {
        append("magstrem-adbreaks 1\n")
        append("source ").append(scan.source?.name ?: "NONE").append('\n')
        scan.breaks.forEach { append(it.startMs).append(' ').append(it.endMs).append('\n') }
    }

    /** Null when the text is not a breaks file this version wrote. */
    fun decode(text: String): AdBreakScan? {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.firstOrNull() != "magstrem-adbreaks 1") return null
        val src = lines.getOrNull(1)?.removePrefix("source ")?.trim() ?: return null
        val source = if (src == "NONE") null else AdBreakSource.entries.firstOrNull { it.name == src } ?: return null
        val breaks = lines.drop(2).map { l ->
            val p = l.trim().split(' ')
            val s = p.getOrNull(0)?.toLongOrNull() ?: return null
            val e = p.getOrNull(1)?.toLongOrNull() ?: return null
            if (e <= s) return null
            AdBreak(s, e)
        }
        return AdBreakScan(source, breaks)
    }
}

/**
 * Quiet stretches in decoded sound, in ms. Fed 16-bit or float PCM in arrival order; a stretch is 20 ms windows
 * whose level stays under [thresholdDb] (dBFS) for at least [minMs].
 */
class SilenceSpans(private val thresholdDb: Double = -50.0, private val minMs: Long = 150) {
    private val spans = ArrayList<LongRange>()
    private var runStart = -1L
    private var runEnd = -1L

    /** Interleaved samples scaled to -1..1, starting at [startMs]. */
    fun feed(startMs: Long, samples: FloatArray, count: Int, channels: Int, sampleRate: Int) =
        windows(startMs, count, channels, sampleRate) { from, to -> var s = 0.0; for (k in from until to) s += samples[k] * samples[k]; s }

    /** Interleaved 16-bit samples, starting at [startMs]. */
    fun feed(startMs: Long, samples: ShortArray, count: Int, channels: Int, sampleRate: Int) =
        windows(startMs, count, channels, sampleRate) { from, to ->
            var s = 0.0
            for (k in from until to) { val v = samples[k] / 32768.0; s += v * v }
            s
        }

    private inline fun windows(startMs: Long, count: Int, channels: Int, sampleRate: Int, sumOfSquares: (Int, Int) -> Double) {
        if (channels <= 0 || sampleRate <= 0) return
        if (runStart >= 0 && startMs - runEnd > GAP_MS) close()
        val window = (sampleRate * WINDOW_MS / 1000).toInt().coerceAtLeast(1) * channels
        var i = 0
        while (i < count) {
            val n = minOf(window, count - i)
            val rms = sqrt(sumOfSquares(i, i + n) / n)
            val db = if (rms <= 0.0) -120.0 else 20 * log10(rms)
            val at = startMs + (i / channels) * 1000L / sampleRate
            val end = at + (n / channels) * 1000L / sampleRate
            if (db < thresholdDb) { if (runStart < 0) runStart = at; runEnd = end } else close()
            i += n
        }
    }

    fun finish(): List<LongRange> { close(); return spans.toList() }

    private fun close() {
        if (runStart >= 0 && runEnd - runStart >= minMs) spans += runStart..runEnd
        runStart = -1; runEnd = -1
    }

    private companion object {
        const val WINDOW_MS = 20L
        const val GAP_MS = 200L
    }
}
