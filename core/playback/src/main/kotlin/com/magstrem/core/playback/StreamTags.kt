package com.magstrem.core.playback

import com.magstrem.core.model.HdrFormat

/**
 * What a stream's own name says about it: add-ons and release names describe the file in free text
 * ("4K HDR10+ REMUX · Atmos · 💾 58.2 GB · 👤 312"). Only what the text states is read; nothing is guessed,
 * and a source that says nothing gets no tags. Library copies use the server's analysis of the file instead.
 */
data class StreamTags(
    /** Picture height: 2160, 1080, 720, 480; null when the name does not say. */
    val height: Int? = null,
    val hdr: HdrFormat? = null,
    val atmos: Boolean = false,
    /** "DTS:X", "DTS-HD MA", "TrueHD", "DD+", "DD 5.1", "AAC". */
    val audio: String? = null,
    /** "HEVC", "AV1", "H.264". */
    val codec: String? = null,
    /** "REMUX", "BluRay", "WEB-DL", "WEBRip", "HDTV". */
    val release: String? = null,
    val sizeBytes: Long? = null,
    /** Peers the add-on reports for the file, when it reports them. */
    val seeders: Int? = null,
) {
    /** Badge texts, most important first. */
    val badges: List<String>
        get() = listOfNotNull(
            when (height) { 2160 -> "4K"; 1080 -> "1080p"; 720 -> "720p"; null -> null; else -> "${height}p" },
            hdr?.label, release?.takeIf { it == "REMUX" }, "Dolby Atmos".takeIf { atmos }, audio?.takeIf { !atmos || !it.startsWith("TrueHD") }, codec,
        )

    /** Higher is better: resolution first, then HDR, remux, audio. */
    val rank: Int
        get() = (height ?: 0) * 100 +
            (if (hdr == HdrFormat.DOLBY_VISION) 40 else if (hdr != null) 30 else 0) +
            (if (release == "REMUX") 20 else if (release == "BluRay") 10 else 0) +
            (if (atmos || audio == "DTS:X") 5 else 0)

    companion object {
        private val RES = listOf(
            2160 to Regex("""(?i)\b(2160p|4k|uhd)\b"""),
            1080 to Regex("""(?i)\b1080[pi]\b"""),
            720 to Regex("""(?i)\b720p\b"""),
            480 to Regex("""(?i)\b(480p|576p|sd)\b"""),
        )
        private val SIZE = Regex("""(?i)(\d+(?:[.,]\d+)?)\s*(TB|GB|MB)\b""")
        private val SEEDERS = Regex("""👤\s*(\d+)""")

        fun parse(vararg texts: String?): StreamTags {
            val t = texts.filterNotNull().joinToString(" \n ")
            if (t.isBlank()) return StreamTags()
            val height = RES.firstOrNull { (_, re) -> re.containsMatchIn(t) }?.first
            val hdr = when {
                Regex("""(?i)\b(dolby\s*vision|dovi|dv)\b""").containsMatchIn(t) -> HdrFormat.DOLBY_VISION
                Regex("""(?i)\bhdr10(\+|plus)""").containsMatchIn(t) -> HdrFormat.HDR10_PLUS
                Regex("""(?i)\bhlg\b""").containsMatchIn(t) -> HdrFormat.HLG
                Regex("""(?i)\bhdr(10)?\b""").containsMatchIn(t) -> HdrFormat.HDR10
                else -> null
            }
            val atmos = Regex("""(?i)\batmos\b""").containsMatchIn(t)
            val audio = when {
                Regex("""(?i)\bdts[\s:-]?x\b""").containsMatchIn(t) -> "DTS:X"
                Regex("""(?i)\bdts[\s-]?hd(\s?ma)?\b""").containsMatchIn(t) -> "DTS-HD MA"
                Regex("""(?i)\btrue\s?hd\b""").containsMatchIn(t) -> "TrueHD"
                Regex("""(?i)\b(dd\+|ddp|e-?ac-?3)""").containsMatchIn(t) -> "DD+"
                Regex("""(?i)\bdts\b""").containsMatchIn(t) -> "DTS"
                Regex("""(?i)\b(dd|ac-?3)\s?5\.1\b""").containsMatchIn(t) -> "DD 5.1"
                Regex("""(?i)\baac\b""").containsMatchIn(t) -> "AAC"
                else -> null
            }
            val codec = when {
                Regex("""(?i)\b(hevc|x\.?265|h\.?265)\b""").containsMatchIn(t) -> "HEVC"
                Regex("""(?i)\bav1\b""").containsMatchIn(t) -> "AV1"
                Regex("""(?i)\b(x\.?264|h\.?264|avc)\b""").containsMatchIn(t) -> "H.264"
                else -> null
            }
            val release = when {
                Regex("""(?i)\bremux\b""").containsMatchIn(t) -> "REMUX"
                Regex("""(?i)\b(blu-?ray|bdrip|brrip)\b""").containsMatchIn(t) -> "BluRay"
                Regex("""(?i)\bweb-?dl\b""").containsMatchIn(t) -> "WEB-DL"
                Regex("""(?i)\bweb-?rip\b""").containsMatchIn(t) -> "WEBRip"
                Regex("""(?i)\bhdtv\b""").containsMatchIn(t) -> "HDTV"
                else -> null
            }
            val size = SIZE.findAll(t).lastOrNull()?.let { m ->
                val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
                val mult = when (m.groupValues[2].uppercase()) { "TB" -> 1L shl 40; "GB" -> 1L shl 30; else -> 1L shl 20 }
                (n * mult).toLong()
            }
            val seeders = SEEDERS.find(t)?.groupValues?.get(1)?.toIntOrNull()
            return StreamTags(height, hdr, atmos, audio, codec, release, size, seeders)
        }

        /** "58.2 GB", "700 MB". */
        fun sizeLabel(bytes: Long): String = when {
            bytes >= 1L shl 30 -> "%.1f GB".format(bytes.toDouble() / (1L shl 30))
            else -> "${bytes / (1L shl 20)} MB"
        }
    }
}
