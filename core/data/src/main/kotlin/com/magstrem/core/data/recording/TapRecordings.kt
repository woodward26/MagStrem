package com.magstrem.core.data.recording

import com.magstrem.core.playback.TapSink
import com.magstrem.data.recording.TsSegmenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recordings being written from a live player's own connection in this process. A TAP row in state RECORDING that
 * is not listed here was left by an app that stopped mid-recording; it is finished as interrupted.
 */
@Singleton
class TapRegistry @Inject constructor() {
    private val stops = ConcurrentHashMap<Long, () -> Unit>()
    private val _active = MutableStateFlow<Set<Long>>(emptySet())
    val active: StateFlow<Set<Long>> = _active.asStateFlow()

    internal fun add(id: Long, onStopRequested: () -> Unit) { stops[id] = onStopRequested; _active.update { it + id } }
    internal fun remove(id: Long) { stops.remove(id); _active.update { it - id } }
    operator fun contains(id: Long): Boolean = stops.containsKey(id)

    /** Asks the player writing [id] to stop (from the Recordings screen); false when nothing in this process writes it. */
    internal fun requestStop(id: Long): Boolean = stops[id]?.let { it(); true } ?: false
}

/**
 * One recording from the live player's connection: the player's tap hands bytes to [sink], which writes them to the
 * file on its own thread. The stream's own timestamps give the recorded duration.
 */
class TapSession internal constructor(
    val id: Long,
    val title: String,
    val startedAt: Long,
    /** Programme end (or the fallback length) at which the recording stops by itself. */
    val endsAt: Long,
    val sink: TapSink,
    private val measured: MeasuredTsOutput,
) {
    internal val finished = AtomicBoolean(false)
    internal val recordedMs: Long get() = measured.recordedMs
}

/** Writes to [out] and measures the MPEG-TS duration passing through (never fails the write because of the stream). */
internal class MeasuredTsOutput(private val out: OutputStream) : OutputStream() {
    private val ms = AtomicLong()
    private val segmenter = TsSegmenter(10_000) { ms.addAndGet(it.durationMs) }
    @Volatile private var measuring = true
    val recordedMs: Long get() = ms.get()

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        if (measuring) runCatching { segmenter.feed(b, off, len) }.onFailure { measuring = false }
    }
    override fun flush() = out.flush()
    override fun close() {
        if (measuring) runCatching { segmenter.finish() }
        out.close()
    }
}
