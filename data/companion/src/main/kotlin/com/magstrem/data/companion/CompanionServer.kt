package com.magstrem.data.companion

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** The dashboard's operations, implemented by the app (playlists, profiles, favourites, settings…). */
fun interface CompanionApi {
    /** Throws [IllegalArgumentException] for bad input; the message is shown to the user. */
    suspend fun call(method: String, params: JsonObject): JsonElement
}

/**
 * Minimal HTTP/1.1 server for the companion page on the local network. One request per connection,
 * small bounded reads, short timeouts. It is only running while the TV's "Phone & web setup" screen is open.
 *
 * Requests whose `Host` header is not one of this TV's addresses are refused (blocks DNS-rebinding pages
 * on the phone from reaching it), and the page gets a strict Content-Security-Policy.
 */
class CompanionServer(
    private val pairing: PairingManager,
    private val api: CompanionApi,
    private val port: Int = 0,
    private val bind: InetAddress = InetAddress.getByName("0.0.0.0"),
) : Closeable {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: ServerSocket? = null
    private var pool: ExecutorService? = null
    @Volatile private var allowedHosts: Set<String> = emptySet()

    val boundPort: Int get() = socket?.localPort ?: -1

    /** Addresses (host or host:port) the page may be opened at. */
    fun allowHosts(hosts: Collection<String>) { allowedHosts = hosts.map { it.lowercase() }.toSet() }

    fun start(): CompanionServer {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(bind, port), 16)
        socket = s
        val p = Executors.newFixedThreadPool(4) { r -> Thread(r, "companion-http").apply { isDaemon = true } }
        pool = p
        Thread({
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { p.execute { handle(client) } }.onFailure { client.close() }
            }
        }, "companion-accept").apply { isDaemon = true }.start()
        return this
    }

    override fun close() = close(keepSessions = false)

    /** Stops listening. With [keepSessions], paired phones carry on once the server starts again (app back in front). */
    fun close(keepSessions: Boolean) {
        runCatching { socket?.close() }
        pool?.shutdownNow()
        if (!keepSessions) pairing.revokeAll()
    }

    val isRunning: Boolean get() = socket?.isClosed == false

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)
    private class Response(val status: Int, val type: String, val body: ByteArray)

    private fun handle(client: Socket) = client.use { c ->
        c.soTimeout = 10_000
        val response = try {
            val req = read(BufferedInputStream(c.getInputStream())) ?: return@use
            route(req, c.inetAddress.hostAddress ?: "?")
        } catch (e: PairingException) {
            error(e.status, e.message ?: "Error")
        } catch (e: Exception) {
            error(400, "Bad request")
        }
        val out = c.getOutputStream()
        val head = buildString {
            append("HTTP/1.1 ${response.status} ${reason(response.status)}\r\n")
            append("Content-Type: ${response.type}\r\n")
            append("Content-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; form-action 'none'\r\n")
            append("\r\n")
        }
        out.write(head.toByteArray())
        out.write(response.body)
        out.flush()
    }

    private fun route(req: Request, remote: String): Response {
        val host = req.headers["host"]?.lowercase()
        if (host == null || (allowedHosts.isNotEmpty() && host !in allowedHosts && host.substringBefore(':') !in allowedHosts)) {
            return error(421, "Open this page using the address shown on the TV")
        }
        return when {
            req.method == "GET" && (req.path == "/" || req.path == "/index.html") -> asset("index.html", "text/html; charset=utf-8")
            req.method == "GET" && req.path in STATIC -> asset(req.path.removePrefix("/"), STATIC.getValue(req.path))
            req.method == "POST" && req.path == "/api/pair/start" -> {
                val o = body(req)
                val (hid, b) = pairing.start(o.str("a") ?: throw PairingException("Bad request", 400), remote)
                ok(buildJsonObject { put("hid", hid); put("b", b) })
            }
            req.method == "POST" && req.path == "/api/pair/finish" -> {
                val o = body(req)
                val (session, proof) = pairing.finish(o.str("hid").orEmpty(), o.str("proof").orEmpty(), o["qr"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "true", remote)
                ok(buildJsonObject { put("sid", session.id); put("proof", proof) })
            }
            req.method == "POST" && req.path == "/api/rpc" -> rpc(body(req))
            else -> error(404, "Not found")
        }
    }

    private fun rpc(o: JsonObject): Response {
        val sid = o.str("sid") ?: throw PairingException("Bad request", 400)
        val env = CompanionCrypto.Envelope((o["n"] as? JsonPrimitive)?.longOrNull ?: 0, o.str("iv").orEmpty(), o.str("ct").orEmpty(), o.str("mac").orEmpty())
        val (session, plain) = pairing.openRequest(sid, env)
        val call = runCatching { json.parseToJsonElement(plain.decodeToString()).jsonObject }.getOrNull() ?: throw PairingException("Bad request", 400)
        val method = call.str("method") ?: throw PairingException("Bad request", 400)
        val params = call["params"] as? JsonObject ?: JsonObject(emptyMap())
        val result = try {
            buildJsonObject { put("ok", true); put("result", runBlocking { api.call(method, params) }) }
        } catch (e: IllegalArgumentException) {
            buildJsonObject { put("ok", false); put("error", e.message ?: "Invalid request") }
        } catch (e: Exception) {
            // Never echo internals (URLs, tokens) to the page.
            buildJsonObject { put("ok", false); put("error", "The TV could not complete that (${e.javaClass.simpleName})") }
        }
        val sealed = pairing.sealResponse(session, result.toString().toByteArray())
        return ok(buildJsonObject { put("n", sealed.n); put("iv", sealed.iv); put("ct", sealed.ct); put("mac", sealed.mac) })
    }

    private fun body(req: Request): JsonObject =
        runCatching { json.parseToJsonElement(req.body.decodeToString()).jsonObject }.getOrNull() ?: throw PairingException("Bad request", 400)

    private fun read(input: InputStream): Request? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > MAX_HEADER) throw PairingException("Header too large", 431)
        }
        val lines = head.toString(Charsets.ISO_8859_1).split("\r\n").filter { it.isNotEmpty() }
        val parts = lines.firstOrNull()?.split(' ') ?: return null
        if (parts.size < 3) throw PairingException("Bad request", 400)
        val headers = lines.drop(1).take(64).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY) throw PairingException("Request too large", 413)
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) break
            read += n
        }
        return Request(parts[0], parts[1].substringBefore('?'), headers, body)
    }

    private fun asset(name: String, type: String): Response {
        val bytes = javaClass.getResourceAsStream("/companion/$name")?.use { it.readBytes() } ?: return error(404, "Not found")
        return Response(200, type, bytes)
    }

    private fun ok(o: JsonObject) = Response(200, "application/json", o.toString().toByteArray())
    private fun error(status: Int, message: String) = Response(status, "application/json", buildJsonObject { put("error", message) }.toString().toByteArray())

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"
        410 -> "Gone"; 413 -> "Payload Too Large"; 421 -> "Misdirected Request"; 429 -> "Too Many Requests"; 431 -> "Request Header Fields Too Large"
        else -> "Error"
    }

    private companion object {
        const val MAX_HEADER = 8 * 1024
        const val MAX_BODY = 512 * 1024
        val STATIC = mapOf(
            "/app.js" to "text/javascript; charset=utf-8", "/crypto-core.js" to "text/javascript; charset=utf-8",
            "/sha256.js" to "text/javascript; charset=utf-8", "/aes.js" to "text/javascript; charset=utf-8",
            "/style.css" to "text/css; charset=utf-8",
        )
    }
}
