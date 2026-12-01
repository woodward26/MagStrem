package com.magstrem.data.recording

/** What one pass over a recording saw: the channel's ad cues and every keyframe with its coded size. */
class TsBreakSignals(
    val cues: List<Cue>,
    val keyframes: List<Keyframe>,
    val durationMs: Long,
    /** How far the first sound sample is from the first picture (ms; negative when the sound starts first). */
    val audioOffsetMs: Long,
) {
    /** An SCTE-35 cue: [out] of the programme into a break (with its length when given), or back in. */
    data class Cue(val ms: Long, val out: Boolean, val durationMs: Long?)
    data class Keyframe(val ms: Long, val bytes: Int)

    /**
     * Keyframes far smaller than this recording's usual one: a flat picture, nearly always black. Needs enough
     * keyframes to know what usual is.
     */
    fun darkMs(): List<Long> {
        if (keyframes.size < MIN_KEYFRAMES) return emptyList()
        val sizes = keyframes.map { it.bytes }.sorted()
        val median = sizes[sizes.size / 2]
        val limit = median * DARK_FRACTION
        return keyframes.filter { it.bytes < limit }.map { it.ms }
    }

    private companion object {
        const val MIN_KEYFRAMES = 20
        const val DARK_FRACTION = 0.12
    }
}

/**
 * One streaming pass over an MPEG-TS recording (pure Kotlin, no decoding) collecting what [AdBreakFinder] needs:
 *
 * - SCTE-35 cues (stream type 0x86): `splice_insert` out/in, and `time_signal` segmentation descriptors for
 *   provider/distributor ads, breaks and placement opportunities. Sections that span packets or are encrypted
 *   are skipped. Many channels strip these before they reach an IPTV panel.
 * - Each video keyframe's coded size, without runs of 0xFF (constant-bitrate filler), from which black frames
 *   stand out. A black frame that is not a keyframe is not seen; most encoders start a new picture group on a
 *   cut to black.
 *
 * Times are ms from the first video PTS (33-bit wrap handled), which is where players put position 0.
 */
class TsBreakScanner {
    private val packet = ByteArray(PACKET)
    private var fill = 0

    private var pmtPid = -1
    private var videoPid = -1
    private var hevc = false
    private var audioPid = -1
    private val cuePids = HashSet<Int>()

    private var firstVideoPts = -1L
    private var lastVideoPts = -1L
    private var firstAudioPts = -1L

    private var pesPts = -1L
    private var pesKey = false
    private var pesBytes = 0
    private var ffRun = 0

    private class RawCue(val pts: Long, val out: Boolean, val durationMs: Long?)
    private val rawCues = ArrayList<RawCue>()
    private val keyframes = ArrayList<Pair<Long, Int>>()

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        var i = offset
        val end = offset + length
        while (i < end) {
            if (fill == 0 && data[i] != SYNC) { i++; continue }
            val n = minOf(PACKET - fill, end - i)
            System.arraycopy(data, i, packet, fill, n)
            fill += n
            i += n
            if (fill == PACKET) { handle(packet); fill = 0 }
        }
    }

    fun finish(): TsBreakSignals {
        flushPes()
        val first = firstVideoPts
        if (first < 0) return TsBreakSignals(emptyList(), emptyList(), 0, 0)
        fun ms(pts: Long): Long {
            val d = (pts - first) and PTS_MASK
            return if (d > HALF_RANGE) 0 else d / 90 // a time before the first picture counts as the start
        }
        val audioOffset = if (firstAudioPts < 0) 0 else {
            val d = (firstAudioPts - first) and PTS_MASK
            if (d > HALF_RANGE) -((PTS_MASK + 1 - d) / 90) else d / 90
        }
        return TsBreakSignals(
            cues = rawCues.map { TsBreakSignals.Cue(ms(it.pts), it.out, it.durationMs) },
            keyframes = keyframes.map { TsBreakSignals.Keyframe(ms(it.first), it.second) },
            durationMs = if (lastVideoPts < 0) 0 else ms(lastVideoPts),
            audioOffsetMs = audioOffset,
        )
    }

    private fun handle(p: ByteArray) {
        val pid = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)
        val pusi = p[1].toInt() and 0x40 != 0
        val afc = (p[3].toInt() shr 4) and 0x03
        if (afc == 0 || afc == 2) return // no payload
        val hasAf = afc == 3
        val afLen = if (hasAf) p[4].toInt() and 0xFF else 0
        val rai = hasAf && afLen > 0 && (p[5].toInt() and 0x40) != 0
        val start = 4 + if (hasAf) 1 + afLen else 0
        if (start >= PACKET) return
        when {
            pid == 0 && pusi -> parsePat(p, start)
            pid == pmtPid && pusi -> parsePmt(p, start)
            pid in cuePids && pusi -> parseCue(p, start)
            pid == videoPid -> video(p, start, pusi, rai)
            pid == audioPid && pusi && firstAudioPts < 0 -> firstAudioPts = Ts.pesPts(p, start)
        }
    }

    private fun video(p: ByteArray, start: Int, pusi: Boolean, rai: Boolean) {
        var from = start
        if (pusi) {
            flushPes()
            val pts = Ts.pesPts(p, start)
            if (pts < 0) { pesPts = -1; return }
            if (firstVideoPts < 0) firstVideoPts = pts
            lastVideoPts = pts
            pesPts = pts
            pesKey = rai || Ts.isKeyframeNal(p, start, hevc)
            pesBytes = 0
            ffRun = 0
            if (start + 9 > PACKET) return
            from = start + 9 + (p[start + 8].toInt() and 0xFF)
        }
        if (pesPts < 0 || !pesKey) return
        for (k in from until PACKET) {
            if (p[k] == FF) {
                ffRun++
                if (ffRun == FILLER_RUN) pesBytes -= FILLER_RUN - 1 else if (ffRun < FILLER_RUN) pesBytes++
            } else { ffRun = 0; pesBytes++ }
        }
    }

    private fun flushPes() {
        if (pesPts >= 0 && pesKey && pesBytes > 0) keyframes += pesPts to pesBytes
        pesPts = -1
        pesKey = false
    }

    private fun parsePat(p: ByteArray, start: Int) {
        val s = start + 1 + (p[start].toInt() and 0xFF)
        if (s + 8 >= PACKET || p[s].toInt() != 0x00) return
        val len = ((p[s + 1].toInt() and 0x0F) shl 8) or (p[s + 2].toInt() and 0xFF)
        var i = s + 8
        val end = minOf(s + 3 + len - 4, PACKET)
        while (i + 4 <= end) {
            val program = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
            if (program != 0) { pmtPid = ((p[i + 2].toInt() and 0x1F) shl 8) or (p[i + 3].toInt() and 0xFF); return }
            i += 4
        }
    }

    private fun parsePmt(p: ByteArray, start: Int) {
        val s = start + 1 + (p[start].toInt() and 0xFF)
        if (s + 12 >= PACKET || p[s].toInt() != 0x02) return
        val len = ((p[s + 1].toInt() and 0x0F) shl 8) or (p[s + 2].toInt() and 0xFF)
        val infoLen = ((p[s + 10].toInt() and 0x0F) shl 8) or (p[s + 11].toInt() and 0xFF)
        var i = s + 12 + infoLen
        val end = minOf(s + 3 + len - 4, PACKET)
        while (i + 5 <= end) {
            val type = p[i].toInt() and 0xFF
            val pid = ((p[i + 1].toInt() and 0x1F) shl 8) or (p[i + 2].toInt() and 0xFF)
            val esLen = ((p[i + 3].toInt() and 0x0F) shl 8) or (p[i + 4].toInt() and 0xFF)
            when (type) {
                0x1B, 0x02, 0x01, 0x10 -> if (videoPid < 0) { videoPid = pid; hevc = false }
                0x24 -> if (videoPid < 0) { videoPid = pid; hevc = true }
                0x0F, 0x03, 0x04, 0x11, 0x81, 0x87 -> if (audioPid < 0) audioPid = pid
                0x86 -> cuePids += pid
            }
            i += 5 + esLen
        }
    }

    /** One SCTE-35 splice_info_section that fits in this packet. */
    private fun parseCue(p: ByteArray, start: Int) {
        val s = start + 1 + (p[start].toInt() and 0xFF)
        if (s + 14 > PACKET || (p[s].toInt() and 0xFF) != 0xFC) return
        val len = ((p[s + 1].toInt() and 0x0F) shl 8) or (p[s + 2].toInt() and 0xFF)
        if (s + 3 + len > PACKET) return // spans packets
        if (p[s + 4].toInt() and 0x80 != 0) return // encrypted
        val adjust = ((p[s + 4].toLong() and 0x01) shl 32) or u32(p, s + 5)
        val cmdLen = ((p[s + 11].toInt() and 0x0F) shl 8) or (p[s + 12].toInt() and 0xFF)
        val cmd = p[s + 13].toInt() and 0xFF
        val c = s + 14
        val end = s + 3 + len
        when (cmd) {
            0x05 -> spliceInsert(p, c, end, adjust)
            0x06 -> {
                val time = spliceTime(p, c, end) ?: return
                val at = if (time.first >= 0) (time.first + adjust) and PTS_MASK else lastVideoPts
                if (at < 0 || cmdLen == 0xFFF) return
                segmentation(p, c + cmdLen, end, at)
            }
        }
    }

    private fun spliceInsert(p: ByteArray, c: Int, end: Int, adjust: Long) {
        if (c + 6 > end) return
        if (p[c + 4].toInt() and 0x80 != 0) return // cancelled
        val f = p[c + 5].toInt() and 0xFF
        val out = f and 0x80 != 0
        val program = f and 0x40 != 0
        val hasDuration = f and 0x20 != 0
        val immediate = f and 0x10 != 0
        if (!program) return // component splices: not used for ads on the channels this reads
        var i = c + 6
        var pts = -1L
        if (!immediate) {
            val t = spliceTime(p, i, end) ?: return
            pts = t.first; i += t.second
        }
        val duration = if (hasDuration && i + 5 <= end) (((p[i].toLong() and 0x01) shl 32) or u32(p, i + 1)) / 90 else null
        val at = if (pts >= 0) (pts + adjust) and PTS_MASK else lastVideoPts
        if (at < 0) return
        rawCues += RawCue(at, out, duration?.takeIf { out && it > 0 })
    }

    /** splice_time(): (pts or -1, bytes used), or null when it runs past [end]. */
    private fun spliceTime(p: ByteArray, i: Int, end: Int): Pair<Long, Int>? {
        if (i >= end) return null
        if (p[i].toInt() and 0x80 == 0) return -1L to 1
        if (i + 5 > end) return null
        return (((p[i].toLong() and 0x01) shl 32) or u32(p, i + 1)) to 5
    }

    private fun segmentation(p: ByteArray, loopAt: Int, end: Int, at: Long) {
        if (loopAt + 2 > end) return
        val loopLen = ((p[loopAt].toInt() and 0xFF) shl 8) or (p[loopAt + 1].toInt() and 0xFF)
        var d = loopAt + 2
        val loopEnd = minOf(d + loopLen, end)
        while (d + 2 <= loopEnd) {
            val tag = p[d].toInt() and 0xFF
            val dLen = p[d + 1].toInt() and 0xFF
            val body = d + 2
            val next = body + dLen
            if (next > loopEnd) return
            if (tag == 0x02 && dLen >= 9 && u32(p, body) == CUEI) segmentationDescriptor(p, body + 4, next, at)
            d = next
        }
    }

    private fun segmentationDescriptor(p: ByteArray, b: Int, end: Int, at: Long) {
        if (b + 5 > end || p[b + 4].toInt() and 0x80 != 0) return // cancelled
        val f = p[b + 5].toInt() and 0xFF
        if (f and 0x80 == 0) return // component segmentation
        var i = b + 6
        var duration: Long? = null
        if (f and 0x40 != 0) {
            if (i + 5 > end) return
            duration = (((p[i].toLong() and 0xFF) shl 32) or u32(p, i + 1)) / 90
            i += 5
        }
        if (i + 2 > end) return
        val upidLen = p[i + 1].toInt() and 0xFF
        i += 2 + upidLen
        if (i >= end) return
        when (p[i].toInt() and 0xFF) {
            0x22, 0x30, 0x32, 0x34, 0x36 -> rawCues += RawCue(at, true, duration?.takeIf { it > 0 })
            0x23, 0x31, 0x33, 0x35, 0x37 -> rawCues += RawCue(at, false, null)
        }
    }

    private fun u32(p: ByteArray, i: Int): Long =
        ((p[i].toLong() and 0xFF) shl 24) or ((p[i + 1].toLong() and 0xFF) shl 16) or ((p[i + 2].toLong() and 0xFF) shl 8) or (p[i + 3].toLong() and 0xFF)

    private companion object {
        const val PACKET = 188
        const val SYNC: Byte = 0x47
        const val FF: Byte = -1
        const val FILLER_RUN = 8
        const val PTS_MASK = (1L shl 33) - 1
        const val HALF_RANGE = 1L shl 32
        const val CUEI = 0x43554549L
    }
}
