package com.magstrem.core.playback

/** One timed subtitle line. Times in ms from the start of the video. */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * SubRip (.srt) and WebVTT (.vtt) parsing. Tolerant of what real files contain: BOMs, CRLF, missing
 * cue numbers, "," or "." millisecond separators, hour-less VTT timestamps and VTT cue settings.
 */
object SubtitleParser {
    private val timing = Regex("""^\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})""")
    private val tags = Regex("""<[^>]+>|\{\\[^}]*}""")

    fun parse(raw: String): List<SubtitleCue> {
        val lines = raw.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = ArrayList<SubtitleCue>()
        var i = 0
        while (i < lines.size) {
            val m = timing.find(lines[i])
            if (m == null) { i++; continue }
            val start = time(m.groupValues[1])
            val end = time(m.groupValues[2])
            i++
            val text = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank()) {
                if (timing.containsMatchIn(lines[i])) break
                if (text.isNotEmpty()) text.append('\n')
                text.append(lines[i].replace(tags, "").trim())
                i++
            }
            if (end > start && text.isNotBlank()) cues += SubtitleCue(start, end, text.toString().trim())
        }
        return cues.sortedBy { it.startMs }
    }

    internal fun time(s: String): Long {
        val parts = s.replace(',', '.').split(':')
        val (sec, ms) = parts.last().split('.').let { it[0].toLong() to it[1].padEnd(3, '0').take(3).toLong() }
        val min = parts[parts.size - 2].toLong()
        val hours = if (parts.size == 3) parts[0].toLong() else 0
        return ((hours * 60 + min) * 60 + sec) * 1000 + ms
    }
}

object SubtitleWriter {
    /** WebVTT with every cue moved by [offsetMs] (positive = later). Cues pushed before 0 are dropped. */
    fun webVtt(cues: List<SubtitleCue>, offsetMs: Long = 0): String = buildString {
        append("WEBVTT\n\n")
        for (c in cues) {
            val start = c.startMs + offsetMs
            val end = c.endMs + offsetMs
            if (end <= 0) continue
            append(stamp(start.coerceAtLeast(0))).append(" --> ").append(stamp(end)).append('\n')
            append(c.text).append("\n\n")
        }
    }

    private fun stamp(ms: Long) = "%02d:%02d:%02d.%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}

/**
 * Subtitle timing correction.
 *
 * [autoOffset] ("AutoSync") aligns a subtitle file against a reference timeline that is known to be in
 * sync (e.g. the embedded track the server can export as text). Every pair of cue starts within
 * [maxOffsetMs] votes for its difference; the best-supported offset wins and is refined to the median of
 * its supporters. It needs no audio analysis, so it runs instantly and never sends audio anywhere.
 *
 * [byEar] is the manual alternative: the viewer marks when a line was heard and when its subtitle appeared.
 */
object SubtitleSync {
    data class Result(val offsetMs: Long, val matchedCues: Int, val confidence: Double)

    fun autoOffset(reference: List<SubtitleCue>, target: List<SubtitleCue>, maxOffsetMs: Long = 120_000, bucketMs: Long = 100): Result? {
        if (reference.size < MIN_CUES || target.size < MIN_CUES) return null
        val refStarts = reference.map { it.startMs }.sorted().toLongArray()
        val votes = HashMap<Long, Int>()
        for (c in target) {
            var lo = lowerBound(refStarts, c.startMs - maxOffsetMs)
            while (lo < refStarts.size && refStarts[lo] <= c.startMs + maxOffsetMs) {
                val bucket = Math.floorDiv(refStarts[lo] - c.startMs, bucketMs)
                votes[bucket] = (votes[bucket] ?: 0) + 1
                lo++
            }
        }
        // Score a bucket with its neighbours so an offset that falls on a bucket edge is not split.
        val best = votes.keys.maxByOrNull { b -> (votes[b] ?: 0) * 2 + (votes[b - 1] ?: 0) + (votes[b + 1] ?: 0) } ?: return null
        val window = (best - 1) * bucketMs..(best + 2) * bucketMs
        val supporters = ArrayList<Long>()
        val toleranceMs = 400L
        for (c in target) {
            val i = lowerBound(refStarts, c.startMs + window.first)
            if (i < refStarts.size && refStarts[i] - c.startMs <= window.last) supporters += refStarts[i] - c.startMs
        }
        if (supporters.size < MIN_CUES) return null
        supporters.sort()
        val offset = supporters[supporters.size / 2]
        val matched = target.count { c ->
            val i = lowerBound(refStarts, c.startMs + offset - toleranceMs)
            i < refStarts.size && kotlin.math.abs(refStarts[i] - (c.startMs + offset)) <= toleranceMs
        }
        val confidence = matched.toDouble() / minOf(reference.size, target.size)
        return if (confidence < MIN_CONFIDENCE) null else Result(offset, matched, confidence)
    }

    /** Offset to apply to the subtitles: heard at 10.0 s, shown at 12.5 s → −2500 ms (show earlier). */
    fun byEar(heardAtMs: Long, sawAtMs: Long): Long = heardAtMs - sawAtMs

    private fun lowerBound(a: LongArray, v: Long): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (a[mid] < v) lo = mid + 1 else hi = mid }
        return lo
    }

    private const val MIN_CUES = 8
    private const val MIN_CONFIDENCE = 0.35
}
