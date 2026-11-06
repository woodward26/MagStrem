package com.magstrem.data.playlists

import com.magstrem.core.model.ParseReport
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.model.PlaylistFormat
import com.magstrem.core.model.PlaylistHeader
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction

/**
 * Entry point for every playlist format. Blocking and CPU/IO bound: call it on an IO dispatcher.
 * Entries are pushed to [sink] as they are parsed (no full in-memory list), so callers can persist
 * in batches while parsing a 100k-channel file.
 *
 * @param newXmlParser supplies an XmlPullParser (Android: `Xml.newPullParser()`; JVM tests: kxml2).
 */
class PlaylistParser(private val newXmlParser: () -> XmlPullParser) {

    fun parse(input: InputStream, nameHint: String? = null, sink: (PlaylistEntry) -> Unit): ParseReport {
        val stream = if (input.markSupported()) input else BufferedInputStream(input, BUFFER)
        stream.mark(SNIFF_BYTES)
        val sample = ByteArray(SNIFF_BYTES)
        val read = stream.readNBytes(sample, 0, SNIFF_BYTES)
        stream.reset()

        val detection = CharsetDetector.detect(sample, read)
        val head = String(sample, detection.bomLength, (read - detection.bomLength).coerceAtLeast(0), detection.charset)
        val format = PlaylistFormatDetector.detect(head, nameHint)
        val problems = ProblemCollector()

        if (format == PlaylistFormat.XSPF) {
            val count = XspfParser(newXmlParser).parse(stream, problems, sink)
            return ParseReport(format, "xml", PlaylistHeader(), count, problems.skipped, problems.problems)
        }

        stream.skip(detection.bomLength.toLong())
        val decoder = detection.charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val reader = BufferedReader(InputStreamReader(stream, decoder), BUFFER)

        var header = PlaylistHeader()
        val count = when (format) {
            PlaylistFormat.M3U -> M3uParser().parse(reader, problems, sink).also { header = it.header }.count
            PlaylistFormat.PLS -> PlsParser().parse(reader, problems, sink)
            PlaylistFormat.TXT -> TxtParser().parse(reader, problems, sink)
            PlaylistFormat.XSPF -> error("handled above")
        }
        return ParseReport(format, detection.charset.name(), header, count, problems.skipped, problems.problems)
    }

    private companion object {
        const val SNIFF_BYTES = 16 * 1024
        const val BUFFER = 64 * 1024
    }
}
