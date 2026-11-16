package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpscShortRingTest {
    @Test fun `reads back what was written, in order, across the wrap`() {
        val ring = SpscShortRing(8)
        val out = ShortArray(8)
        ring.write(shortArrayOf(1, 2, 3, 4, 5, 6))
        assertThat(ring.read(out)).isEqualTo(6)
        ring.write(shortArrayOf(7, 8, 9, 10))
        assertThat(ring.read(out)).isEqualTo(4)
        assertThat(out.copyOf(4).toList()).containsExactly(7.toShort(), 8.toShort(), 9.toShort(), 10.toShort()).inOrder()
        assertThat(ring.readPosition).isEqualTo(10)
    }

    @Test fun `a full ring refuses new samples and counts them, never blocking the writer`() {
        val ring = SpscShortRing(8)
        ring.write(ShortArray(20) { it.toShort() })
        assertThat(ring.dropped).isEqualTo(12)
        ring.write(99)
        assertThat(ring.dropped).isEqualTo(13)
        val out = ShortArray(16)
        val n = ring.read(out)
        assertThat(n).isEqualTo(8)
        assertThat(out.copyOf(n).toList()).isEqualTo((0 until 8).map { it.toShort() })
        ring.write(shortArrayOf(42))
        assertThat(ring.read(out)).isEqualTo(1)
        assertThat(out[0]).isEqualTo(42.toShort())
    }

    @Test fun `skip and reset move the reader`() {
        val ring = SpscShortRing(16)
        ring.write(ShortArray(10) { it.toShort() })
        ring.skipTo(7)
        val out = ShortArray(16)
        assertThat(ring.read(out)).isEqualTo(3)
        assertThat(out[0]).isEqualTo(7.toShort())
        ring.write(ShortArray(5))
        ring.reset()
        assertThat(ring.read(out)).isEqualTo(0)
    }

    @Test fun `capacity rounds up to a power of two`() {
        assertThat(SpscShortRing(16_000 * 8).capacity).isEqualTo(131_072)
        assertThat(SpscShortRing(8).capacity).isEqualTo(8)
    }

    @Test fun `concurrent writer and reader hand over every sample in order`() {
        val ring = SpscShortRing(1 shl 12)
        val total = 2_000_000
        val writer = Thread {
            val block = ShortArray(256)
            var v = 0
            while (v < total) {
                val n = minOf(block.size, total - v)
                for (i in 0 until n) block[i] = (v + i).toShort()
                // Offer the rest of the block until the reader makes room (a test writer may wait; the tap never does).
                var off = 0
                while (off < n) {
                    val before = ring.written
                    ring.write(block, off, n - off)
                    off += (ring.written - before).toInt()
                    if (off < n) Thread.yield()
                }
                v += n
            }
        }
        writer.start()
        val out = ShortArray(1_000)
        var expected = 0
        while (expected < total) {
            val n = ring.read(out)
            for (i in 0 until n) assertThat(out[i]).isEqualTo((expected + i).toShort())
            expected += n
        }
        writer.join()
        assertThat(ring.written).isEqualTo(total.toLong())
    }
}
