package com.magstrem.data.playlists

internal object StreamUrls {
    private val supportedSchemes = setOf(
        "http", "https", "rtmp", "rtmps", "rtsp", "rtp", "udp", "srt", "mms", "mmsh", "file", "content",
    )

    /** Returns null when the URL is usable, otherwise a human-readable reason. */
    fun problem(line: String): String? {
        // `address|User-Agent=…&Referer=…`: only the address is checked (the headers often hold spaces).
        val url = line.substringBefore('|').trimEnd()
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        return when {
            scheme.isEmpty() -> "not a URL"
            scheme !in supportedSchemes -> "unsupported scheme '$scheme'"
            url.length > 8192 -> "URL too long"
            // A space inside the address is sent encoded (%20), as other players do; a line break never belongs in one.
            url.any { it == '\n' || it == '\r' } -> "URL contains whitespace"
            else -> null
        }
    }

    /**
     * Splits a playlist line into its address and the request headers written after a `|` (Kodi style:
     * `http://host/1.ts|User-Agent=Box/1.0&Referer=http://site/`). Header values may be URL-encoded. Spaces in the
     * address are encoded.
     */
    fun splitPipeHeaders(line: String): Pair<String, Map<String, String>> {
        val bar = line.indexOf('|')
        val address = (if (bar < 0) line else line.substring(0, bar)).trim().replace(" ", "%20")
        if (bar < 0) return address to emptyMap()
        val headers = LinkedHashMap<String, String>()
        line.substring(bar + 1).split('&').forEach { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) return@forEach
            val key = decode(part.substring(0, eq).trim())
            val value = decode(part.substring(eq + 1).trim())
            if (key.isNotEmpty() && value.isNotEmpty() && key.none { it.isWhitespace() || it == ':' }) headers[key] = value
        }
        return address to headers
    }

    private fun decode(s: String): String =
        if ('%' in s || '+' in s) runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s) else s

    fun titleFromUrl(url: String): String =
        url.substringBefore('?').trimEnd('/').substringAfterLast('/').substringBeforeLast('.').ifBlank { url }
}

/** Collects at most [limit] problems so a broken 100k-line file cannot exhaust memory. */
internal class ProblemCollector(private val limit: Int = 200) {
    val problems = ArrayList<com.magstrem.core.model.ParseProblem>()
    var skipped = 0
        private set

    fun skip(line: Int, reason: String) {
        skipped++
        if (problems.size < limit) problems += com.magstrem.core.model.ParseProblem(line, reason)
    }
}
