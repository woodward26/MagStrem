package com.magstrem.data.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayOutputStream

class TsPacketAlignerTest {
    private val ts = javaClass.getResource("/ts/gop1s.ts")!!.readBytes()

    private fun aligned(block: (TsPacketAligner) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        block(TsPacketAligner { b, off, len -> out.write(b, off, len) })
        return out.toByteArray()
    }

    @Test fun `odd-sized reads pass through unchanged`() {
        val out = aligned { a ->
            var i = 0
            var step = 1
            while (i < ts.size) { val n = minOf(step, ts.size - i); a.feed(ts, i, n); i += n; step = step * 7 % 1000 + 1 }
        }
        assertThat(out).isEqualTo(ts)
    }

    @Test fun `a dropped connection mid-packet does not corrupt the next stream`() {
        val cut = 188 * 100 + 77
        val out = aligned { a ->
            a.feed(ts, 0, cut)
            a.reset()
            a.feed(byteArrayOf(1, 2, 3)) // junk before the reconnected stream syncs
            a.feed(ts)
        }
        assertThat(out.size).isEqualTo(188 * 100 + ts.size)
        for (p in out.indices step 188) assertThat(out[p]).isEqualTo(0x47.toByte())
        assertThat(out.copyOfRange(188 * 100, out.size)).isEqualTo(ts)
    }

    @Test fun `garbage in the middle is skipped until sync returns`() {
        val junk = ByteArray(500) { 0x11 }
        val out = aligned { a -> a.feed(ts, 0, 188 * 10); a.feed(junk); a.feed(ts, 188 * 10, 188 * 10) }
        assertThat(out.size).isEqualTo(188 * 20)
        for (p in out.indices step 188) assertThat(out[p]).isEqualTo(0x47.toByte())
    }
}
