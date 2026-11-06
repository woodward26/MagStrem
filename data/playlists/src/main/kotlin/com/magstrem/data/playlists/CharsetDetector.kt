package com.magstrem.data.playlists

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Picks a charset for a playlist from its first bytes.
 *
 * Order: BOM → strict UTF-8 validation of the sample → Windows-1252 (a superset of ISO-8859-1 for
 * printable text and the most common legacy encoding in IPTV lists). The decoder used afterwards
 * replaces malformed input instead of failing, so a bad byte deep in a 50 MB file costs one
 * replacement character, not the whole import.
 */
object CharsetDetector {
    data class Detection(val charset: Charset, val bomLength: Int)

    private val windows1252: Charset = Charset.forName("windows-1252")

    fun detect(sample: ByteArray, length: Int = sample.size): Detection {
        if (length >= 3 && sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte()) {
            return Detection(Charsets.UTF_8, 3)
        }
        if (length >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) return Detection(Charsets.UTF_16LE, 2)
        if (length >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()) return Detection(Charsets.UTF_16BE, 2)
        looksLikeUtf16WithoutBom(sample, length)?.let { return Detection(it, 0) }
        return if (isValidUtf8(sample, length)) Detection(Charsets.UTF_8, 0) else Detection(windows1252, 0)
    }

    private fun isValidUtf8(sample: ByteArray, length: Int): Boolean {
        // Do not judge a multi-byte sequence that was cut off by the end of the sample.
        var end = length
        var back = 0
        while (back < 3 && end - back - 1 >= 0) {
            val b = sample[end - back - 1].toInt() and 0xFF
            if (b and 0xC0 == 0x80) { back++; continue }
            if (b >= 0xC0) end -= back + 1
            break
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(sample, 0, end.coerceAtLeast(0)))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    private fun looksLikeUtf16WithoutBom(sample: ByteArray, length: Int): Charset? {
        if (length < 8) return null
        val n = minOf(length, 512) and 1.inv()
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until n) if (sample[i].toInt() == 0) if (i % 2 == 0) evenZeros++ else oddZeros++
        val half = n / 2
        return when {
            oddZeros > half * 0.6 && evenZeros < half * 0.1 -> Charsets.UTF_16LE
            evenZeros > half * 0.6 && oddZeros < half * 0.1 -> Charsets.UTF_16BE
            else -> null
        }
    }
}
