package com.magstrem.core.common

/**
 * Removes credentials from URLs before they are logged or shown in error messages.
 *
 * Handles:
 *  - userinfo (`http://user:pass@host`)
 *  - credential-like query parameters (`password=`, `token=`, `username=` ...)
 *  - Xtream Codes path credentials (`/live/<user>/<pass>/123.ts`, `/movie/...`, `/series/...`)
 */
object Redaction {
    private val userInfo = Regex("""(?i)^([a-z][a-z0-9+.-]*://)[^/@\s]+@""")
    private val sensitiveQuery = Regex(
        """(?i)([?&](?:password|pass|pwd|username|user|token|auth|key|apikey|api_key|access_token|x-plex-token|x-emby-token|mac|sig|signature)=)[^&#\s]*"""
    )
    private val xtreamPath = Regex("""(?i)(/(?:live|movie|series|timeshift)/)[^/\s]+/[^/\s]+/""")

    fun url(raw: String?): String {
        if (raw.isNullOrBlank()) return "<none>"
        return raw
            .replace(userInfo, "$1***@")
            .replace(sensitiveQuery, "$1***")
            .replace(xtreamPath, "$1***/***/")
    }

    /** Redacts every http(s) URL embedded in free text (exception messages often contain them). */
    fun text(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return embeddedUrl.replace(raw) { match ->
            // Sentence punctuation directly after a URL ("...?password=p: 401") is not part of it.
            val value = match.value
            val trimmed = value.trimEnd('.', ',', ';', ':', ')', ']', '!', '?')
            url(trimmed) + value.substring(trimmed.length)
        }
    }

    private val embeddedUrl = Regex("""(?i)\b(?:https?|rtmp|rtsp)://[^\s"'<>]+""")
}
