package com.magstrem.data.companion

import java.io.Closeable
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * Serves one already-encrypted blob on the local network for a short time: `GET /magstrem-transfer` answers it, at
 * most [maxDownloads] times, until [ttlMs] has passed; everything else is 404. It never sees the code that unlocks
 * the blob (the receiving TV types it), so a copy picked up on the network is useless without it.
 */
class TransferServer(private val blob: ByteArray, private val ttlMs: Long = 5 * 60_000, private val maxDownloads: Int = 3) : Closeable {
    private var socket: ServerSocket? = null
    @Volatile private var served = 0
    private var deadline = 0L

    val port: Int get() = socket?.localPort ?: 0
    val open: Boolean get() = socket?.isClosed == false && System.currentTimeMillis() < deadline && served < maxDownloads

    fun start(port: Int = 0): TransferServer {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        socket = s
        deadline = System.currentTimeMillis() + ttlMs
        thread(name = "magstrem-transfer", isDaemon = true) {
            while (!s.isClosed) {
                val client = try { s.accept() } catch (_: SocketException) { break }
                runCatching { handle(client) }
                if (!open) close()
            }
        }
        // Closes itself when the time is up even if nobody connects.
        thread(name = "magstrem-transfer-timer", isDaemon = true) {
            runCatching { Thread.sleep(ttlMs) }
            close()
        }
        return this
    }

    private fun handle(client: Socket) = client.use { c ->
        c.soTimeout = 10_000
        val line = c.getInputStream().bufferedReader().readLine().orEmpty()
        val ok = line.startsWith("GET /magstrem-transfer ") && open
        val out = c.getOutputStream()
        if (ok) {
            served++
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${blob.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(blob)
        } else {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }
        out.flush()
    }

    override fun close() { runCatching { socket?.close() } }
}
