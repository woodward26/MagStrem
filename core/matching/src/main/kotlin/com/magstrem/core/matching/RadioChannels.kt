package com.magstrem.core.matching

/**
 * Tells radio stations in a playlist from television, by name and group: playlists do not say it in any other way. Used
 * where a picture is expected (a game to watch, a channel that starts with sound only), so in doubt it is television.
 */
object RadioChannels {
    private val radioWords = setOf("radio", "radios", "fm", "dab")
    private val tvWords = setOf("tv", "tele", "television", "sd", "hd", "fhd", "uhd", "4k", "hevc", "480p", "576p", "720p", "1080p", "1080i", "2160p")

    /** [played]: the picture the channel has really shown here ("1080p50"), if any; that settles it. */
    fun isRadio(name: String, group: String?, played: String? = null): Boolean {
        if (played != null) return false
        val words = TeamForms.tokens(name)
        if (words.any { it in tvWords }) return false
        val groupWords = group?.let(TeamForms::tokens).orEmpty()
        if (groupWords.any { it in radioWords } && groupWords.none { it in tvWords }) return true
        // A television network that happens to be called radio.
        if (words.zipWithNext().any { (a, b) -> a == "radio" && b == "canada" }) return false
        return words.any { it in radioWords }
    }
}
