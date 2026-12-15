package com.magstrem.data.playlists

import com.magstrem.core.model.CatchupInfo
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.model.PlaylistHeader
import java.io.BufferedReader

/**
 * Streaming M3U / M3U8 (IPTV "extended M3U") parser in Kotlin: the fallback when the native parser
 * ([NativeM3uParser]) cannot be used, and the reference it is checked against. Reads line by line and emits each
 * entry to a sink, so memory use is independent of playlist size.
 *
 * Supports: `#EXTM3U` header attributes (url-tvg / x-tvg-url), `#EXTINF` with quoted, single-quoted
 * and bare attributes and commas inside titles, `#EXTGRP`, `#EXTVLCOPT` (user agent, referrer),
 * `#EXTHTTP` JSON headers, `#KODIPROP` stream headers and DRM (see [KodiDrm]), and bare URL lines without `#EXTINF`.
 * Building an entry from what was read, and the three directives, are [M3uRules], shared with the native parser.
 */
internal class KotlinM3uParser {

    data class Result(val header: PlaylistHeader, val count: Int)

    fun parse(reader: BufferedReader, problems: ProblemCollector, sink: (PlaylistEntry) -> Unit): Result {
        var header = PlaylistHeader()
        val pending = M3uPending()
        var count = 0
        var lineNo = 0
        var extinfLine = 0

        while (true) {
            val raw = reader.readLine() ?: break
            lineNo++
            val line = raw.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> header = parseHeader(line)
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    if (pending.title != null) problems.skip(extinfLine, "#EXTINF without a URL")
                    val colon = line.indexOf(':')
                    if (colon < 0) { problems.skip(lineNo, "malformed #EXTINF"); continue }
                    val info = parseExtinf(line.substring(colon + 1))
                    pending.title = info.title
                    pending.duration = info.duration
                    pending.attributes = info.attributes
                    extinfLine = lineNo
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> pending.group = line.substring(8).trim().ifEmpty { null }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> M3uRules.option(line.substring(11), pending)
                line.startsWith("#KODIPROP:", ignoreCase = true) -> M3uRules.kodiProp(line.substring(10), pending)
                line.startsWith("#EXTHTTP:", ignoreCase = true) -> M3uRules.jsonHeaders(line.substring(9), pending.headers)
                line.startsWith("#") -> Unit // other directives / comments
                else -> {
                    val reason = StreamUrls.problem(line)
                    if (reason != null) {
                        problems.skip(lineNo, reason)
                    } else {
                        sink(M3uRules.buildEntry(line, pending, header))
                        count++
                    }
                    pending.reset()
                }
            }
        }
        if (pending.title != null) problems.skip(extinfLine, "#EXTINF without a URL at end of file")
        return Result(header, count)
    }

    private fun parseHeader(line: String): PlaylistHeader = M3uRules.header(parseAttributes(line.substring("#EXTM3U".length), stopAtComma = false).first)

    private data class ExtInf(val duration: Long?, val attributes: Map<String, String>, val title: String)

    /** `-1 tvg-id="x" group-title="News, World",Title, with comma` */
    private fun parseExtinf(body: String): ExtInf {
        var i = 0
        while (i < body.length && (body[i].isDigit() || body[i] == '-' || body[i] == '.' || body[i] == '+')) i++
        val duration = body.substring(0, i).toDoubleOrNull()?.toLong()
        val (attrs, end) = parseAttributes(body.substring(i), stopAtComma = true)
        val title = if (end in 0 until body.length - i) body.substring(i + end + 1) else ""
        return ExtInf(duration, attrs, title)
    }

    /**
     * Parses `key="value" key2='v' key3=bare` pairs. When [stopAtComma] is set, stops at the first
     * comma that is not inside quotes and returns its index (the title follows it), else -1.
     */
    private fun parseAttributes(s: String, stopAtComma: Boolean): Pair<Map<String, String>, Int> {
        val out = LinkedHashMap<String, String>()
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            when {
                c == ',' && stopAtComma -> return out to i
                c.isWhitespace() -> i++
                else -> {
                    val keyStart = i
                    while (i < n && s[i] != '=' && !s[i].isWhitespace() && !(stopAtComma && s[i] == ',')) i++
                    val key = s.substring(keyStart, i).lowercase()
                    if (i < n && s[i] == '=') {
                        i++
                        val value: String
                        if (i < n && (s[i] == '"' || s[i] == '\'')) {
                            val quote = s[i]
                            val close = s.indexOf(quote, i + 1)
                            if (close < 0) { value = s.substring(i + 1); i = n } else { value = s.substring(i + 1, close); i = close + 1 }
                        } else {
                            val vStart = i
                            while (i < n && !s[i].isWhitespace() && !(stopAtComma && s[i] == ',')) i++
                            value = s.substring(vStart, i)
                        }
                        if (key.isNotEmpty()) out[key] = value
                    }
                }
            }
        }
        return out to -1
    }
}

/** What has been read for the entry being built (since the last URL line). */
internal class M3uPending {
    var title: String? = null
    var duration: Long? = null
    var attributes: Map<String, String> = emptyMap()
    var group: String? = null
    var userAgent: String? = null
    var referrer: String? = null
    val headers = LinkedHashMap<String, String>()
    var drmType: String? = null
    var drmKey: String? = null
    var drmLegacy: String? = null
    var drmJson: String? = null

    fun reset() {
        title = null; duration = null; attributes = emptyMap(); group = null
        userAgent = null; referrer = null; headers.clear()
        drmType = null; drmKey = null; drmLegacy = null; drmJson = null
    }
}

/**
 * The M3U rules both parsers share: the playlist header from its attributes, an entry from what was read before its
 * URL, and the `#EXTVLCOPT`, `#KODIPROP` and `#EXTHTTP` directives (the native parser passes their lines through raw,
 * in order, and they are applied here exactly as the Kotlin parser applies them).
 */
internal object M3uRules {
    fun header(attrs: Map<String, String>): PlaylistHeader {
        val epg = listOfNotNull(attrs["url-tvg"], attrs["x-tvg-url"], attrs["tvg-url"])
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return PlaylistHeader(epgUrls = epg, userAgent = attrs["user-agent"] ?: attrs["http-user-agent"], attributes = attrs)
    }

    fun buildEntry(line: String, p: M3uPending, header: PlaylistHeader): PlaylistEntry {
        val (url, pipe) = StreamUrls.splitPipeHeaders(line)
        val pipeUa = pipe.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val pipeRef = pipe.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) || it.key.equals("Referrer", ignoreCase = true) }?.value
        val pipeOther = pipe.filterKeys { k -> !k.equals("User-Agent", ignoreCase = true) && !k.equals("Referer", ignoreCase = true) && !k.equals("Referrer", ignoreCase = true) }
        val a = p.attributes
        fun attr(vararg keys: String) = keys.firstNotNullOfOrNull { k -> a[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val title = p.title?.trim()?.takeIf { it.isNotEmpty() } ?: attr("tvg-name") ?: StreamUrls.titleFromUrl(url)
        // A rule in the #EXTM3U line applies to every channel that does not set its own.
        fun headerAttr(vararg keys: String) = keys.firstNotNullOfOrNull { k -> header.attributes[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val catchupType = attr("catchup", "catchup-type") ?: headerAttr("catchup", "catchup-type")
        val catchupDays = (attr("catchup-days", "timeshift", "tvg-rec") ?: headerAttr("catchup-days", "timeshift", "tvg-rec"))?.toIntOrNull()
        val catchupSource = attr("catchup-source") ?: headerAttr("catchup-source")
        return PlaylistEntry(
            title = title,
            url = url,
            group = attr("group-title") ?: p.group,
            logoUrl = attr("tvg-logo", "logo"),
            tvgId = attr("tvg-id", "channel-id"),
            tvgName = attr("tvg-name"),
            channelNumber = attr("tvg-chno", "channel-number", "tvg-num")?.toIntOrNull(),
            durationSeconds = p.duration?.takeIf { it > 0 },
            userAgent = p.userAgent ?: pipeUa ?: attr("user-agent", "http-user-agent") ?: header.userAgent,
            referrer = p.referrer ?: pipeRef ?: attr("http-referrer", "referrer", "http-referer"),
            headers = pipeOther + p.headers,
            catchup = if (catchupType != null || catchupDays != null) CatchupInfo(catchupType, catchupDays ?: catchupType?.let { 1 }, catchupSource) else null,
            attributes = a,
            drm = KodiDrm.parse(p.drmType, p.drmKey, p.drmLegacy, p.drmJson),
        )
    }

    fun option(option: String, p: M3uPending) {
        val key = option.substringBefore('=').trim().lowercase()
        val value = option.substringAfter('=', "").trim()
        when (key) {
            "http-user-agent" -> p.userAgent = value
            "http-referrer", "http-referer" -> p.referrer = value
            "http-origin" -> p.headers["Origin"] = value
        }
    }

    fun kodiProp(prop: String, p: M3uPending) {
        val key = prop.substringBefore('=').trim().lowercase()
        val value = prop.substringAfter('=', "").trim()
        when (key) {
            "inputstream.adaptive.license_type" -> { p.drmType = value; return }
            "inputstream.adaptive.license_key" -> { p.drmKey = value; return }
            "inputstream.adaptive.drm_legacy" -> { p.drmLegacy = value; return }
            "inputstream.adaptive.drm" -> { p.drmJson = value; return }
        }
        if (key != "inputstream.adaptive.stream_headers" && key != "inputstream.adaptive.manifest_headers") return
        prop.substringAfter('=', "").split('&').forEach { kv ->
            val k = kv.substringBefore('=').trim()
            val v = java.net.URLDecoder.decode(kv.substringAfter('=', ""), Charsets.UTF_8)
            when {
                k.equals("User-Agent", true) -> p.userAgent = v
                k.equals("Referer", true) -> p.referrer = v
                k.isNotEmpty() -> p.headers[k] = v
            }
        }
    }

    /** Minimal flat JSON object reader for `#EXTHTTP:{"User-Agent":"x","Referer":"y"}`. */
    fun jsonHeaders(json: String, into: MutableMap<String, String>) {
        Regex(""""((?:[^"\\]|\\.)*)"\s*:\s*"((?:[^"\\]|\\.)*)"""").findAll(json).forEach {
            val k = it.groupValues[1].replace("\\\"", "\"")
            val v = it.groupValues[2].replace("\\\"", "\"").replace("\\/", "/")
            if (k.isNotEmpty()) into[k] = v
        }
    }
}
