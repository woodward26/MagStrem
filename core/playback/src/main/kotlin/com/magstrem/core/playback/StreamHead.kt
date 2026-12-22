package com.magstrem.core.playback

/**
 * What a stream's first bytes say it is. IPTV links often lead to an HLS playlist from an address that does not say
 * so ("/live/1", "/play?type=m3u8"), and servers label it with any content type, so only the text itself is trusted.
 */
object StreamHead {
    enum class Kind { HLS, DASH }

    /** Enough to get past a long first line; the tags that tell a stream from a channel list come right after it. */
    const val BYTES = 2_048

    private val manifest = Regex("""^(?:<\?.*?\?>|<!--.*?-->|\s)*<MPD[\s>]""", RegexOption.DOT_MATCHES_ALL)

    /** Null for anything else, a plain list of channels ("#EXTM3U" without a single "#EXT-X-" tag) included. */
    fun kindOf(head: ByteArray): Kind? {
        val text = String(head, 0, minOf(head.size, BYTES), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return when {
            text.startsWith("#EXTM3U") -> Kind.HLS.takeIf { text.lineSequence().any { it.startsWith("#EXT-X-") } }
            text.startsWith("<") -> Kind.DASH.takeIf { manifest.containsMatchIn(text) }
            else -> null
        }
    }
}
