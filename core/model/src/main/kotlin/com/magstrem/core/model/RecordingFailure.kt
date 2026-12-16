package com.magstrem.core.model

/**
 * Why a recording failed or stopped early, in words for the viewer. The recorder stores what went wrong as it saw
 * it ("HTTP 403", a network exception's message, already stripped of addresses and credentials); this turns that
 * into the likely cause and what to try. Anything not recognised is shown as stored.
 */
object RecordingFailure {
    private const val INCOMPLETE = "Incomplete: "
    private val HTTP = Regex("""\bHTTP (\d{3})\b""")

    fun explain(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.startsWith(INCOMPLETE)) return "Stopped early: " + (explain(text.removePrefix(INCOMPLETE)) ?: text.removePrefix(INCOMPLETE))
        HTTP.find(text)?.groupValues?.get(1)?.toInt()?.let { return http(it) }
        val t = text.lowercase()
        return when {
            t == "no data was received" ->
                "The provider sent nothing to record. The channel may be off air, or all the connections your subscription allows were in use."
            t.startsWith("storage is full") -> "The storage filled up. Free some space, or pick another place under \"Save recordings to\"."
            t.contains("timeout") || t.contains("timed out") -> "The provider stopped answering in time. Its server may be busy, or the internet connection dropped."
            t.contains("unable to resolve host") || t.contains("unknownhost") || t.contains("no address associated") ->
                "The provider's server could not be found. Check the TV's internet connection."
            t.contains("failed to connect") || t.contains("connection refused") || t.contains("connectexception") ->
                "Could not connect to the provider. Its server may be down; try again later."
            t.contains("unexpected end of stream") || t.contains("connection reset") || t.contains("connection abort") ||
                t.contains("socketexception") || t.contains("broken pipe") ->
                "The connection to the provider dropped and could not be picked up again."
            t.contains("ssl") || t.contains("certificate") -> "The provider's secure connection could not be checked, so nothing was recorded."
            else -> text
        }
    }

    private fun http(code: Int): String = when (code) {
        401 -> "The provider asked for a login (HTTP 401). Check the playlist's username and password."
        403 -> "The provider refused the stream (HTTP 403). The login may have expired, the subscription may not include this " +
            "channel, or all the connections it allows were in use."
        404, 410 -> "The provider has no stream at this address any more (HTTP $code). Refresh the playlist; the channel may have moved."
        429, 456, 458, 509 -> "The provider turned the connection away (HTTP $code), usually because all the connections your subscription " +
            "allows were in use."
        in 500..599 -> "The provider's server had a problem (HTTP $code). Try again later."
        else -> "The provider answered with an error (HTTP $code)."
    }
}
