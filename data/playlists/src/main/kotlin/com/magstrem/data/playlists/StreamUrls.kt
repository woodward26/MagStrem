package com.magstrem.data.playlists

internal object StreamUrls {
    private val supportedSchemes = setOf(
        "http", "https", "rtmp", "rtmps", "rtsp", "rtp", "udp", "srt", "mms", "mmsh", "file", "content",
    )

    /** Returns null when the URL is usable, otherwise a human-readable reason. */
    fun problem(url: String): String? {
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        return when {
            scheme.isEmpty() -> "not a URL"
            scheme !in supportedSchemes -> "unsupported scheme '$scheme'"
            url.length > 8192 -> "URL too long"
            url.any { it == ' ' || it == '\n' || it == '\r' } -> "URL contains whitespace"
            else -> null
        }
    }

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
