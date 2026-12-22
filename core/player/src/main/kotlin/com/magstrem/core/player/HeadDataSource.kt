package com.magstrem.core.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.magstrem.core.playback.StreamHead

/** The first bytes the server sent for the stream being opened, kept to tell a playlist from a stream. */
internal class HeadRecorder {
    private val bytes = ByteArray(StreamHead.BYTES)
    private var size = 0

    @Synchronized fun add(position: Long, buffer: ByteArray, offset: Int, length: Int) {
        if (position != size.toLong() || size == bytes.size) return // only what follows on from the start
        val n = minOf(length, bytes.size - size)
        buffer.copyInto(bytes, size, offset, offset + n)
        size += n
    }

    @Synchronized fun kind(): StreamHead.Kind? = StreamHead.kindOf(bytes.copyOf(size))
}

/** A pass-through [DataSource] that shows the start of what it reads to a [HeadRecorder]. */
@OptIn(UnstableApi::class)
internal class HeadDataSource(private val upstream: DataSource, private val head: HeadRecorder) : DataSource {
    private var position = 0L

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        position = dataSpec.position
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = upstream.read(buffer, offset, length)
        if (n > 0) { head.add(position, buffer, offset, n); position += n }
        return n
    }

    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    override fun close() = upstream.close()

    class Factory(private val upstream: DataSource.Factory, private val head: HeadRecorder) : DataSource.Factory {
        override fun createDataSource(): DataSource = HeadDataSource(upstream.createDataSource(), head)
    }
}
