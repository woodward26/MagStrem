package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class TapSinkTest {
    private fun data(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test fun `every byte reaches the file, in order`() {
        val out = ByteArrayOutputStream()
        val sink = TapSink(out)
        val src = data(1_000_000)
        var i = 0
        while (i < src.size) { val n = minOf(32_768, src.size - i); assertThat(sink.accept(src, i, n)).isTrue(); i += n }
        val r = sink.close()
        assertThat(r.complete).isTrue()
        assertThat(r.bytes).isEqualTo(src.size.toLong())
        assertThat(out.toByteArray()).isEqualTo(src)
    }

    @Test fun `the queue stays within its budget while the writer is slow`() {
        val slow = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { Thread.sleep(2) }
        }
        val sink = TapSink(slow, maxQueuedBytes = 256 * 1024, maxWaitMs = 2_000)
        val chunk = data(16 * 1024)
        repeat(200) { assertThat(sink.accept(chunk, 0, chunk.size)).isTrue() }
        val r = sink.close()
        assertThat(r.complete).isTrue()
        assertThat(r.peakQueuedBytes).isAtMost(256L * 1024)
        assertThat(r.bytes).isEqualTo(200L * chunk.size)
    }

    @Test fun `a writer that cannot keep up stops the recording as incomplete, never blocking for long`() {
        val stuck = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { Thread.sleep(5_000) }
        }
        val sink = TapSink(stuck, maxQueuedBytes = 64 * 1024, maxWaitMs = 100)
        val chunk = data(32 * 1024)
        val start = System.nanoTime()
        var accepted = 0
        repeat(10) { if (sink.accept(chunk, 0, chunk.size)) accepted++ }
        val waitedMs = (System.nanoTime() - start) / 1_000_000
        assertThat(accepted).isLessThan(10)
        assertThat(waitedMs).isLessThan(2_000) // the player's thread waited 100 ms once, then never again
        assertThat(sink.isAccepting).isFalse()
        val r = Thread { }.let { sink.close() }
        assertThat(r.complete).isFalse()
        assertThat(r.error).contains("could not keep up")
        assertThat(r.dropped).isGreaterThan(0L)
    }

    @Test fun `a write error (storage full or removed) makes the result incomplete and stops taking bytes`() {
        var writes = 0
        val failing = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { if (++writes > 2) throw IOException("ENOSPC") }
        }
        val sink = TapSink(failing)
        val chunk = data(8 * 1024)
        repeat(10) { sink.accept(chunk, 0, chunk.size) }
        Thread.sleep(200)
        val r = sink.close()
        assertThat(r.complete).isFalse()
        assertThat(r.error).contains("storage may be full")
        assertThat(r.bytes).isEqualTo(2L * chunk.size)
    }

    @Test fun `closing twice is safe and returns the same result`() {
        val out = ByteArrayOutputStream()
        val sink = TapSink(out)
        sink.accept(data(100), 0, 100)
        val a = sink.close()
        val b = sink.close()
        assertThat(b).isEqualTo(a)
        assertThat(sink.accept(data(10), 0, 10)).isFalse()
    }

    @Test fun `ending with a reason still writes what was queued, and marks the file incomplete`() {
        val out = ByteArrayOutputStream()
        val sink = TapSink(out)
        val chunk = data(64 * 1024)
        repeat(4) { sink.accept(chunk, 0, chunk.size) }
        val r = sink.close("The stream stopped")
        assertThat(out.size()).isEqualTo(4 * chunk.size)
        assertThat(r.bytes).isEqualTo(4L * chunk.size)
        assertThat(r.complete).isFalse()
        assertThat(r.error).isEqualTo("The stream stopped")
    }
}
