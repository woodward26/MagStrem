package com.magstrem.core.model

/**
 * A trailer for a title. [url]: a file this TV plays itself (a media server's own trailer file, an add-on's direct
 * link), with the [headers] it needs; [youtubeId]: a YouTube video, which only the YouTube app or a browser can play
 * (the app does not extract YouTube streams). [source] names where it came from ("Jellyfin", "TMDB", an add-on).
 */
data class Trailer(
    val title: String,
    val source: String,
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val youtubeId: String? = null,
) {
    /** Plays in the title page's trailer panel (with the sound handling that goes with it). */
    val playsHere: Boolean get() = url != null

    /** Never the address: it can carry an access token. */
    override fun toString() = "Trailer($title, $source, ${if (url != null) "file" else "youtube"})"

    companion object {
        private val ytPatterns = listOf(
            Regex("""(?i)(?:youtube\.com|youtube-nocookie\.com)/(?:watch\?(?:.*&)?v=|embed/|shorts/|v/)([A-Za-z0-9_-]{11})"""),
            Regex("""(?i)youtu\.be/([A-Za-z0-9_-]{11})"""),
            Regex("""^([A-Za-z0-9_-]{11})$"""),
        )

        /** The 11-character video id from a YouTube address (or a bare id); null for anything else. */
        fun youtubeIdOf(text: String?): String? {
            val t = text?.trim().orEmpty()
            if (t.isEmpty()) return null
            return ytPatterns.firstNotNullOfOrNull { it.find(t)?.groupValues?.get(1) }
        }

        /** Files that play here first, then YouTube ones; each file or video once. */
        fun ordered(list: List<Trailer>): List<Trailer> =
            list.distinctBy { it.url ?: "yt:${it.youtubeId}" }.filter { it.url != null || it.youtubeId != null }.sortedBy { if (it.playsHere) 0 else 1 }
    }
}
