package com.magstrem.data.xmltv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgProgramme
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream

class XmltvParserTest {
    private val parser = XmltvParser { KXmlParser() }

    private val xml = """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <tv generator-info-name="test">
          <channel id="BBCOne.uk"><display-name>BBC One</display-name><display-name lang="en">BBC 1</display-name><icon src="http://l/bbc1.png"/></channel>
          <channel><display-name>No id</display-name></channel>
          <programme start="20261106200000 +0000" stop="20261106210000 +0000" channel="BBCOne.uk">
            <title lang="fr">Le Show</title><title lang="en">The Show</title>
            <sub-title>Pilot</sub-title><desc><![CDATA[A <great> show & more]]></desc>
            <category>Drama</category><category>Drama</category>
            <episode-num system="xmltv_ns">0.4.0/1</episode-num><new/>
          </programme>
          <programme start="20261106210000 +0100" channel="BBCOne.uk"><title>No stop</title></programme>
          <programme start="20261106210000 +0000" stop="20261106220000 +0000" channel="BBCOne.uk"><title>Next</title></programme>
          <programme start="20200101000000" stop="20200101010000" channel="BBCOne.uk"><title>Ancient</title></programme>
          <programme start="garbage" channel="BBCOne.uk"><title>Bad</title></programme>
        </tv>"""

    private fun run(bytes: ByteArray, window: XmltvParser.Window? = null, shift: Int = 0, lang: String? = null): Triple<XmltvParser.Report, List<EpgChannel>, List<EpgProgramme>> {
        val ch = mutableListOf<EpgChannel>()
        val pr = mutableListOf<EpgProgramme>()
        val report = parser.parse(ByteArrayInputStream(bytes), window, shift, lang, { ch += it }, { pr += it })
        return Triple(report, ch, pr)
    }

    private fun t(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun `parses channels and programmes`() {
        val (report, channels, programmes) = run(xml.toByteArray(), lang = "en")
        assertThat(channels.single().displayNames).containsExactly("BBC One", "BBC 1").inOrder()
        assertThat(channels.single().iconUrl).isEqualTo("http://l/bbc1.png")
        assertThat(report.malformed).isEqualTo(2) // channel without id + garbage start

        val show = programmes.first { it.subTitle == "Pilot" }
        assertThat(show.title).isEqualTo("The Show")
        assertThat(show.description).isEqualTo("A <great> show & more")
        assertThat(show.categories).containsExactly("Drama")
        assertThat(show.episodeNumber).isEqualTo("S1 E5")
        assertThat(show.isNew).isTrue()
        assertThat(show.startMillis).isEqualTo(t("2026-11-06T20:00:00Z"))
    }

    @Test fun `offsets, missing stop and window filtering`() {
        val window = XmltvParser.Window(t("2026-11-06T00:00:00Z"), t("2026-11-08T00:00:00Z"))
        val (report, _, programmes) = run(xml.toByteArray(), window)
        assertThat(programmes.map { it.title }).doesNotContain("Ancient")
        assertThat(report.outsideWindow).isEqualTo(1)
        val noStop = programmes.first { it.title == "No stop" }
        assertThat(noStop.startMillis).isEqualTo(t("2026-11-06T20:00:00Z")) // +0100 offset applied
        assertThat(noStop.stopMillis).isEqualTo(t("2026-11-06T21:00:00Z"))  // next programme's start
    }

    @Test fun `gzip input and time shift`() {
        val gz = ByteArrayOutputStream().also { GZIPOutputStream(it).use { z -> z.write(xml.toByteArray()) } }.toByteArray()
        val (_, _, programmes) = run(gz, shift = 60)
        assertThat(programmes.first { it.title == "Next" }.startMillis).isEqualTo(t("2026-11-06T22:00:00Z"))
    }

    @Test fun `time formats`() {
        assertThat(XmltvParser.parseTime("202611062130 -0500")).isEqualTo(t("2026-11-07T02:30:00Z"))
        assertThat(XmltvParser.parseTime("20261106213000+0000")).isEqualTo(t("2026-11-06T21:30:00Z"))
        assertThat(XmltvParser.parseTime("2026")).isNull()
        assertThat(XmltvParser.formatXmltvNs(".11.")).isEqualTo("E12")
    }
}
