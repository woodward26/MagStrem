package com.magstrem.core.data.integrations

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One-shot phone-to-TV hand-off for a single secret (an API key or an add-on address).
 *
 * Security model (stated here because the choices are deliberate):
 * - Plain HTTP on the local network: HTTPS would need a certificate the phone trusts, which a TV cannot have. In its
 *   place: the server binds the TV's own LAN address only (never 0.0.0.0, never a public interface), lives for at most
 *   [timeoutMs], and accepts exactly one secret, guarded by a 128-bit random token carried in the QR code.
 * - No mDNS or broadcast; the phone learns the address only from the QR code on the TV screen.
 * - The token is spent on the first successful submit (later requests get 410) and the server stops at once.
 * - Request bodies over [MAX_BODY] bytes are refused (413); three failed submits stop the server.
 * - The submitted value is never written into a response, a URL or a log line. Responses carry
 *   `Connection: close`; there is no keep-alive.
 *
 * [check] validates and stores the secret; it returns null on success or a short reason that never repeats the value.
 */
class PairingServer(
    private val bindAddress: InetAddress,
    private val label: String,
    private val isUrl: Boolean,
    private val check: (String) -> String?,
    private val timeoutMs: Long = PAIRING_TIMEOUT_MS,
    private val onFinished: (Finish) -> Unit = {},
) {
    enum class Finish { SAVED, TIMED_OUT, TOO_MANY_FAILURES, STOPPED }

    init {
        require(!bindAddress.isAnyLocalAddress) { "The pairing server must bind one LAN address, never all interfaces" }
    }

    val token: String = newToken()
    private val spent = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val failures = AtomicInteger(0)
    private var socket: ServerSocket? = null
    private var thread: Thread? = null

    /** The address to put in the QR code: `http://<lan-ip>:<port>/pair?token=<token>`. */
    val url: String get() = "http://${hostOf(bindAddress)}:${socket?.localPort ?: 0}/pair?token=$token"

    val isRunning: Boolean get() = running.get()

    /** Starts listening on an ephemeral port of [bindAddress]; throws when that address cannot be bound. */
    fun start(): PairingServer {
        val s = ServerSocket()
        s.reuseAddress = false
        s.bind(InetSocketAddress(bindAddress, 0), 4)
        s.soTimeout = 1_000
        socket = s
        running.set(true)
        val deadline = System.currentTimeMillis() + timeoutMs
        thread = Thread({ loop(s, deadline) }, "pairing-server").apply { isDaemon = true; start() }
        return this
    }

    /** Stops listening (screen closed, tab hidden). Safe to call more than once. */
    fun stop() = finish(Finish.STOPPED)

    private fun finish(reason: Finish) {
        if (!running.getAndSet(false)) return
        runCatching { socket?.close() }
        onFinished(reason)
    }

    private fun loop(s: ServerSocket, deadline: Long) {
        while (running.get()) {
            if (System.currentTimeMillis() >= deadline) { finish(Finish.TIMED_OUT); break }
            val client = try { s.accept() } catch (_: java.net.SocketTimeoutException) { continue } catch (_: SocketException) { break }
            client.use { c ->
                c.soTimeout = 5_000
                runCatching { serve(BufferedInputStream(c.getInputStream()), c.getOutputStream()) }
            }
        }
    }

    private fun serve(input: InputStream, out: OutputStream) {
        val head = readHead(input) ?: return respond(out, 400, "Bad request")
        val lines = head.split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 2) return respond(out, 400, "Bad request")
        val (method, target) = parts[0] to parts[1]
        val path = target.substringBefore('?')
        if (path != "/pair") return respond(out, 404, "Not found")
        val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        when (method) {
            "GET" -> {
                val given = query(target.substringAfter('?', ""))["token"]
                when {
                    spent.get() -> respond(out, 410, "This code was already used. Scan the new code on the TV.")
                    given != token -> respond(out, 403, "This link is not valid. Scan the code on the TV again.")
                    else -> respondHtml(out, 200, formPage())
                }
            }
            "POST" -> {
                val length = headers["content-length"]?.toIntOrNull() ?: return respond(out, 411, "Length required")
                if (length > MAX_BODY) return respond(out, 413, "Too long")
                val body = ByteArray(length).also { buf -> var read = 0; while (read < length) { val n = input.read(buf, read, length - read); if (n < 0) break; read += n } }
                val form = query(String(body, Charsets.UTF_8))
                when {
                    spent.get() -> respond(out, 410, "This code was already used.")
                    form["token"] != token -> respond(out, 403, "This link is not valid.")
                    else -> {
                        val value = form["secret"].orEmpty().trim()
                        val problem = if (value.isEmpty()) "Nothing was entered." else check(value)
                        if (problem == null) {
                            spent.set(true)
                            respondHtml(out, 200, page("Saved", "<p>Saved on the TV. You can close this tab.</p>"))
                            finish(Finish.SAVED)
                        } else {
                            respondHtml(out, 400, page("Not saved", "<p>${escape(problem)}</p><p><a href=\"/pair?token=$token\">Try again</a></p>"))
                            if (failures.incrementAndGet() >= MAX_FAILURES) finish(Finish.TOO_MANY_FAILURES)
                        }
                    }
                }
            }
            else -> respond(out, 405, "Method not allowed")
        }
    }

    /** Request line and headers, up to the blank line; null when larger than 8 KB or cut off. */
    private fun readHead(input: InputStream): String? {
        val buf = StringBuilder()
        while (buf.length < 8_192) {
            val b = input.read()
            if (b < 0) return null
            buf.append(b.toChar())
            if (buf.endsWith("\r\n\r\n")) return buf.substring(0, buf.length - 4)
        }
        return null
    }

    private fun formPage(): String = page(
        "Send to your TV",
        """<form method="post" action="/pair">
<input type="hidden" name="token" value="$token">
<label for="secret">${escape(label)}</label><br>
<input id="secret" name="secret" type="${if (isUrl) "url" else "text"}" autocomplete="off" autocapitalize="off" spellcheck="false" maxlength="2048" required style="width:100%;font-size:1.1em;padding:.4em">
<p><button type="submit" style="font-size:1.1em;padding:.4em 1.2em">Send</button></p>
</form><p>This page only works while the code is on the TV screen, and only once.</p>""",
    )

    private fun page(title: String, body: String) =
        "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>${escape(title)}</title></head>" +
            "<body style=\"font-family:sans-serif;max-width:32em;margin:2em auto;padding:0 1em\"><h1>${escape(title)}</h1>$body</body></html>"

    private fun respond(out: OutputStream, code: Int, text: String) = write(out, code, "text/plain; charset=utf-8", text)
    private fun respondHtml(out: OutputStream, code: Int, html: String) = write(out, code, "text/html; charset=utf-8", html)

    private fun write(out: OutputStream, code: Int, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code ${reason(code)}\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII)); out.write(bytes); out.flush()
    }

    companion object {
        const val PAIRING_TIMEOUT_MS = 5 * 60_000L
        const val MAX_BODY = 4 * 1024
        const val MAX_FAILURES = 3

        fun newToken(): String = ByteArray(16).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

        private fun hostOf(a: InetAddress) = if (a is Inet4Address) a.hostAddress else "[${a.hostAddress?.substringBefore('%')}]"

        private fun query(q: String): Map<String, String> = q.split('&').mapNotNull { kv ->
            val i = kv.indexOf('=')
            if (i <= 0) null else URLDecoder.decode(kv.substring(0, i), "UTF-8") to URLDecoder.decode(kv.substring(i + 1), "UTF-8")
        }.toMap()

        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        private fun reason(code: Int) = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            410 -> "Gone"; 411 -> "Length Required"; 413 -> "Payload Too Large"; else -> "Error"
        }

        /**
         * The address to bind: the default network's first private IPv4 (else IPv6 link-local excluded), never a
         * wildcard. Null when the TV has no LAN address; the screen then offers paste and manual entry only.
         */
        fun pickLanAddress(candidates: List<InetAddress>): InetAddress? =
            candidates.filter { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isMulticastAddress }
                .sortedBy { if (it is Inet4Address) 0 else 1 }
                .firstOrNull { it.isSiteLocalAddress || it is Inet4Address }
    }
}
