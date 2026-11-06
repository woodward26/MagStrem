@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.magstrem.core.model.SeekableSource
import com.magstrem.core.model.SeekableSourceOpener
import java.io.IOException

/**
 * Media3 [androidx.media3.datasource.DataSource] for custom random-access protocols (SMB shares).
 * Media3 reopens the source at a new position on every seek, which maps onto a positional read.
 */
class SeekableSourceDataSource(private val openers: Set<SeekableSourceOpener>) : BaseDataSource(/* isNetwork = */ true) {
    private var source: SeekableSource? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val raw = dataSpec.uri.toString()
        val opener = openers.firstOrNull { it.canOpen(raw) }
            ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        val src = try {
            opener.open(raw)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        source = src
        if (dataSpec.position > src.length) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        position = dataSpec.position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else src.length - position
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val src = source ?: return C.RESULT_END_OF_INPUT
        val n = try {
            src.read(position, buffer, offset, minOf(length.toLong(), remaining).toInt())
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            source?.close()
        } finally {
            source = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
