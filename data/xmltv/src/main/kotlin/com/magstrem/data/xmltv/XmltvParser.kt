package com.magstrem.data.xmltv

import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgProgramme
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/**
 * Streaming XMLTV parser (pull-based, constant memory per element).
 *
 *  - Transparently gunzips `.xml.gz` content by sniffing the gzip magic bytes.
 *  - Parses XMLTV timestamps (`yyyyMMddHHmm[ss] [±HHMM]`); missing offsets are UTC per the XMLTV DTD.
 *  - [timeShiftMinutes] corrects providers that publish wrong offsets.
 *  - Programmes outside [window] are skipped before allocation of the model object.
 *  - Programmes without `stop` get the next programme's start on the same channel.
 *
 * Blocking: call on an IO dispatcher.
 */
class XmltvParser(private val newParser: () -> XmlPullParser) {

    data class Window(val fromMillis: Long, val toMillis: Long)

    data class Report(
        val channels: Int,
        val programmes: Int,
        val outsideWindow: Int,
        val malformed: Int,
    )

    fun parse(
        input: InputStream,
        window: Window? = null,
        timeShiftMinutes: Int = 0,
        preferredLanguage: String? = null,
        onChannel: (EpgChannel) -> Unit,
        onProgramme: (EpgProgramme) -> Unit,
    ): Report {
        val parser = newParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(maybeGunzip(input), null)

        val shiftMillis = timeShiftMinutes * 60_000L
        var channels = 0
        var programmes = 0
        var outside = 0
        var malformed = 0
        val openEnded = HashMap<String, EpgProgramme>()

        fun emit(p: EpgProgramme) {
            if (window != null && (p.stopMillis <= window.fromMillis || p.startMillis >= window.toMillis)) {
                outside++
            } else {
                onProgramme(p)
                programmes++
            }
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "channel" -> {
                        val ch = readChannel(parser)
                        if (ch == null) malformed++ else { onChannel(ch); channels++ }
                    }
                    "programme" -> {
                        val start = parseTime(parser.getAttributeValue(null, "start"))?.plus(shiftMillis)
                        val stop = parseTime(parser.getAttributeValue(null, "stop"))?.plus(shiftMillis)
                        val channelId = parser.getAttributeValue(null, "channel")?.trim()
                        // Cheap pre-filter: skip parsing the body of programmes clearly outside the window.
                        val clearlyOutside = window != null && start != null && stop != null &&
                            (stop <= window.fromMillis || start >= window.toMillis)
                        if (start == null || channelId.isNullOrEmpty() || (stop != null && stop <= start)) {
                            malformed++
                            skipElement(parser)
                        } else if (clearlyOutside) {
                            outside++
                            skipElement(parser)
                        } else {
                            val body = readProgrammeBody(parser, preferredLanguage)
                            if (body.title == null) {
                                malformed++
                            } else {
                                openEnded.remove(channelId)?.let { prev ->
                                    emit(prev.copy(stopMillis = maxOf(start, prev.startMillis + 60_000)))
                                }
                                val p = EpgProgramme(
                                    channelId = channelId,
                                    startMillis = start,
                                    stopMillis = stop ?: start,
                                    title = body.title!!,
                                    subTitle = body.subTitle,
                                    description = body.description,
                                    categories = body.categories,
                                    episodeNumber = body.episode,
                                    iconUrl = body.icon,
                                    isLive = body.live,
                                    isNew = body.new,
                                )
                                if (stop == null) openEnded[channelId] = p else emit(p)
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        // No following programme: assume a conservative one hour.
        openEnded.values.forEach { emit(it.copy(stopMillis = it.startMillis + 3_600_000)) }
        return Report(channels, programmes, outside, malformed)
    }

    private fun readChannel(parser: XmlPullParser): EpgChannel? {
        val id = parser.getAttributeValue(null, "id")?.trim()
        val names = mutableListOf<String>()
        var icon: String? = null
        val depth = parser.depth
        while (true) {
            val e = parser.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && parser.depth == depth)) break
            if (e != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "display-name" -> readText(parser).takeIf { it.isNotEmpty() }?.let(names::add)
                "icon" -> icon = icon ?: parser.getAttributeValue(null, "src")
            }
        }
        if (id.isNullOrEmpty()) return null
        return EpgChannel(id, names.distinct(), icon)
    }

    private class Body {
        var title: String? = null
        var titleLangMatched = false
        var subTitle: String? = null
        var description: String? = null
        val categories = mutableListOf<String>()
        var episode: String? = null
        var icon: String? = null
        var live = false
        var new = false
    }

    private fun readProgrammeBody(parser: XmlPullParser, lang: String?): Body {
        val b = Body()
        val depth = parser.depth
        while (true) {
            val e = parser.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && parser.depth == depth)) break
            if (e != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "title" -> {
                    val l = parser.getAttributeValue(null, "lang")
                    val text = readText(parser)
                    val matches = lang != null && l.equals(lang, ignoreCase = true)
                    if (text.isNotEmpty() && (b.title == null || (matches && !b.titleLangMatched))) {
                        b.title = text
                        b.titleLangMatched = matches
                    }
                }
                "sub-title" -> b.subTitle = b.subTitle ?: readText(parser).ifEmpty { null }
                "desc" -> b.description = b.description ?: readText(parser).ifEmpty { null }
                "category" -> readText(parser).takeIf { it.isNotEmpty() }?.let { if (it !in b.categories) b.categories += it }
                "episode-num" -> {
                    val system = parser.getAttributeValue(null, "system")
                    val text = readText(parser)
                    val formatted = if (system == "xmltv_ns") formatXmltvNs(text) else text.ifEmpty { null }
                    if (b.episode == null || system == "onscreen") b.episode = formatted ?: b.episode
                }
                "icon" -> b.icon = b.icon ?: parser.getAttributeValue(null, "src")
                "live" -> b.live = true
                "new", "premiere" -> b.new = true
            }
        }
        return b
    }

    private fun readText(parser: XmlPullParser): String {
        val sb = StringBuilder()
        val depth = parser.depth
        while (true) {
            val e = parser.next()
            if (e == XmlPullParser.TEXT || e == XmlPullParser.CDSECT) sb.append(parser.text)
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && parser.depth == depth)) break
        }
        return sb.toString().trim()
    }

    private fun skipElement(parser: XmlPullParser) {
        val depth = parser.depth
        while (true) {
            val e = parser.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && parser.depth == depth)) return
        }
    }

    companion object {
        private val GZIP_MAGIC = byteArrayOf(0x1f, 0x8b.toByte())

        fun maybeGunzip(input: InputStream): InputStream {
            val buffered = if (input.markSupported()) input else BufferedInputStream(input, 64 * 1024)
            buffered.mark(2)
            val head = ByteArray(2)
            val n = buffered.readNBytes(head, 0, 2)
            buffered.reset()
            return if (n == 2 && head.contentEquals(GZIP_MAGIC)) BufferedInputStream(GZIPInputStream(buffered, 64 * 1024), 64 * 1024) else buffered
        }

        /** `20261106213000 +0100`, `202611062130 -0500`, `20261106213000+0000`, `20261106213000` (UTC). */
        fun parseTime(raw: String?): Long? {
            val s = raw?.trim() ?: return null
            var i = 0
            while (i < s.length && s[i].isDigit()) i++
            val digits = s.substring(0, i)
            if (digits.length < 12) return null
            return try {
                val ldt = LocalDateTime.of(
                    digits.substring(0, 4).toInt(), digits.substring(4, 6).toInt(), digits.substring(6, 8).toInt(),
                    digits.substring(8, 10).toInt(), digits.substring(10, 12).toInt(),
                    if (digits.length >= 14) digits.substring(12, 14).toInt() else 0,
                )
                val rest = s.substring(i).trim()
                val offset = if (rest.length >= 5 && (rest[0] == '+' || rest[0] == '-')) {
                    val sign = if (rest[0] == '-') -1 else 1
                    val hh = rest.substring(1, 3).toInt()
                    val mm = rest.substring(3, 5).toInt()
                    ZoneOffset.ofTotalSeconds(sign * (hh * 3600 + mm * 60))
                } else ZoneOffset.UTC
                ldt.toInstant(offset).toEpochMilli()
            } catch (_: RuntimeException) {
                null
            }
        }

        /** xmltv_ns is zero-based "season.episode.part" with optional "/total": "0.4.0/1" → "S1 E5". */
        fun formatXmltvNs(raw: String): String? {
            val parts = raw.split('.')
            if (parts.size < 2) return null
            val season = parts[0].substringBefore('/').trim().toIntOrNull()?.plus(1)
            val episode = parts[1].substringBefore('/').trim().toIntOrNull()?.plus(1)
            return when {
                season != null && episode != null -> "S$season E$episode"
                episode != null -> "E$episode"
                season != null -> "S$season"
                else -> null
            }
        }
    }
}
