package com.magstrem.data.playlists

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.InputStream

/** A 300,000-entry M3U (generated, never in memory) parsed within the module's 96 MB test heap. */
class PlaylistScaleTest {
    private class GeneratedM3u(private val entries: Int) : InputStream() {
        private var chunk = "#EXTM3U url-tvg=\"http://epg.example/guide.xml.gz\"\n".toByteArray()
        private var pos = 0
        private var i = 0
        var bytes = 0L
        private fun next(): Boolean {
            if (i >= entries) return false
            val sb = StringBuilder(64 * 1024)
            repeat(200) {
                if (i < entries) {
                    sb.append("#EXTINF:-1 tvg-id=\"ch$i.tv\" tvg-name=\"Channel $i\" tvg-logo=\"http://logo.example/$i.png\" group-title=\"Group ${i % 300}\",Channel $i FHD\n")
                    sb.append("http://provider.example/live/user/pass/$i.ts\n")
                    i++
                }
            }
            chunk = sb.toString().toByteArray(); pos = 0
            return true
        }
        override fun read(): Int { while (pos >= chunk.size) if (!next()) return -1; bytes++; return chunk[pos++].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (pos >= chunk.size) if (!next()) return -1
            val n = minOf(len, chunk.size - pos); System.arraycopy(chunk, pos, b, off, n); pos += n; bytes += n; return n
        }
    }

    @Test fun `300k channels stream through a 96 MB heap`() {
        val input = GeneratedM3u(300_000)
        var n = 0
        val t0 = System.nanoTime()
        PlaylistParser { KXmlParser() }.parse(input, "big.m3u") { n++ }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("M3U scale: $n entries, ${input.bytes / (1024 * 1024)} MB in ${ms} ms (${n * 1000L / maxOf(ms, 1)} entries/s)")
        assertThat(n).isEqualTo(300_000)
    }
}
