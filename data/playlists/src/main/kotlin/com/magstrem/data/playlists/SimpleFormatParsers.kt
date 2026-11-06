package com.magstrem.data.playlists

import com.magstrem.core.model.PlaylistEntry
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.InputStream

/** PLS: `[playlist]` with `FileN=`, `TitleN=`, `LengthN=` keys (keys may appear in any order). */
internal class PlsParser {
    fun parse(reader: BufferedReader, problems: ProblemCollector, sink: (PlaylistEntry) -> Unit): Int {
        val files = sortedMapOf<Int, String>()
        val titles = HashMap<Int, String>()
        val lengths = HashMap<Int, Long>()
        val key = Regex("""^(File|Title|Length)(\d+)\s*=\s*(.*)$""", RegexOption.IGNORE_CASE)
        var lineNo = 0
        while (true) {
            val line = reader.readLine()?.trim() ?: break
            lineNo++
            val m = key.matchEntire(line) ?: continue
            val idx = m.groupValues[2].toIntOrNull() ?: continue
            if (files.size >= MAX_ENTRIES) { problems.skip(lineNo, "PLS entry limit reached"); break }
            val value = m.groupValues[3].trim()
            when (m.groupValues[1].lowercase()) {
                "file" -> files[idx] = value
                "title" -> titles[idx] = value
                "length" -> value.toLongOrNull()?.let { lengths[idx] = it }
            }
        }
        var count = 0
        for ((idx, url) in files) {
            val reason = StreamUrls.problem(url)
            if (reason != null) { problems.skip(idx, "File$idx: $reason"); continue }
            sink(PlaylistEntry(title = titles[idx]?.ifBlank { null } ?: StreamUrls.titleFromUrl(url), url = url, durationSeconds = lengths[idx]?.takeIf { it > 0 }))
            count++
        }
        return count
    }

    private companion object { const val MAX_ENTRIES = 200_000 }
}

/**
 * Plain-text lists. Accepted line shapes:
 *  - `Group name,#genre#` — starts a group (common in community TXT lists)
 *  - `Name,URL` / `Name|URL` / `Name<TAB>URL` / `Name URL`
 *  - `URL` alone
 *  - `Name,URL1#URL2` — several sources for one channel, emitted as separate entries
 */
internal class TxtParser {
    private val schemes = "(?:https?|rtmps?|rtsp|rtp|udp|srt|mms|mmsh)://"
    private val named = Regex("""^(.*?)\s*[,|\t]\s*($schemes\S+)\s*$""", RegexOption.IGNORE_CASE)
    private val spaced = Regex("""^(.*?)\s+($schemes\S+)\s*$""", RegexOption.IGNORE_CASE)

    fun parse(reader: BufferedReader, problems: ProblemCollector, sink: (PlaylistEntry) -> Unit): Int {
        var group: String? = null
        var count = 0
        var lineNo = 0
        while (true) {
            val line = reader.readLine()?.trim()?.trimStart('\uFEFF') ?: break
            lineNo++
            if (line.isEmpty() || line.startsWith("//") || (line.startsWith("#") && !line.contains("://"))) continue
            if (line.endsWith("#genre#", ignoreCase = true)) {
                group = line.substringBeforeLast(',').trim().ifEmpty { null }
                continue
            }
            val match = named.matchEntire(line) ?: spaced.matchEntire(line)
            val name = match?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            val urls = (match?.groupValues?.get(2) ?: line).split('#').map { it.trim() }.filter { it.isNotEmpty() }
            for (url in urls) {
                val reason = StreamUrls.problem(url)
                if (reason != null) { problems.skip(lineNo, reason); continue }
                sink(PlaylistEntry(title = name ?: StreamUrls.titleFromUrl(url), url = url, group = group))
                count++
            }
        }
        return count
    }
}

/** XSPF (XML Shareable Playlist Format), including VLC `<vlc:option>` user-agent/referrer extensions. */
internal class XspfParser(private val newParser: () -> XmlPullParser) {
    fun parse(input: InputStream, problems: ProblemCollector, sink: (PlaylistEntry) -> Unit): Int {
        val parser = newParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null) // honours the XML declaration's encoding
        var count = 0
        var inTrack = false
        var location: String? = null
        var title: String? = null
        var image: String? = null
        var album: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        val text = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            val name = parser.name?.substringAfter(':')?.lowercase()
            when (event) {
                XmlPullParser.START_TAG -> {
                    text.setLength(0)
                    if (name == "track") {
                        inTrack = true
                        location = null; title = null; image = null; album = null; userAgent = null; referrer = null
                    }
                }
                XmlPullParser.TEXT -> text.append(parser.text)
                XmlPullParser.END_TAG -> if (inTrack) {
                    val value = text.toString().trim()
                    when (name) {
                        "location" -> if (location == null && value.isNotEmpty()) location = value
                        "title" -> title = value.ifEmpty { null }
                        "image" -> image = value.ifEmpty { null }
                        "album" -> album = value.ifEmpty { null }
                        "option" -> when {
                            value.startsWith("http-user-agent=", true) -> userAgent = value.substringAfter('=')
                            value.startsWith("http-referrer=", true) -> referrer = value.substringAfter('=')
                        }
                        "track" -> {
                            inTrack = false
                            val url = location
                            val reason = url?.let(StreamUrls::problem) ?: "track without <location>"
                            if (url == null || StreamUrls.problem(url) != null) {
                                problems.skip(parser.lineNumber, reason)
                            } else {
                                sink(PlaylistEntry(title = title ?: StreamUrls.titleFromUrl(url), url = url, group = album, logoUrl = image, userAgent = userAgent, referrer = referrer))
                                count++
                            }
                        }
                    }
                    text.setLength(0)
                }
            }
            event = parser.next()
        }
        return count
    }
}
