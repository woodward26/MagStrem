package com.magstrem.core.model

/** One framed badge over a playing film: [strong] and [light] are set in two weights ("Dolby" " Digital+"). */
data class FilmBadge(
    val strong: String,
    val light: String = "",
    /** The picture size and the source stand out; the technical facts after them are quieter. */
    val bright: Boolean = false,
    /** Names where the file was made from ("WEB-DL"), which gets a small picture of its own. */
    val source: Boolean = false,
) {
    val words: String get() = strong + light
}

/**
 * What the player knows about the film it is playing, from the file itself. A fact that is not known stays null (or
 * false) and is not shown: nothing is worked out from the title or guessed from another fact.
 */
data class FilmFacts(
    val width: Int = 0,
    val height: Int = 0,
    /** "HDR10", "HLG", "Dolby Vision"; null for standard range, or when the file does not say. */
    val hdr: String? = null,
    /** The file says its picture is standard range. */
    val sdr: Boolean = false,
    val bitDepth: Int? = null,
    /** "HEVC", "H.264". */
    val codec: String? = null,
    /** "Dolby Digital+", "AAC". */
    val sound: String? = null,
    /** "5.1", "Stereo". */
    val channels: String? = null,
) {
    /** The badges, in reading order. [release]: where the file was made from ("WEB-DL"), when its name says so. */
    fun badges(release: String?): List<FilmBadge> = listOfNotNull(
        resolutionLabel(width, height)?.let { FilmBadge(it, bright = true) },
        release?.let { FilmBadge(it, bright = true, source = true) },
        (hdr ?: "SDR".takeIf { sdr })?.let(::format),
        bitDepth?.takeIf { it > 8 }?.let { FilmBadge("$it", "bit") },
        codec?.takeIf { it != hdr }?.let { FilmBadge(it) },
        sound?.let(::format),
        channels?.let { FilmBadge(it) },
    )

    companion object {
        /** "4K", "1080p", "720p", "SD": the usual name for a picture size; wide films are named by their width. */
        fun resolutionLabel(width: Int, height: Int): String? = when {
            height <= 0 -> null
            height >= 2000 || width >= 3800 -> "4K"
            height >= 1300 -> "1440p"
            height >= 1000 || width >= 1900 -> "1080p"
            height >= 700 -> "720p"
            else -> "SD"
        }

        /** "Dolby Atmos (DD+)" is set as "Dolby" and " Atmos". */
        private fun format(name: String): FilmBadge =
            if (name.startsWith("Dolby ")) FilmBadge("Dolby", " " + name.removePrefix("Dolby ").substringBefore(" (")) else FilmBadge(name)
    }
}
