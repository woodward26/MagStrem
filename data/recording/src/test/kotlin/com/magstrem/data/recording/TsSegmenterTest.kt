package com.magstrem.data.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Uses real MPEG-TS produced by ffmpeg (H.264 + AAC), stored in test resources. */
class TsSegmenterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.getResourceAsStream("/ts/$name")!!.readBytes()

    private fun segment(bytes: ByteArray, target: Long = 2_000, chunk: Int = 7_001): List<TsSegment> {
        val out = mutableListOf<TsSegment>()
        val s = TsSegmenter(target) { out += it }
        var i = 0
        while (i < bytes.size) { val n = minOf(chunk, bytes.size - i); s.feed(bytes, i, n); i += n } // odd chunk sizes split packets
        s.finish()
        return out
    }

    @Test fun `cuts at keyframes into self-contained segments`() {
        val segs = segment(res("gop1s.ts"))
        // 12 s with 1 s GOPs and a 2 s target → about 6 segments, all starting at a keyframe.
        assertThat(segs.size).isIn(5..7)
        assertThat(segs.all { it.startsAtKeyframe }).isTrue()
        assertThat(segs.dropLast(1).all { it.durationMs in 1_900..2_100 }).isTrue()
        assertThat(segs.sumOf { it.durationMs }).isIn(11_000L..12_100L)
        segs.forEach { s ->
            assertThat(s.bytes.size % 188).isEqualTo(0)
            val firstPid = ((s.bytes[1].toInt() and 0x1F) shl 8) or (s.bytes[2].toInt() and 0xFF)
            assertThat(firstPid).isEqualTo(0) // PAT first, then PMT
        }
        assertThat(segs.map { it.sequence }).isEqualTo((0L until segs.size).toList())
    }

    @Test fun `keyframes are found from NAL units when the muxer sets no random-access flag`() {
        val bytes = res("gop1s.ts")
        for (i in bytes.indices step 188) {
            val afc = (bytes[i + 3].toInt() shr 4) and 3
            if ((afc == 2 || afc == 3) && bytes[i + 4] > 0) bytes[i + 5] = (bytes[i + 5].toInt() and 0xBF).toByte()
        }
        val segs = segment(bytes)
        assertThat(segs.size).isIn(5..7)
        assertThat(segs.all { it.startsAtKeyframe }).isTrue()
    }

    @Test fun `resynchronises after garbage and survives a misaligned start`() {
        val garbage = ByteArray(1_000) { 0x11 }
        val segs = segment(garbage + res("video_only_gop2s.ts"))
        assertThat(segs).isNotEmpty()
        assertThat(segs.all { it.startsAtKeyframe }).isTrue()
    }

    @Test fun `ring keeps a bounded window and writes a valid playlist`() {
        val dir = tmp.newFolder("ring")
        val ring = HlsRing(dir, maxDurationMs = 6_000, maxBytes = Long.MAX_VALUE)
        segment(res("gop1s.ts")).forEach(ring::add)
        assertThat(ring.durationMs).isAtMost(6_100L)
        val text = ring.playlist.readText()
        assertThat(text).startsWith("#EXTM3U")
        assertThat(text).doesNotContain("ENDLIST")
        val seq = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)!!.groupValues[1].toLong()
        assertThat(seq).isGreaterThan(0L) // oldest segments were evicted
        val listed = Regex("seg_\\d+\\.ts").findAll(text).map { it.value }.toSet()
        assertThat(dir.list()!!.filter { it.endsWith(".ts") }.toSet()).isEqualTo(listed) // evicted files deleted
        // Byte budget also bounds the window.
        val small = HlsRing(tmp.newFolder("small"), Long.MAX_VALUE, maxBytes = 100_000)
        segment(res("gop1s.ts")).forEach(small::add)
        assertThat(small.segmentCount).isAtLeast(3) // never below the minimum playable window
    }

    @Test fun `ffmpeg accepts the produced HLS as a valid stream`() {
        assumeTrue(File("/usr/bin/ffmpeg").canExecute())
        val dir = tmp.newFolder("hls")
        val ring = HlsRing(dir, Long.MAX_VALUE, Long.MAX_VALUE)
        segment(res("gop1s.ts")).forEach(ring::add)
        ring.end()
        val proc = ProcessBuilder("/usr/bin/ffmpeg", "-v", "error", "-i", ring.playlist.absolutePath, "-f", "null", "-")
            .redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        assertThat(proc.waitFor(60, TimeUnit.SECONDS)).isTrue()
        assertThat(proc.exitValue()).isEqualTo(0)
        assertThat(output.trim()).isEmpty() // decoding the whole playlist produced no errors
    }
}
