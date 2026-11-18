package com.magstrem.data.xmltv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.nativecore.NativeBridge
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.File

/**
 * Kotlin against native on this machine (not a TV): a 150,000-programme guide (about 60 MB) streamed from a file,
 * three timed runs each after a warm-up, the best kept. Both must read the same number of programmes; the times go to
 * build/benchmark/xmltv.txt. Reported, not asserted: machine speed varies.
 */
class NativeBenchmarkTest {
    @Test fun `guide reading time, Kotlin and native`() {
        assumeTrue(NativeBridge.available)
        val f = File.createTempFile("bench", ".xml").apply { deleteOnExit() }
        f.bufferedWriter().use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
            val channels = 150_000 / 48
            for (c in 0 until channels) w.write("  <channel id=\"ch$c.example\"><display-name>Channel $c</display-name><icon src=\"http://example.invalid/logos/$c.png\"/></channel>\n")
            for (c in 0 until channels) for (p in 0 until 48) {
                val h = p / 2
                val m = if (p % 2 == 0) "00" else "30"
                val stop = if (p % 2 == 0) "%02d29".format(h) else "%02d59".format(h)
                w.write("  <programme start=\"20261118%02d${m}00 +0000\" stop=\"20261118${stop}00 +0000\" channel=\"ch$c.example\"><title lang=\"en\">Programme $p on channel $c</title><desc lang=\"en\">A made-up programme for measuring how fast this TV reads a guide. It has a description of a usual length, with a few sentences about the episode, its guests and what happens in it.</desc><category lang=\"en\">News</category></programme>\n".format(h))
            }
            w.write("</tv>\n")
        }
        fun run(native: Boolean): Pair<Long, Int> {
            var n = 0
            val p = XmltvParser(useNative = native) { KXmlParser() }
            val t = System.nanoTime()
            f.inputStream().buffered(64 * 1024).use { p.parse(it, onChannel = {}, onProgramme = { n++ }) }
            return (System.nanoTime() - t) / 1_000_000 to n
        }
        run(false); run(true) // warm-up
        val kotlin = (1..3).map { run(false) }
        val native = (1..3).map { run(true) }
        assertThat(native.first().second).isEqualTo(kotlin.first().second)
        val k = kotlin.minOf { it.first }
        val nv = native.minOf { it.first }
        val line = "XMLTV ${kotlin.first().second} programmes, ${f.length() / 1_048_576} MB: Kotlin $k ms, native $nv ms (${"%.1f".format(k.toDouble() / nv)}x)"
        File("build/benchmark").mkdirs()
        File("build/benchmark/xmltv.txt").writeText(line + "\n")
        println(line)
    }
}
