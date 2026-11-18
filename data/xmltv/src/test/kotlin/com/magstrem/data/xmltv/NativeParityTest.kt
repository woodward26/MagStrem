package com.magstrem.data.xmltv

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.nativecore.NativeBridge
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import kotlin.random.Random

/**
 * The native XMLTV parser gives exactly what the Kotlin parser gives: 300 seeded random guides (offsets of every
 * form, missing and bad times, programmes without a stop, several titles in several languages, CDATA, entities,
 * nested and empty elements, episode numbers in both systems, line breaks inside text) with a random window, time shift
 * and preferred language, compared channel by channel and programme by programme, with the report.
 */
class NativeParityTest {
    private val native = XmltvParser(useNative = true) { KXmlParser() }
    private val kotlin = XmltvParser(useNative = false) { KXmlParser() }

    private data class Out(val report: XmltvParser.Report, val channels: List<EpgChannel>, val programmes: List<EpgProgramme>)

    private fun parse(p: XmltvParser, xml: String, window: XmltvParser.Window?, shift: Int, lang: String?): Out {
        val ch = ArrayList<EpgChannel>()
        val pr = ArrayList<EpgProgramme>()
        val r = p.parse(xml.byteInputStream(), window, shift, lang, { ch += it }, { pr += it })
        return Out(r, ch, pr)
    }

    @Test fun `the engine that ran is the expected one, and a non-UTF-8 guide uses the Kotlin parser`() {
        val xml = """<tv><channel id="a"><display-name>A</display-name></channel></tv>"""
        val r = parse(native, xml, null, 0, null).report
        assertThat(r.engine).isEqualTo(System.getProperty("magstrem.expect.engine") ?: "native")
        val latin = """<?xml version="1.0" encoding="ISO-8859-1"?><tv><channel id="a"><display-name>Caf""" + "é" + "</display-name></channel></tv>"
        val out = native.parse(latin.toByteArray(Charsets.ISO_8859_1).inputStream(), null, 0, null, {}, {})
        assertThat(out.engine).isEqualTo("kotlin")
    }

    private val offsets = listOf("", " +0000", " -0500", " +0100", "+0230", " +01", " -1130", " +ab00")
    private val titles = listOf(
        """<title lang="en">News &amp; Weather</title>""", """<title lang="cy">Newyddion</title>""", """<title>Plain</title>""",
        """<title lang="EN"><![CDATA[Cdata <b>title</b>]]></title>""", """<title></title>""", """<title lang="de">  Spaced  </title>""",
        """<title>Line\nbreak</title>""", "<title>CR\r\nLF</title>", """<title>&#233;t&#xE9; &lt;3</title>""",
    )
    private val extras = listOf(
        "<sub-title>Part one</sub-title>", "<sub-title></sub-title>", "<desc>A description.\nSecond line.</desc>", "<desc><![CDATA[x < y]]> and z</desc>",
        "<category>News</category>", "<category>News</category>", "<category>Sport</category>", """<episode-num system="xmltv_ns">0.4.0/1</episode-num>""",
        """<episode-num system="onscreen">S01E05</episode-num>""", """<episode-num system="xmltv_ns">.2.</episode-num>""", """<episode-num system="dd_progid">EP1</episode-num>""",
        """<icon src="http://i/1.png"/>""", "<live/>", "<new/>", "<premiere>today</premiere>", """<credits><actor>A</actor><icon src="http://i/nested.png"/></credits>""",
        """<rating system="x"><value>12</value></rating>""", "<!-- comment -->",
    )

    private fun time(r: Random, base: Long): String {
        val t = java.time.Instant.ofEpochMilli(base + r.nextLong(-3, 30) * 30 * 60_000L).atZone(java.time.ZoneOffset.UTC)
        val f = if (r.nextInt(5) == 0) "yyyyMMddHHmm" else "yyyyMMddHHmmss"
        return java.time.format.DateTimeFormatter.ofPattern(f).format(t) + offsets.random(r)
    }

    private fun guide(r: Random, base: Long): String {
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8"?>""").append("\n<!DOCTYPE tv SYSTEM \"xmltv.dtd\">\n<tv generator-info-name=\"fuzz\">\n")
        val ids = (0 until r.nextInt(1, 6)).map { "ch$it.example" }
        ids.forEach { id ->
            when (r.nextInt(5)) {
                0 -> sb.append("""<channel id=" $id "/>""")
                1 -> sb.append("""<channel><display-name>No id</display-name></channel>""")
                else -> sb.append("""<channel id="$id"><display-name>Name $id</display-name><display-name>Name $id</display-name><display-name lang="x">Alt &amp; co</display-name><icon src="http://l/$id.png"/></channel>""")
            }
            sb.append('\n')
        }
        repeat(r.nextInt(0, 60)) {
            val ch = if (r.nextInt(15) == 0) "" else ids.random(r)
            val start = if (r.nextInt(20) == 0) "garbage" else time(r, base)
            val stop = when (r.nextInt(6)) { 0 -> null; 1 -> start; else -> time(r, base) }
            sb.append("""<programme start="$start"""").append(if (stop != null) """ stop="$stop"""" else "").append(""" channel="$ch">""")
            repeat(r.nextInt(0, 3)) { sb.append(titles.random(r)) }
            repeat(r.nextInt(0, 6)) { sb.append(extras.random(r)) }
            sb.append("</programme>\n")
            if (r.nextInt(25) == 0) sb.append("""<programme start="${time(r, base)}" channel="${ids.random(r)}"/>""").append('\n')
        }
        sb.append("</tv>\n")
        return sb.toString()
    }

    private fun sorted(ps: List<EpgProgramme>) = ps.sortedWith(compareBy({ it.channelId }, { it.startMillis }, { it.title }, { it.stopMillis }))

    @Test fun `300 random guides - native and Kotlin give the same channels, programmes and report`() {
        assumeTrue("native library not available in this run", NativeBridge.available)
        val base = 1_793_998_800_000L
        var programmes = 0
        for (seed in 0 until 300) {
            val r = Random(seed)
            val xml = guide(r, base)
            val window = if (r.nextBoolean()) XmltvParser.Window(base, base + r.nextLong(1, 12) * 3_600_000L) else null
            val shift = listOf(0, 0, 30, -60).random(r)
            val lang = listOf(null, "en", "cy").random(r)
            val n = parse(native, xml, window, shift, lang)
            val k = parse(kotlin, xml, window, shift, lang)
            assertWithMessage("seed $seed engine").that(n.report.engine).isEqualTo("native")
            assertWithMessage("seed $seed report\n$xml").that(n.report.copy(engine = "kotlin")).isEqualTo(k.report)
            assertWithMessage("seed $seed channels\n$xml").that(n.channels).containsExactlyElementsIn(k.channels).inOrder()
            // Programmes closed at the end (no stop, no next programme) come in hash order in Kotlin: compare as sets in order of time.
            assertWithMessage("seed $seed programmes\n$xml").that(sorted(n.programmes)).containsExactlyElementsIn(sorted(k.programmes)).inOrder()
            programmes += n.programmes.size
        }
        assertThat(programmes).isAtLeast(1_500) // the corpus really exercised programmes (1,814 with these seeds)
    }
}
