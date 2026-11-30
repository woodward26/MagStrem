package com.magstrem.core.playback

import java.net.URI

/**
 * Backup server addresses of a playlist. The main address stays what the playlist is saved and stored with, so
 * channel ids, favourites and the guide never change; a backup is only chosen while the app runs, and stream and
 * catch-up addresses are moved onto it just before they are played.
 *
 * Only the server part (scheme, host, port) moves: a backup is the same account on another address of the provider.
 */
object ServerFailover {
    const val MAX_BACKUPS = 5

    /**
     * The main address first, then the backups: blank lines, repeats and second addresses on a server already listed
     * left out, at most [MAX_BACKUPS] backups.
     */
    fun servers(main: String, backups: List<String>): List<String> {
        val m = main.trim()
        if (m.isEmpty()) return emptyList()
        val out = mutableListOf(m)
        backups.map { it.trim() }.filter { it.isNotEmpty() }.forEach { b ->
            // A second address on a server already listed is no backup: playback could not move anywhere.
            val o = origin(b)
            if (out.none { it.equals(b, ignoreCase = true) || (o != null && origin(it) == o) } && out.size <= MAX_BACKUPS) out += b
        }
        return out
    }

    /** Backups typed by the viewer: one per line or separated by commas or spaces. */
    fun parse(raw: String): List<String> =
        raw.split('\n', '\r', ',', ' ', '\t').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_BACKUPS)

    /** Whether [raw] can serve as a server address ("host", "host:port", "http(s)://host[:port][/path]"). */
    fun isValid(raw: String): Boolean = origin(raw) != null

    /**
     * [url] moved onto [target]'s server when it points at one of [servers]; unchanged when it already points at
     * [target] or at none of them (a CDN or another host the playlist does not own).
     */
    fun moveTo(url: String, servers: List<String>, target: String): String {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return url
        val host = u.host ?: return url
        val from = servers.mapNotNull(::origin).firstOrNull { it.host.equals(host, ignoreCase = true) && it.port == portOf(u) } ?: return url
        val to = origin(target) ?: return url
        if (from == to) return url
        // Built from the raw parts, so the path and query keep the playlist's own encoding (tokens, signatures).
        return rebuildRaw(u, to)
    }

    /** A server given alone ("host:port", "http://host/") rather than a whole address with a path or query. */
    fun isBareServer(raw: String): Boolean {
        if (origin(raw) == null) return false
        val u = runCatching { URI(raw.trim().let { if ("://" in it) it else "http://$it" }) }.getOrNull() ?: return false
        return (u.rawPath.isNullOrEmpty() || u.rawPath == "/") && u.rawQuery == null
    }

    /** The server after [current] (an index into the servers), wrapping back to the main one; null without backups. */
    fun next(count: Int, current: Int): Int? = if (count < 2) null else (current + 1).mod(count)

    /** Scheme, host and port of a server address. */
    data class Origin(val scheme: String, val host: String, val port: Int)

    fun origin(raw: String): Origin? {
        val s = raw.trim().let { if ("://" in it) it else "http://$it" }
        val u = runCatching { URI(s) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
        val host = u.host?.takeIf { it.isNotBlank() } ?: return null
        return Origin(scheme, host.lowercase(), if (u.port == -1) defaultPort(scheme) else u.port)
    }

    private fun rebuildRaw(u: URI, to: Origin): String {
        val port = if (to.port == defaultPort(to.scheme)) "" else ":${to.port}"
        val user = u.rawUserInfo?.let { "$it@" }.orEmpty()
        val query = u.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = u.rawFragment?.let { "#$it" }.orEmpty()
        return "${to.scheme}://$user${to.host}$port${u.rawPath.orEmpty()}$query$fragment"
    }

    private fun portOf(u: URI) = if (u.port == -1) defaultPort(u.scheme?.lowercase() ?: "http") else u.port
    private fun defaultPort(scheme: String) = if (scheme == "https") 443 else 80
}
