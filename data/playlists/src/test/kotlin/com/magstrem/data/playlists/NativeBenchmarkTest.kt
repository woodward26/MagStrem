package com.magstrem.data.playlists

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.nativecore.NativeBridge
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.File

/**
 * Kotlin against native on this machine (not a TV): a 100,001-line M3U (50,000 channels) streamed from a file, three
 * timed runs each after a warm-up, the best kept, entries built in full by both. Times go to build/benchmark/m3u.txt.
 * Reported, not asserted: machine speed varies.
 */
class NativeBenchmarkTest {
    @Test fun `playlist reading time, Kotlin and native`() {
        assumeTrue(NativeBridge.available)
        val groups = listOf("News", "Sports", "Movies", "Kids", "Music", "Documentary", "Entertainment", "Regional")
        val f = File.createTempFile("bench", ".m3u").apply { deleteOnExit() }
        f.bufferedWriter().use { w ->
            w.write("#EXTM3U url-tvg=\"http://example.invalid/guide.xml\"\n")
            for (i in 0 until 50_000) {
                w.write("#EXTINF:-1 tvg-id=\"ch$i.example\" tvg-name=\"Channel $i\" tvg-logo=\"http://example.invalid/logos/$i.png\" group-title=\"${groups[i % 8]}\",Channel $i HD\n")
                w.write("http://example.invalid/live/user/pass/$i.ts\n")
            }
        }
        fun run(native: Boolean): Pair<Long, Int> {
            var n = 0
            val p = PlaylistParser(useNative = native) { KXmlParser() }
            val t = System.nanoTime()
            val report = f.inputStream().buffered(64 * 1024).use { p.parse(it, "bench.m3u") { n++ } }
            check(report.engine == if (native) "native" else "kotlin")
            return (System.nanoTime() - t) / 1_000_000 to n
        }
        run(false); run(true)
        val kotlin = (1..3).map { run(false) }
        val native = (1..3).map { run(true) }
        assertThat(native.first().second).isEqualTo(50_000)
        assertThat(kotlin.first().second).isEqualTo(50_000)
        val k = kotlin.minOf { it.first }
        val nv = native.minOf { it.first }
        val line = "M3U 100,001 lines (50,000 entries), ${f.length() / 1_048_576} MB: Kotlin $k ms, native $nv ms (${"%.1f".format(k.toDouble() / nv)}x)"
        File("build/benchmark").mkdirs()
        File("build/benchmark/m3u.txt").writeText(line + "\n")
        println(line)
    }
}
