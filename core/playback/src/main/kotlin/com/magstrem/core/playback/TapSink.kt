package com.magstrem.core.playback

import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** How a tapped recording ended. [complete] is false whenever a byte the player read did not reach the file. */
data class TapResult(
    val bytes: Long,
    val complete: Boolean,
    /** Why it is incomplete (queue overflow, a write error, the stream closing); null when complete. */
    val error: String?,
    /** Bytes offered by the player but not written (0 when complete). */
    val dropped: Long,
    /** The most the writer ever had waiting, in bytes (stays under the queue's budget). */
    val peakQueuedBytes: Long,
)

/**
 * Writes the bytes a live player reads to a file, on its own thread, without ever holding up the player for long.
 *
 * The player's read thread hands each chunk to [accept], which copies it into a bounded queue ([maxQueuedBytes],
 * 2 MB by default) and returns. One writer thread empties the queue in order. If the queue is full the read thread
 * waits at most [maxWaitMs]; if the writer still has not caught up (a stalled USB drive, a full disk), the recording
 * stops there and is reported incomplete, and the player carries on untouched. Bytes are never silently dropped:
 * every lost byte makes the result incomplete and is counted.
 */
class TapSink(
    private val out: OutputStream,
    private val maxQueuedBytes: Long = 2L * 1024 * 1024,
    private val maxWaitMs: Long = 250,
) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val queued = AtomicLong()
    private val peak = AtomicLong()
    private val written = AtomicLong()
    private val dropped = AtomicLong()
    private val accepting = AtomicBoolean(true)
    private val closed = AtomicBoolean(false)
    @Volatile private var error: String? = null
    /** Why the caller ended it early (the bytes already queued are still written). */
    @Volatile private var endReason: String? = null
    private val lock = Object()

    private val writer = Thread({ drain() }, "MagTapWriter").apply { isDaemon = true; start() }

    val bytesWritten: Long get() = written.get()
    val isAccepting: Boolean get() = accepting.get()

    /**
     * Called from the player's read thread with the bytes it just read. Returns false when the recording has stopped
     * taking bytes (it never throws into the player).
     */
    fun accept(buffer: ByteArray, offset: Int, length: Int): Boolean {
        if (length <= 0) return accepting.get()
        if (!accepting.get()) { dropped.addAndGet(length.toLong()); return false }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs)
        synchronized(lock) {
            while (queued.get() + length > maxQueuedBytes && accepting.get()) {
                val left = deadline - System.nanoTime()
                if (left <= 0) {
                    fail("The recording could not keep up with the stream (the storage is too slow); it was stopped here")
                    dropped.addAndGet(length.toLong())
                    return false
                }
                lock.wait(TimeUnit.NANOSECONDS.toMillis(left).coerceAtLeast(1))
            }
            if (!accepting.get()) { dropped.addAndGet(length.toLong()); return false }
            val copy = buffer.copyOfRange(offset, offset + length)
            val now = queued.addAndGet(length.toLong())
            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            queue.put(copy)
        }
        return true
    }

    /** Stops taking bytes, writes what is queued, flushes and closes the file. Safe to call more than once. */
    fun close(reason: String? = null): TapResult {
        if (closed.compareAndSet(false, true)) {
            endReason = reason
            accepting.set(false)
            synchronized(lock) { lock.notifyAll() }
            queue.put(END)
            writer.join(30_000)
            runCatching { out.flush() }.onFailure { fail("The file could not be finished: ${it.javaClass.simpleName}") }
            runCatching { out.close() }
        }
        val e = error ?: endReason
        return TapResult(written.get(), complete = e == null && dropped.get() == 0L, error = e, dropped = dropped.get(), peakQueuedBytes = peak.get())
    }

    private fun drain() {
        while (true) {
            val chunk = try { queue.take() } catch (_: InterruptedException) { return }
            if (chunk === END) return
            try {
                if (error == null) { out.write(chunk); written.addAndGet(chunk.size.toLong()) } else dropped.addAndGet(chunk.size.toLong())
            } catch (e: IOException) {
                fail("Writing the recording failed (${e.javaClass.simpleName}): the storage may be full or was removed")
                dropped.addAndGet(chunk.size.toLong())
            }
            synchronized(lock) { queued.addAndGet(-chunk.size.toLong()); lock.notifyAll() }
        }
    }

    private fun fail(message: String) {
        if (error == null) error = message
        accepting.set(false)
    }

    private companion object { val END = ByteArray(0) }
}
