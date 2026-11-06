package com.magstrem.core.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.SeekableSource
import com.magstrem.core.model.SeekableSourceOpener
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SeekableSourceDataSourceTest {
    private val data = ByteArray(100_000) { (it * 31).toByte() }
    private var closed = 0

    private val opener = object : SeekableSourceOpener {
        override fun canOpen(uri: String) = uri.startsWith("smb://")
        override fun open(uri: String) = object : SeekableSource {
            override val length = data.size.toLong()
            override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                if (position >= data.size) return -1
                // Deliberately short reads, like a network protocol.
                val n = minOf(length, 777, data.size - position.toInt())
                System.arraycopy(data, position.toInt(), buffer, offset, n)
                return n
            }
            override fun close() { closed++ }
        }
    }

    private fun readAll(spec: DataSpec): ByteArray {
        val ds = SeekableSourceDataSource(setOf(opener))
        val out = ByteArrayOutputStream()
        val expected = ds.open(spec)
        val buf = ByteArray(4096)
        while (true) {
            val n = ds.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        ds.close()
        assertThat(out.size().toLong()).isEqualTo(expected)
        return out.toByteArray()
    }

    @Test fun `reads whole file, from an offset, and bounded ranges`() {
        val uri = Uri.parse("smb://1/Movies/a.mkv")
        assertThat(readAll(DataSpec(uri))).isEqualTo(data)
        assertThat(readAll(DataSpec.Builder().setUri(uri).setPosition(60_000).build())).isEqualTo(data.copyOfRange(60_000, 100_000))
        assertThat(readAll(DataSpec.Builder().setUri(uri).setPosition(10).setLength(5_000).build())).isEqualTo(data.copyOfRange(10, 5_010))
        assertThat(closed).isEqualTo(3)
    }

    @Test fun `out of range and unknown schemes fail as data source errors`() {
        val ds = SeekableSourceDataSource(setOf(opener))
        assertThrows(DataSourceException::class.java) { ds.open(DataSpec.Builder().setUri(Uri.parse("smb://1/x")).setPosition(200_000).build()) }
        assertThrows(DataSourceException::class.java) { SeekableSourceDataSource(setOf(opener)).open(DataSpec(Uri.parse("ftp://x/y"))) }
    }
}
