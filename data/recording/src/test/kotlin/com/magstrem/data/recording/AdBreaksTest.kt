package com.magstrem.data.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayOutputStream

class AdBreaksTest {
    private fun res(name: String) = javaClass.getResourceAsStream("/ts/$name")!!.readBytes()

    private fun scan(bytes: ByteArray, chunk: Int = 7_001): TsBreakSignals {
        val s = TsBreakScanner()
        var i = 0
        while (i < bytes.size) { val n = minOf(chunk, bytes.size - i); s.feed(bytes, i, n); i += n }
        return s.finish()
    }

    // breaks.ts (ffmpeg): 6 s programme, then black + silence at 6 s, 21 s and 36 s around two 15 s "ads", then 5 s
    // of programme. Black frames are keyframes, as an encoder makes them on a cut to black.

    @Test fun `black keyframes of a real recording are found`() {
        val s = scan(res("breaks.ts"))
        assertThat(s.keyframes.size).isAtLeast(30)
        val dark = s.darkMs()
        assertThat(dark).hasSize(3)
        listOf(6_000L, 21_000L, 36_000L).forEachIndexed { i, at -> assertThat(dark[i]).isIn(at - 100..at + 100) }
        assertThat(s.durationMs).isIn(41_000L..42_000L)
        assertThat(s.cues).isEmpty()
    }

    @Test fun `two ad-length spots between black and silence make one break`() {
        val s = scan(res("breaks.ts"))
        val silent = listOf(6_000L..6_600L, 21_000L..21_600L, 36_000L..36_600L)
        val found = AdBreakFinder.fromSignals(s.darkMs(), silent)
        assertThat(found.source).isEqualTo(AdBreakSource.PICTURE_AND_SOUND)
        assertThat(found.breaks).hasSize(1)
        assertThat(found.breaks[0].startMs).isIn(5_900L..6_100L)
        assertThat(found.breaks[0].endMs).isIn(35_900L..36_100L)
    }

    @Test fun `black without silence is not a boundary`() {
        val s = scan(res("breaks.ts"))
        assertThat(AdBreakFinder.fromSignals(s.darkMs(), listOf(21_000L..21_600L)).breaks).isEmpty()
        // Sound not checked: the picture alone decides, and says so.
        assertThat(AdBreakFinder.fromSignals(s.darkMs(), null).source).isEqualTo(AdBreakSource.PICTURE)
    }

    @Test fun `spot lengths`() {
        assertThat(AdBreakFinder.isSpot(15_000)).isTrue()
        assertThat(AdBreakFinder.isSpot(29_600)).isTrue()
        assertThat(AdBreakFinder.isSpot(12_000)).isFalse()
        assertThat(AdBreakFinder.isSpot(4_000)).isFalse()
        assertThat(AdBreakFinder.isSpot(300_000)).isFalse()
    }

    @Test fun `a lone spot or a programme cut is not a break`() {
        // One 30 s gap between two boundaries: a single spot is too little to call it a break.
        assertThat(AdBreakFinder.fromBoundaries(listOf(100_000, 130_000))).isEmpty()
        // Irregular gaps (scene changes in the programme).
        assertThat(AdBreakFinder.fromBoundaries(listOf(10_000, 22_000, 41_300, 53_900))).isEmpty()
        // Programme, then 30 + 15 + 15 s of spots, then programme again.
        assertThat(AdBreakFinder.fromBoundaries(listOf(10_000, 200_000, 230_000, 245_100, 260_000, 400_000)))
            .containsExactly(AdBreak(200_000, 260_000))
    }

    @Test fun `breaks file round trip`() {
        val scan = AdBreakScan(AdBreakSource.CUES, listOf(AdBreak(1_000, 61_000), AdBreak(600_000, 780_000)))
        assertThat(AdBreakFinder.decode(AdBreakFinder.encode(scan))).isEqualTo(scan)
        assertThat(AdBreakFinder.decode(AdBreakFinder.encode(AdBreakScan.NONE))).isEqualTo(AdBreakScan.NONE)
        assertThat(AdBreakFinder.decode("something else")).isNull()
        assertThat(AdBreakFinder.decode("magstrem-adbreaks 1\nsource CUES\n5 2\n")).isNull()
    }

    @Test fun `silence spans from decoded sound`() {
        val rate = 1_000
        val spans = SilenceSpans()
        val loud = FloatArray(500) { if (it % 2 == 0) 0.3f else -0.3f }
        spans.feed(0, loud, loud.size, 1, rate)
        spans.feed(500, FloatArray(400), 400, 1, rate) // 400 ms of silence
        spans.feed(900, loud, loud.size, 1, rate)
        spans.feed(1_400, FloatArray(100), 100, 1, rate) // 100 ms: too short
        spans.feed(1_500, ShortArray(1_000) { if (it % 2 == 0) 8_000 else -8_000 }, 1_000, 2, rate) // stereo, loud
        val out = spans.finish()
        assertThat(out).hasSize(1)
        assertThat(out[0].first).isEqualTo(500L)
        assertThat(out[0].last).isEqualTo(900L)
    }

    // SCTE-35 cues, in a stream built here: PAT, PMT (H.264 video on 0x100, SCTE-35 on 0x500), one video PES per
    // second, and splice_insert / time_signal sections.

    private val first = 900_000L // the first picture's PTS: 10 s

    @Test fun `splice_insert out with a duration, repeated, and an out closed by an in`() {
        val ts = stream(120) { sec ->
            when (sec) {
                25, 26, 27 -> listOf(spliceInsert(out = true, ptsAt(30), durationMs = 60_000)) // sent ahead, three times
                100 -> listOf(spliceInsert(out = true, ptsAt(100), durationMs = null))
                110 -> listOf(spliceInsert(out = false, ptsAt(110), durationMs = null))
                else -> emptyList()
            }
        }
        val s = scan(ts)
        val found = AdBreakFinder.fromCues(s.cues, s.durationMs)
        assertThat(found.source).isEqualTo(AdBreakSource.CUES)
        assertThat(found.breaks).containsExactly(AdBreak(30_000, 90_000), AdBreak(100_000, 110_000)).inOrder()
    }

    @Test fun `time_signal segmentation descriptors for a placement opportunity`() {
        val ts = stream(120) { sec ->
            when (sec) {
                40 -> listOf(timeSignal(ptsAt(40), type = 0x34, durationMs = 120_000))
                else -> emptyList()
            }
        }
        val s = scan(ts)
        assertThat(AdBreakFinder.fromCues(s.cues, s.durationMs).breaks).containsExactly(AdBreak(40_000, 160_000))
    }

    @Test fun `a programme start is not an ad cue`() {
        val ts = stream(60) { sec -> if (sec == 20) listOf(timeSignal(ptsAt(20), type = 0x10, durationMs = 30_000)) else emptyList() }
        val s = scan(ts)
        assertThat(AdBreakFinder.fromCues(s.cues, s.durationMs)).isEqualTo(AdBreakScan.NONE)
    }

    private fun ptsAt(sec: Int) = first + sec * 90_000L

    private fun stream(seconds: Int, cuesAt: (Int) -> List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(packet(0, section(byteArrayOf(0x00, 0xB0.toByte(), 13, 0, 1, 0xC1.toByte(), 0, 0, 0, 1, 0xF0.toByte(), 0x00, 0, 0, 0, 0))))
        out.write(packet(0x1000, section(byteArrayOf(
            0x02, 0xB0.toByte(), 23, 0, 1, 0xC1.toByte(), 0, 0, 0xE1.toByte(), 0x00, 0xF0.toByte(), 0x00,
            0x1B, 0xE1.toByte(), 0x00, 0xF0.toByte(), 0x00,
            0x86.toByte(), 0xE5.toByte(), 0x00, 0xF0.toByte(), 0x00,
            0, 0, 0, 0,
        ))))
        for (sec in 0 until seconds) {
            cuesAt(sec).forEach { out.write(packet(0x500, section(it))) }
            out.write(videoPes(ptsAt(sec)))
        }
        return out.toByteArray()
    }

    private fun section(s: ByteArray) = byteArrayOf(0) + s // pointer field

    private fun packet(pid: Int, payload: ByteArray): ByteArray {
        val p = ByteArray(188) { 0xFF.toByte() }
        p[0] = 0x47; p[1] = (0x40 or (pid shr 8)).toByte(); p[2] = pid.toByte(); p[3] = 0x10
        payload.copyInto(p, 4)
        return p
    }

    private fun videoPes(pts: Long): ByteArray {
        val pes = byteArrayOf(0, 0, 1, 0xE0.toByte(), 0, 0, 0x80.toByte(), 0x80.toByte(), 5) + ptsBytes(pts) + byteArrayOf(0, 0, 1, 0x65)
        val p = packet(0x100, pes)
        for (i in 4 + pes.size until 188) p[i] = 0x11
        return p
    }

    private fun ptsBytes(pts: Long) = byteArrayOf(
        (0x21 or ((pts shr 29).toInt() and 0x0E)).toByte(), (pts shr 22).toByte(),
        (((pts shr 14).toInt() and 0xFE) or 1).toByte(), (pts shr 7).toByte(), (((pts shl 1).toInt() and 0xFE) or 1).toByte(),
    )

    private fun time33(v: Long) = byteArrayOf((0xFE or ((v shr 32).toInt() and 1)).toByte(), (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private fun spliceSection(cmdType: Int, cmd: ByteArray, descriptors: ByteArray = ByteArray(0)): ByteArray {
        // protocol, encryption + pts_adjustment (5 bytes), cw_index, tier (0xFFF) + command length, command type
        val body = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0xFF.toByte(), (0xF0 or (cmd.size shr 8)).toByte(), cmd.size.toByte(), cmdType.toByte()) +
            cmd + byteArrayOf((descriptors.size shr 8).toByte(), descriptors.size.toByte()) + descriptors + byteArrayOf(0, 0, 0, 0)
        return byteArrayOf(0xFC.toByte(), (0x30 or (body.size shr 8)).toByte(), body.size.toByte()) + body
    }

    private fun spliceInsert(out: Boolean, pts: Long, durationMs: Long?): ByteArray {
        val flags = (if (out) 0x80 else 0) or 0x40 or (if (durationMs != null) 0x20 else 0) or 0x0F
        var cmd = byteArrayOf(0, 0, 0, 1, 0x7F, flags.toByte()) + time33(pts)
        if (durationMs != null) cmd += time33(durationMs * 90).also { it[0] = (it[0].toInt() or 0x80).toByte() }
        cmd += byteArrayOf(0, 1, 0, 0)
        return spliceSection(0x05, cmd)
    }

    private fun timeSignal(pts: Long, type: Int, durationMs: Long): ByteArray {
        val d = durationMs * 90
        val body = byteArrayOf(0x43, 0x55, 0x45, 0x49, 0, 0, 0, 2, 0x7F, 0xFF.toByte(),
            (d shr 32).toByte(), (d shr 24).toByte(), (d shr 16).toByte(), (d shr 8).toByte(), d.toByte(),
            0, 0, type.toByte(), 0, 0, 0, 0)
        return spliceSection(0x06, time33(pts), byteArrayOf(0x02, body.size.toByte()) + body)
    }
}
