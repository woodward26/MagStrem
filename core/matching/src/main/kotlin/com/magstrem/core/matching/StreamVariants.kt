package com.magstrem.core.matching

import com.magstrem.core.model.StreamQuality
import com.magstrem.core.model.VariantTraits
import java.text.Normalizer

/**
 * Detects alternative encodings of the same logical channel
 * ("Sports Network HD" / "FHD" / "4K" / "HEVC" / "Backup") so they can be grouped.
 */
object StreamVariants {
    private val separators = Regex("""[^\p{L}\p{N}+]+""")
    private val fps = Regex("""^(\d{2,3})fps$""")

    fun traits(rawName: String): VariantTraits {
        val tokens = Normalizer.normalize(rawName, Normalizer.Form.NFKD)
            .lowercase()
            .split(separators)
            .filter { it.isNotEmpty() }
            .toSet()
        val quality = when {
            tokens.any { it in setOf("4k", "uhd", "2160p", "8k") } -> StreamQuality.UHD
            tokens.any { it in setOf("fhd", "fullhd", "1080p", "1080i") } -> StreamQuality.FHD
            tokens.any { it in setOf("hd", "720p") } -> StreamQuality.HD
            tokens.any { it in setOf("sd", "576p", "576i", "480p") } -> StreamQuality.SD
            else -> StreamQuality.UNKNOWN
        }
        return VariantTraits(
            quality = quality,
            isHevc = tokens.any { it in setOf("hevc", "h265", "x265") },
            isBackup = tokens.any { it in setOf("backup", "bk", "alt", "alternative") },
            frameRate = tokens.firstNotNullOfOrNull { fps.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() },
            timeshiftHours = NameNormalizer.normalize(rawName).timeshiftHours,
        )
    }

    /**
     * Grouping key: two channels with the same key are variants of one logical channel.
     * Country and timeshift are part of the key so "UK: X" ≠ "US: X" and "X +1" ≠ "X".
     */
    fun variantKey(rawName: String): String {
        val n = NameNormalizer.variantName(rawName)
        val base = n.compact.ifEmpty { rawName.lowercase().trim() }
        return buildString {
            n.country?.let { append(it).append(':') }
            append(base)
            n.timeshiftHours?.let { append("+").append(it) }
        }
    }

    /** Orders variants best-first: primary before backup, higher quality first, HEVC as tie-break. */
    val preferredOrder: Comparator<VariantTraits> = compareBy<VariantTraits> { it.isBackup }
        .thenByDescending { it.quality.rank }
        .thenByDescending { it.isHevc }
}
