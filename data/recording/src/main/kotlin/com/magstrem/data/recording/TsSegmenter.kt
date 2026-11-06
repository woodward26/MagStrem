package com.magstrem.data.recording

import java.io.ByteArrayOutputStream

/** One finished HLS segment: a self-contained MPEG-TS chunk that starts at a keyframe with PAT/PMT. */
class TsSegment(val sequence: Long, val durationMs: Long, val bytes: ByteArray, val startsAtKeyframe: Boolean)

/**
 * Streaming MPEG-TS → HLS segmenter (pure Kotlin, no Android).
 *
 * - Resynchronises on the 0x47 sync byte if the input is misaligned.
 * - Parses PAT/PMT to find the video (H.264/HEVC/MPEG-2) and audio PIDs.
 * - Detects keyframes from the adaptation-field random-access flag, or — for muxers that do not set it —
 *   from IDR/IRAP NAL units at the start of the PES payload.
 * - Cuts a segment at the first keyframe after [targetMs]; each segment is prefixed with the latest PAT
 *   and PMT so it decodes on its own. Duration comes from PES PTS (33-bit wrap-around handled).
 * - Audio-only streams are cut on audio PES boundaries by time.
 */
class TsSegmenter(private val targetMs: Long = 2_000, private val onSegment: (TsSegment) -> Unit) {
    private val packet = ByteArray(PACKET)
    private var fill = 0

    private var pmtPid = -1
    private var videoPid = -1
    private var videoIsHevc = false
    private var audioPid = -1
    private var patPacket: ByteArray? = null
    private var pmtPacket: ByteArray? = null

    private val current = ByteArrayOutputStream(1 shl 20)
    private var segStartPts = -1L
    private var segKeyframe = false
    private var lastPts = -1L
    private var sequence = 0L
    private var started = false
    private var videoPesWithoutKeyframe = 0

    var droppedBytes = 0L
        private set

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        var i = offset
        val end = offset + length
        while (i < end) {
            if (fill == 0 && data[i] != SYNC) { i++; droppedBytes++; continue } // resync
            val n = minOf(PACKET - fill, end - i)
            System.arraycopy(data, i, packet, fill, n)
            fill += n
            i += n
            if (fill == PACKET) {
                handle(packet.copyOf())
                fill = 0
            }
        }
    }

    /** Emits the final partial segment (end of recording). */
    fun finish() {
        if (current.size() > 0 && segStartPts >= 0 && lastPts >= 0) emit(ptsDiffMs(segStartPts, lastPts).coerceAtLeast(1))
    }

    private fun handle(p: ByteArray) {
        val pid = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)
        val pusi = p[1].toInt() and 0x40 != 0
        val afc = (p[3].toInt() shr 4) and 0x03
        val hasAf = afc == 2 || afc == 3
        val hasPayload = afc == 1 || afc == 3
        val afLen = if (hasAf) p[4].toInt() and 0xFF else 0
        val rai = hasAf && afLen > 0 && (p[5].toInt() and 0x40) != 0
        val payloadStart = 4 + if (hasAf) 1 + afLen else 0

        when {
            pid == 0 && pusi && hasPayload -> { parsePat(p, payloadStart); patPacket = p }
            pid == pmtPid && pusi && hasPayload -> { parsePmt(p, payloadStart); pmtPacket = p }
        }

        val isVideo = pid == videoPid
        val cutPid = if (videoPid >= 0) videoPid else audioPid
        if (pid == cutPid && pusi && hasPayload && payloadStart < PACKET) {
            val pts = pesPts(p, payloadStart)
            if (pts >= 0) {
                val keyframe = !isVideo || rai || isKeyframeNal(p, payloadStart)
                if (isVideo && !keyframe) videoPesWithoutKeyframe++ else if (keyframe) videoPesWithoutKeyframe = 0
                // Streams that never signal keyframes must still be segmented (decoders recover at the next GOP).
                val forced = isVideo && videoPesWithoutKeyframe > FORCE_CUT_AFTER_PES
                if (!started) {
                    if (keyframe || forced) startSegment(pts, keyframe)
                } else if ((keyframe || forced) && ptsDiffMs(segStartPts, pts) >= targetMs) {
                    emit(ptsDiffMs(segStartPts, pts))
                    startSegment(pts, keyframe)
                    if (forced) videoPesWithoutKeyframe = 0
                }
                lastPts = pts
            }
        }
        if (started) current.write(p)
    }

    private fun startSegment(pts: Long, keyframe: Boolean) {
        started = true
        segStartPts = pts
        segKeyframe = keyframe
        patPacket?.let { current.write(it) }
        pmtPacket?.let { current.write(it) }
    }

    private fun emit(durationMs: Long) {
        onSegment(TsSegment(sequence++, durationMs, current.toByteArray(), segKeyframe))
        current.reset()
    }

    private fun parsePat(p: ByteArray, start: Int) {
        val ptr = p[start].toInt() and 0xFF
        val s = start + 1 + ptr
        if (s + 8 >= PACKET || p[s].toInt() != 0x00) return
        val sectionLength = ((p[s + 1].toInt() and 0x0F) shl 8) or (p[s + 2].toInt() and 0xFF)
        var i = s + 8
        val end = minOf(s + 3 + sectionLength - 4, PACKET)
        while (i + 4 <= end) {
            val program = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
            val pid = ((p[i + 2].toInt() and 0x1F) shl 8) or (p[i + 3].toInt() and 0xFF)
            if (program != 0) { pmtPid = pid; return }
            i += 4
        }
    }

    private fun parsePmt(p: ByteArray, start: Int) {
        val ptr = p[start].toInt() and 0xFF
        val s = start + 1 + ptr
        if (s + 12 >= PACKET || p[s].toInt() != 0x02) return
        val sectionLength = ((p[s + 1].toInt() and 0x0F) shl 8) or (p[s + 2].toInt() and 0xFF)
        val infoLen = ((p[s + 10].toInt() and 0x0F) shl 8) or (p[s + 11].toInt() and 0xFF)
        var i = s + 12 + infoLen
        val end = minOf(s + 3 + sectionLength - 4, PACKET)
        while (i + 5 <= end) {
            val type = p[i].toInt() and 0xFF
            val pid = ((p[i + 1].toInt() and 0x1F) shl 8) or (p[i + 2].toInt() and 0xFF)
            val esLen = ((p[i + 3].toInt() and 0x0F) shl 8) or (p[i + 4].toInt() and 0xFF)
            when (type) {
                0x1B, 0x02, 0x01, 0x10 -> if (videoPid < 0) { videoPid = pid; videoIsHevc = false }
                0x24 -> if (videoPid < 0) { videoPid = pid; videoIsHevc = true }
                0x0F, 0x03, 0x04, 0x11, 0x81, 0x87 -> if (audioPid < 0) audioPid = pid
            }
            i += 5 + esLen
        }
    }

    /** PTS (90 kHz) from a PES header at [start], or -1. */
    private fun pesPts(p: ByteArray, start: Int): Long {
        if (start + 14 > PACKET) return -1
        if (p[start].toInt() != 0 || p[start + 1].toInt() != 0 || p[start + 2].toInt() != 1) return -1
        val flags = (p[start + 7].toInt() and 0xFF) shr 6
        if (flags and 0x02 == 0) return -1
        val b = start + 9
        return (((p[b].toLong() shr 1) and 0x07) shl 30) or
            ((p[b + 1].toLong() and 0xFF) shl 22) or
            (((p[b + 2].toLong() and 0xFF) shr 1) shl 15) or
            ((p[b + 3].toLong() and 0xFF) shl 7) or
            ((p[b + 4].toLong() and 0xFF) shr 1)
    }

    private fun isKeyframeNal(p: ByteArray, start: Int): Boolean {
        if (start + 9 > PACKET) return false
        var i = start + 9 + (p[start + 8].toInt() and 0xFF)
        while (i + 3 < PACKET) {
            if (p[i].toInt() == 0 && p[i + 1].toInt() == 0 && p[i + 2].toInt() == 1) {
                val h = p[i + 3].toInt() and 0xFF
                if (videoIsHevc) {
                    val t = (h shr 1) and 0x3F
                    if (t in 16..21 || t == 32) return true
                } else {
                    val t = h and 0x1F
                    if (t == 5 || t == 7) return true
                }
                i += 3
            } else i++
        }
        return false
    }

    companion object {
        const val PACKET = 188
        const val SYNC: Byte = 0x47
        private const val FORCE_CUT_AFTER_PES = 250 // ~10 s at 25 fps without any detectable keyframe
        private const val PTS_MASK = (1L shl 33) - 1

        fun ptsDiffMs(from: Long, to: Long): Long = ((to - from) and PTS_MASK) / 90
    }
}
