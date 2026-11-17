package com.magstrem.core.common

import java.security.MessageDigest

/**
 * Text that is safe to hand to someone else for support. On top of [Redaction] (logins, tokens, Xtream paths):
 *  - a provider's host name becomes `host-1a2b`, an IP address `ip-1a2b`: the same one always reads the same, so
 *    "these three failures are the same server" still shows, but which provider it is does not. The tag is two
 *    bytes of a hash, far too little to work back to a name;
 *  - everything after the host is cut down to the file type (`…/….m3u8`), since paths carry account ids and tokens;
 *  - MAC addresses and e-mail addresses are removed.
 * Public data services the app itself talks to (TMDB, ESPN, the league feeds, WeTrakr…) keep their names: they
 * say nothing about the viewer and matter for diagnosis.
 */
object SupportRedaction {
    private val url = Regex("""(?i)\b(https?|rtmp|rtsp|rtp|udp|smb)://([^\s"'<>]+)""")
    private val ipv4 = Regex("""(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?!\w)(?!\.\d)""")
    private val mac = Regex("""(?i)\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b""")
    private val email = Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+""")
    private val extension = Regex("""\.([A-Za-z0-9]{2,5})$""")

    private val publicHosts = setOf(
        "api.themoviedb.org", "image.tmdb.org", "www.omdbapi.com", "site.api.espn.com", "statsapi.mlb.com", "api-web.nhle.com",
        "api.wetrakr.com", "api.football-data.org", "www.thesportsdb.com",
    )

    fun line(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val urls = url.replace(Redaction.text(raw)) { m ->
            val scheme = m.groupValues[1].lowercase()
            // Sentence punctuation right after an address ("…a.mkv, then") is not part of it.
            val whole = m.groupValues[2]
            val address = whole.trimEnd('.', ',', ';', ':', ')', ']', '!', '?')
            val tail = whole.substring(address.length)
            val rest = address.substringAfter('@') // sign-in details before the host go entirely
            val hostPort = rest.takeWhile { it != '/' && it != '?' && it != '#' }
            val host = hostPort.substringBeforeLast(':', hostPort).takeIf { hostPort.substringAfterLast(':', "").all(Char::isDigit) } ?: hostPort
            if (host.lowercase() in publicHosts) return@replace "$scheme://${host.lowercase()}/…$tail"
            val path = rest.drop(hostPort.length).substringBefore('?').substringBefore('#')
            val type = extension.find(path)?.groupValues?.get(1)?.lowercase()
            "$scheme://${tag(if (ipv4.matches(host)) "ip" else "host", host)}/…" + (type?.let { ".$it" } ?: "") + tail
        }
        return urls.replace(mac, "mac-removed").replace(email, "<email>").replace(ipv4) { tag("ip", it.value) }
    }

    fun lines(raw: List<String>): List<String> = raw.map(::line)

    private fun tag(kind: String, value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.lowercase().toByteArray())
        return "$kind-%02x%02x".format(digest[0], digest[1])
    }
}
