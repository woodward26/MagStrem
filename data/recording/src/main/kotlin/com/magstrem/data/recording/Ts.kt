package com.magstrem.data.recording

/** MPEG-TS PES helpers shared by the segmenter and the ad break scanner. */
internal object Ts {
    private const val PACKET = 188

    /** PTS (90 kHz) from a PES header at [start] of packet [p], or -1. */
    fun pesPts(p: ByteArray, start: Int): Long {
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

    /** An IDR/IRAP picture (or the parameter sets that open one) at the start of the PES payload. */
    fun isKeyframeNal(p: ByteArray, start: Int, hevc: Boolean): Boolean {
        if (start + 9 > PACKET) return false
        var i = start + 9 + (p[start + 8].toInt() and 0xFF)
        while (i + 3 < PACKET) {
            if (p[i].toInt() == 0 && p[i + 1].toInt() == 0 && p[i + 2].toInt() == 1) {
                val h = p[i + 3].toInt() and 0xFF
                if (hevc) {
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
}
