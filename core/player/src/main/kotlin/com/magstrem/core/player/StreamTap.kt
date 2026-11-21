package com.magstrem.core.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.magstrem.core.playback.TapSink
import java.util.concurrent.atomic.AtomicInteger

/**
 * Where a recording listens in on the player. The player's own upstream source is wrapped in a [TapDataSource]
 * when a live stream is prepared; while no recording runs the tap passes every call straight through. Starting a
 * recording only sets [sink]: no new request, no new player, no re-prepare. Every byte ExoPlayer reads from the
 * provider afterwards is also handed to the sink, unchanged and in order. An MPEG-TS recording starts on the next
 * 188-byte packet boundary, so the file opens with a whole packet.
 */
class StreamTap {
    @Volatile var sink: TapSink? = null
        private set
    @Volatile private var aligning = false
    /** Called on the player's read thread when the sink stops taking bytes (it has failed and is detached). */
    @Volatile internal var onSinkFailed: ((TapSink) -> Unit)? = null

    internal fun attach(s: TapSink?) {
        aligning = s != null
        sink = s
    }

    /** Requests made by the player through this tap since it was created (playback, retries, re-opens). */
    val upstreamOpens = AtomicInteger()

    internal fun opened() { upstreamOpens.incrementAndGet() }

    /** [streamPosition] is where [buffer]'s first byte sits in the stream (from the start of the response). */
    internal fun bytes(buffer: ByteArray, offset: Int, length: Int, streamPosition: Long) {
        val s = sink ?: return
        var off = offset
        var len = length
        if (aligning) {
            val skip = ((TS_PACKET - streamPosition % TS_PACKET) % TS_PACKET).toInt()
            if (skip >= len) return // the boundary is in a later read
            // Not a TS packet start there: not MPEG-TS (or not aligned), so record from here as it comes.
            if (buffer[off + skip] == TS_SYNC) { off += skip; len -= skip }
            aligning = false
        }
        // A recording that stopped accepting (overflow, write error) never affects the player.
        if (!s.accept(buffer, off, len) && sink === s) { sink = null; onSinkFailed?.invoke(s) }
    }

    private companion object {
        const val TS_PACKET = 188
        const val TS_SYNC: Byte = 0x47
    }
}

/** A pass-through [DataSource] that shows what it reads to a [StreamTap]. Behaves exactly like [upstream]. */
@OptIn(UnstableApi::class)
class TapDataSource(private val upstream: DataSource, private val tap: StreamTap) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    private var position = 0L

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        position = dataSpec.position
        tap.opened()
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = upstream.read(buffer, offset, length)
        if (n > 0) { tap.bytes(buffer, offset, n, position); position += n }
        return n
    }

    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    override fun close() = upstream.close()

    class Factory(private val upstream: DataSource.Factory, private val tap: StreamTap) : DataSource.Factory {
        override fun createDataSource(): DataSource = TapDataSource(upstream.createDataSource(), tap)
    }
}
