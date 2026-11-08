package com.magstrem.data.xmltv

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.zip.GZIPOutputStream

/**
 * Memory/throughput baseline: a generated guide far larger than this test JVM's heap (the module's tests run
 * with -Xmx96m, see build.gradle.kts) must stream through without OutOfMemoryError. Numbers are printed for
 * docs/PERFORMANCE.md; they are host numbers, not TV numbers.
 */
class XmltvScaleTest {
    /** Lazily generated XMLTV: [channels] channels × [perChannel] programmes; never held in memory. */
    private class GeneratedGuide(private val channels: Int, private val perChannel: Int) : InputStream() {
        private var chunk = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><tv>".toByteArray()
        private var pos = 0
        private var c = 0
        private var p = 0
        private var stage = 0 // 0 channels, 1 programmes, 2 end, 3 done
        var bytes = 0L

        private fun next(): Boolean {
            val sb = StringBuilder(4096)
            when (stage) {
                0 -> { repeat(500) { if (c < channels) { sb.append("<channel id=\"ch$c.tv\"><display-name>Channel $c HD</display-name><icon src=\"http://logo/$c.png\"/></channel>"); c++ } }
                    if (c >= channels) { stage = 1; c = 0 } }
                1 -> {
                    repeat(200) {
                        if (c < channels) {
                            val h = p * 30
                            sb.append("<programme start=\"2026110${1 + h / 1440}").append("%02d%02d00 +0000".format((h / 60) % 24, h % 60))
                                .append("\" stop=\"2026110${1 + (h + 30) / 1440}").append("%02d%02d00 +0000".format(((h + 30) / 60) % 24, (h + 30) % 60))
                                .append("\" channel=\"ch$c.tv\"><title lang=\"en\">Programme $p on $c</title><sub-title>Part $p</sub-title>")
                                .append("<desc lang=\"en\">A fairly ordinary description of the programme so that each entry has a realistic size.</desc>")
                                .append("<category>News</category><episode-num system=\"xmltv_ns\">0.$p.0/1</episode-num></programme>")
                            if (++p >= perChannel) { p = 0; c++ }
                        }
                    }
                    if (c >= channels) stage = 2
                }
                2 -> { sb.append("</tv>"); stage = 3 }
                else -> return false
            }
            chunk = sb.toString().toByteArray(); pos = 0
            return true
        }

        override fun read(): Int {
            while (pos >= chunk.size) if (!next()) return -1
            bytes++
            return chunk[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (pos >= chunk.size) if (!next()) return -1
            val n = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, n)
            pos += n; bytes += n
            return n
        }
    }

    @Test fun `one million programmes stream through a 96 MB heap`() {
        val guide = GeneratedGuide(channels = 5_000, perChannel = 200)
        var programmes = 0L
        var channels = 0
        val t0 = System.nanoTime()
        val report = XmltvParser { KXmlParser() }.parse(guide, onChannel = { channels++ }, onProgramme = { programmes++ })
        val ms = (System.nanoTime() - t0) / 1_000_000
        val mb = guide.bytes / (1024 * 1024)
        println("XMLTV scale: $channels channels, $programmes programmes, $mb MB in ${ms} ms (${programmes * 1000 / maxOf(ms, 1)} programmes/s), max heap ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} MB")
        assertThat(report.programmes).isEqualTo(1_000_000)
        assertThat(channels).isEqualTo(5_000)
        assertThat(mb).isGreaterThan(Runtime.getRuntime().maxMemory() / (1024 * 1024)) // the input is bigger than the heap
    }

    @Test fun `gzipped guides also stream`() {
        // Compress on a producer thread straight into the parser; neither side holds the whole file.
        val pipeIn = PipedInputStream(1 shl 16)
        val pipeOut = PipedOutputStream(pipeIn)
        val producer = Thread { GZIPOutputStream(pipeOut, 1 shl 16).use { gz -> GeneratedGuide(2_000, 100).copyTo(gz, 1 shl 16) } }.apply { start() }
        var programmes = 0
        XmltvParser { KXmlParser() }.parse(pipeIn, onChannel = {}, onProgramme = { programmes++ })
        producer.join()
        assertThat(programmes).isEqualTo(200_000)
    }

}
