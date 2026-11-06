package com.magstrem.data.recording

import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Copies a live byte stream to one or more sinks until stopped or the input ends. Blocking: run on an
 * IO thread. Reports throughput so callers can size buffers (bytes per second of the actual stream).
 */
class StreamRecorder(private val bufferSize: Int = 64 * 1024) {
    private val stopped = AtomicBoolean(false)
    @Volatile var bytesCopied = 0L
        private set

    fun stop() = stopped.set(true)
    val isStopped: Boolean get() = stopped.get()

    /** Returns true if the input ended (stream closed), false if stopped by [stop]. */
    fun copy(input: InputStream, onChunk: (ByteArray, Int) -> Unit): Boolean {
        val buf = ByteArray(bufferSize)
        while (!stopped.get()) {
            val n = input.read(buf)
            if (n < 0) return true
            if (n > 0) {
                onChunk(buf, n)
                bytesCopied += n
            }
        }
        return false
    }

    companion object {
        /** Convenience sink writing raw bytes (DVR files). */
        fun fileSink(out: OutputStream): (ByteArray, Int) -> Unit = { b, n -> out.write(b, 0, n) }
    }
}
