package com.magstrem.data.mediaservers

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.magstrem.core.model.SeekableSource
import java.io.Closeable
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class SmbEntry(val name: String, val path: String, val isDirectory: Boolean, val size: Long, val modifiedAt: Long)

data class SmbTarget(val host: String, val port: Int, val share: String, val username: String?, val password: String?, val domain: String?) {
    override fun toString() = "SmbTarget(host=$host, port=$port, share=$share, user=${if (username == null) "guest" else "***"})"

    companion object {
        /** Parses `smb://host[:port]/share[/sub/path]`; credentials are supplied separately, never in the URL. */
        fun parse(url: String, username: String?, password: String?, domain: String? = null): Pair<SmbTarget, String> {
            val rest = url.trim().removePrefix("smb://").removePrefix("\\\\").replace('\\', '/').trim('/')
            val hostPort = rest.substringBefore('/')
            val parts = rest.substringAfter('/', "").split('/').filter { it.isNotBlank() }
            require(hostPort.isNotBlank() && parts.isNotEmpty()) { "Use smb://host/share" }
            val host = hostPort.substringBefore(':')
            val port = hostPort.substringAfter(':', "445").toIntOrNull() ?: 445
            return SmbTarget(host, port, parts.first(), username?.ifBlank { null }, password, domain?.ifBlank { null }) to parts.drop(1).joinToString("\\")
        }
    }
}

/**
 * One authenticated SMB2/3 connection to a share (smbj, Apache-2.0). Thread-safe; reconnects lazily
 * after a dropped connection. Paths are share-relative with backslashes.
 */
class SmbShare(private val target: SmbTarget) : Closeable {
    private val client = SMBClient(
        SmbConfig.builder().withTimeout(15, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).build(),
    )
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null

    @Synchronized
    private fun disk(): DiskShare {
        share?.takeIf { it.isConnected }?.let { return it }
        closeQuietly()
        try {
            val c = client.connect(target.host, target.port)
            val auth = if (target.username == null) AuthenticationContext.guest()
            else AuthenticationContext(target.username, (target.password ?: "").toCharArray(), target.domain)
            val s = c.authenticate(auth)
            val d = s.connectShare(target.share) as? DiskShare ?: throw MediaServerException("${target.share} is not a file share", MediaServerException.Kind.NOT_FOUND)
            connection = c; session = s; share = d
            return d
        } catch (e: MediaServerException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val kind = if (msg.contains("LOGON_FAILURE") || msg.contains("ACCESS_DENIED")) MediaServerException.Kind.AUTH else MediaServerException.Kind.UNREACHABLE
            throw MediaServerException(if (kind == MediaServerException.Kind.AUTH) "Share login rejected" else "Cannot reach the share (${e.javaClass.simpleName})", kind, e)
        }
    }

    fun list(path: String): List<SmbEntry> = disk().list(path).filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith(".") }.map { info ->
        val dir = EnumWithValue.EnumUtils.isSet(info.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
        SmbEntry(info.fileName, if (path.isEmpty()) info.fileName else "$path\\${info.fileName}", dir, info.endOfFile, info.changeTime.toEpochMillis())
    }

    fun open(path: String): SeekableSource {
        val file = disk().openFile(
            path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
        )
        val size = file.fileInformation.standardInformation.endOfFile
        return object : SeekableSource {
            override val length: Long = size
            override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                if (position >= size) return -1
                val n = file.read(buffer, position, offset, minOf(length.toLong(), size - position).toInt())
                return if (n <= 0) -1 else n
            }
            override fun close() = file.close()
        }
    }

    @Synchronized
    private fun closeQuietly() {
        runCatching { share?.close() }
        runCatching { session?.close() }
        runCatching { connection?.close() }
        share = null; session = null; connection = null
    }

    override fun close() {
        closeQuietly()
        runCatching { client.close() }
    }
}
