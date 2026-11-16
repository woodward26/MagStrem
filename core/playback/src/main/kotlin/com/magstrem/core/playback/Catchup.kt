package com.magstrem.core.playback

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Catch-up: playing a programme that already aired (or the current one from its start) from the provider's
 * archive. The archive address is built from the live address the way the playlist says:
 *
 *  - Xtream Codes accounts: `/timeshift/<user>/<pass>/<minutes>/<YYYY-MM-DD:HH-MM>/<stream>.ts`, the time in the
 *    panel's own time zone;
 *  - M3U `catchup="default"` (the `catchup-source` template is the whole address), `"append"` (template added
 *    to the live address), `"shift"`/`"timeshift"` (`utc=`/`lutc=` query), `"flussonic"`/`"fs"` (Flussonic
 *    archive paths) and `"xc"` (Xtream-style paths in an M3U), as Kodi's IPTV Simple client defines them.
 *
 * Template placeholders: `{utc}` `${start}` start, `{utcend}` `${end}` end, `{lutc}` `${now}` `{timestamp}` now
 * (Unix seconds); `{duration}` seconds, `{duration:N}` and `{offset:N}` divided by N; `{Y} {m} {d} {H} {M} {S}`
 * parts of the start; `{utc:FMT}` `${start:FMT}` `{utcend:FMT}` `${end:FMT}` `{lutc:FMT}` `${now:FMT}` with
 * FMT made of the letters Y m d H M S and separators. M3U templates use UTC, as Kodi does.
 */
object Catchup {
    private const val DAY_MS = 86_400_000L

    /** True when [days] of archive cover a programme that started at [startMs] (and has started). */
    fun available(days: Int?, startMs: Long, nowMs: Long): Boolean =
        days != null && days > 0 && startMs < nowMs && startMs >= nowMs - days * DAY_MS

    /** The Xtream Codes archive address for a programme. */
    fun xtream(serverBase: String, user: String, pass: String, streamId: Long, startMs: Long, endMs: Long, serverZone: ZoneId): String {
        val minutes = ((endMs - startMs + 59_999) / 60_000).coerceAtLeast(1)
        val start = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(serverZone).format(Instant.ofEpochMilli(startMs))
        return "${serverBase.trimEnd('/')}/timeshift/${enc(user)}/${enc(pass)}/$minutes/$start/$streamId.ts"
    }

    /**
     * The archive address for an M3U channel, or null when the playlist gives no usable catch-up rule.
     * [type] is the `catchup` attribute, [source] the `catchup-source` template.
     */
    fun m3u(liveUrl: String, type: String?, source: String?, startMs: Long, endMs: Long, nowMs: Long): String? {
        val t = type?.trim()?.lowercase().orEmpty()
        val src = source?.trim()?.takeIf { it.isNotEmpty() }
        return when (t) {
            // No template: playlists exported by Xtream panels (get.php) mark archive days without saying where the
            // archive is; their live addresses have the Xtream shape, which says it.
            "default", "" -> src?.let { fill(it, startMs, endMs, nowMs) } ?: xcAuto(liveUrl, startMs, endMs)
            // "append" without a template: the common query form, as for "shift".
            "append" -> src?.let { liveUrl + fill(it, startMs, endMs, nowMs) } ?: shift(liveUrl, startMs, nowMs)
            "shift", "timeshift" -> shift(liveUrl, startMs, nowMs)
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> flussonic(liveUrl, startMs, endMs)
            "xc" -> xcFromLive(liveUrl, startMs, endMs)
            else -> src?.let { fill(it, startMs, endMs, nowMs) } ?: xcAuto(liveUrl, startMs, endMs)
        }
    }

    private fun shift(liveUrl: String, startMs: Long, nowMs: Long): String {
        val sep = if ('?' in liveUrl) '&' else '?'
        return "$liveUrl${sep}utc=${startMs / 1000}&lutc=${nowMs / 1000}"
    }

    /**
     * How precisely an archive address can name its start time, in ms: Xtream paths (and templates without
     * seconds) name the minute, so an archive asked for at 20:14:37 starts at 20:14:00. The player uses this to
     * place the picture on the programme's timeline after jumping.
     */
    fun startGranularityMs(xtream: Boolean, type: String?, source: String?, liveUrl: String = ""): Long {
        if (xtream) return MINUTE_MS
        val t = type?.trim()?.lowercase().orEmpty()
        val src = source?.trim().orEmpty()
        return when {
            t == "xc" -> MINUTE_MS
            t in setOf("shift", "timeshift") || t.startsWith("flussonic") || t == "fs" -> 1_000
            src.isEmpty() && t == "append" -> 1_000
            src.isEmpty() -> if (xcAuto(liveUrl, 0, 60_000) != null) MINUTE_MS else 1_000
            // Seconds since the epoch, or a formatted time that includes seconds.
            Regex("""\$?\{(utc|start|lutc|now|timestamp)}""").containsMatchIn(src) -> 1_000
            Regex("""\{S}|\$?\{(utc|start):[^}]*S[^}]*}""").containsMatchIn(src) -> 1_000
            else -> MINUTE_MS
        }
    }

    private const val MINUTE_MS = 60_000L

    /** Fills a catch-up template. Unknown placeholders are left as they are. */
    fun fill(template: String, startMs: Long, endMs: Long, nowMs: Long): String {
        val start = startMs / 1000
        val end = endMs / 1000
        val now = nowMs / 1000
        val duration = (end - start).coerceAtLeast(0)
        fun fmt(fmt: String, epochS: Long): String {
            val t = Instant.ofEpochSecond(epochS).atZone(ZoneOffset.UTC)
            val sb = StringBuilder()
            for (c in fmt) sb.append(
                when (c) {
                    'Y' -> "%04d".format(t.year); 'm' -> "%02d".format(t.monthValue); 'd' -> "%02d".format(t.dayOfMonth)
                    'H' -> "%02d".format(t.hour); 'M' -> "%02d".format(t.minute); 'S' -> "%02d".format(t.second)
                    else -> c.toString()
                },
            )
            return sb.toString()
        }
        val re = Regex("""\$?\{([a-zA-Z]+)(?::([^}]*))?\}""")
        return re.replace(template) { m ->
            val name = m.groupValues[1]
            val arg = m.groupValues[2].takeIf { m.groups[2] != null }
            when (name) {
                "utc", "start" -> arg?.let { fmt(it, start) } ?: start.toString()
                "utcend", "end" -> arg?.let { fmt(it, end) } ?: end.toString()
                "lutc", "now", "timestamp" -> arg?.let { fmt(it, now) } ?: now.toString()
                "duration" -> (duration / (arg?.toLongOrNull()?.takeIf { it > 0 } ?: 1)).toString()
                "offset" -> ((now - start).coerceAtLeast(0) / (arg?.toLongOrNull()?.takeIf { it > 0 } ?: 1)).toString()
                "Y", "m", "d", "H", "M", "S" -> fmt(name, start)
                else -> m.value
            }
        }
    }

    /** Flussonic: `.../channel/index.m3u8` → `.../channel/index-<start>-<duration>.m3u8`; MPEG-TS → `timeshift_abs-<start>.ts`. */
    private fun flussonic(liveUrl: String, startMs: Long, endMs: Long): String? {
        val start = startMs / 1000
        val duration = ((endMs - startMs) / 1000).coerceAtLeast(1)
        val (path, query) = liveUrl.split('?', limit = 2).let { it[0] to it.getOrNull(1) }
        val q = query?.let { "?$it" }.orEmpty()
        val hls = Regex("""^(.*/)([^/]+)\.m3u8$""").find(path)
        if (hls != null) return "${hls.groupValues[1]}${hls.groupValues[2]}-$start-$duration.m3u8$q"
        val ts = Regex("""^(.*/)(mpegts|[^/]+\.ts)$""").find(path) ?: return null
        return "${ts.groupValues[1]}timeshift_abs-$start.ts$q"
    }

    /**
     * Xtream archive paths guessed from an address that has the Xtream shape beyond doubt: a `/live/` segment or
     * an explicit port (`http://host:8080/user/pass/123.ts`). Anything else gets no guess.
     */
    private fun xcAuto(liveUrl: String, startMs: Long, endMs: Long): String? {
        val looksXtream = "/live/" in liveUrl || Regex("""^https?://[^/]+:\d+/[^/]+/[^/]+/\d+(\.[a-z0-9]+)?$""", RegexOption.IGNORE_CASE).containsMatchIn(liveUrl)
        return if (looksXtream) xcFromLive(liveUrl, startMs, endMs) else null
    }

    /** `http://host/[live/]user/pass/id[.ext]` → `http://host/timeshift/user/pass/<minutes>/<Y-m-d:H-M>/id.ext` (UTC). */
    private fun xcFromLive(liveUrl: String, startMs: Long, endMs: Long): String? {
        val m = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?$""", RegexOption.IGNORE_CASE).find(liveUrl) ?: return null
        val (base, user, pass, id, ext) = m.destructured
        val minutes = ((endMs - startMs + 59_999) / 60_000).coerceAtLeast(1)
        val start = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(startMs))
        return "$base/timeshift/$user/$pass/$minutes/$start/$id${ext.ifEmpty { ".ts" }}"
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
