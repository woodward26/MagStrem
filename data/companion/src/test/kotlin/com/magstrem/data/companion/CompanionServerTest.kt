package com.magstrem.data.companion

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class CompanionServerTest {
    private var now = 1_000_000L
    private lateinit var pairing: PairingManager
    private lateinit var server: CompanionServer
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private val base get() = "http://127.0.0.1:${server.boundPort}"

    @Before fun setUp() {
        pairing = PairingManager(clock = { now })
        server = CompanionServer(pairing, { method, params ->
            calls += method to params
            when (method) {
                "echo" -> params
                "fail" -> throw IllegalArgumentException("Playlist URL is required")
                "crash" -> error("secret http://user:pass@host internal detail")
                else -> JsonPrimitive("ok")
            }
        }, bind = java.net.InetAddress.getLoopbackAddress()).start()
        server.allowHosts(listOf("127.0.0.1"))
    }

    @After fun tearDown() = server.close()

    private class Res(val code: Int, val body: String, val headers: Map<String, List<String>>)

    private fun http(method: String, path: String, body: String? = null, host: String? = null): Res {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        if (host != null) c.setRequestProperty("Host", host)
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
        return Res(code, text, c.headerFields.filterKeys { it != null })
    }

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    /** A Kotlin client speaking the same protocol as app.js. */
    private inner class Client(val code: String, val qr: String?) {
        lateinit var sid: String
        lateinit var keys: CompanionCrypto.SessionKeys
        var n = 0L
        fun pair(): Res {
            val mine = CompanionCrypto.dhKeyPair()
            val start = json(http("POST", "/api/pair/start", buildJsonObject { put("a", mine.public.toString(16)) }.toString()).body)
            val b = BigInteger(start["b"]!!.jsonPrimitive.content, 16)
            val hid = start["hid"]!!.jsonPrimitive.content
            keys = CompanionCrypto.deriveKeys(CompanionCrypto.sharedSecret(mine, b), code, qr, mine.public, b)
            val proof = CompanionCrypto.hex(CompanionCrypto.hmac(keys.mac, "client|$hid".toByteArray()))
            val r = http("POST", "/api/pair/finish", buildJsonObject { put("hid", hid); put("proof", proof); put("qr", if (qr != null) "true" else "false") }.toString())
            if (r.code == 200) {
                val o = json(r.body)
                sid = o["sid"]!!.jsonPrimitive.content
                assertThat(o["proof"]!!.jsonPrimitive.content).isEqualTo(CompanionCrypto.hex(CompanionCrypto.hmac(keys.mac, "server|$hid".toByteArray())))
            }
            return r
        }
        fun envelope(method: String, params: JsonObject = JsonObject(emptyMap()), counter: Long = ++n): String {
            val e = CompanionCrypto.seal(keys, sid, counter, buildJsonObject { put("method", method); put("params", params) }.toString().toByteArray())
            return buildJsonObject { put("sid", sid); put("n", e.n); put("iv", e.iv); put("ct", e.ct); put("mac", e.mac) }.toString()
        }
        fun call(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject = callRaw(envelope(method, params))
        fun callRaw(body: String): JsonObject {
            val r = http("POST", "/api/rpc", body)
            check(r.code == 200) { "HTTP ${r.code} ${r.body}" }
            val o = json(r.body)
            val env = CompanionCrypto.Envelope(o["n"]!!.jsonPrimitive.long, o["iv"]!!.jsonPrimitive.content, o["ct"]!!.jsonPrimitive.content, o["mac"]!!.jsonPrimitive.content)
            return json(CompanionCrypto.open(keys, sid, env)!!.decodeToString())
        }
    }

    @Test fun `page is served with strict headers and only on this TV's address`() {
        val page = http("GET", "/")
        assertThat(page.code).isEqualTo(200)
        assertThat(page.body).contains("<h1>MagStrem</h1>")
        assertThat(page.headers["Content-Security-Policy"]!!.single()).contains("script-src 'self'")
        assertThat(http("GET", "/app.js").body).contains("textContent")
        assertThat(http("GET", "/../build.gradle.kts").code).isEqualTo(404)
        // DNS rebinding: a page loaded from evil.example must not reach the API (raw socket: HttpURLConnection forbids setting Host).
        java.net.Socket("127.0.0.1", server.boundPort).use { s ->
            s.getOutputStream().write("POST /api/pair/start HTTP/1.1\r\nHost: evil.example\r\nContent-Length: 2\r\n\r\n{}".toByteArray())
            assertThat(s.getInputStream().bufferedReader().readLine()).startsWith("HTTP/1.1 421")
        }
    }

    @Test fun `pairing, encrypted calls, replay and tampering`() {
        val c = Client(pairing.currentOffer().code, null)
        assertThat(c.pair().code).isEqualTo(200)
        val echoed = c.call("echo", buildJsonObject { put("x", "héllo") })
        assertThat(echoed["ok"]!!.jsonPrimitive.content).isEqualTo("true")
        assertThat(echoed["result"]!!.jsonObject["x"]!!.jsonPrimitive.content).isEqualTo("héllo")
        assertThat(c.call("fail")["error"]!!.jsonPrimitive.content).isEqualTo("Playlist URL is required")
        assertThat(c.call("crash")["error"]!!.jsonPrimitive.content).doesNotContain("pass@") // internals never echoed

        val old = c.envelope("echo", counter = 1) // counter already used
        assertThat(http("POST", "/api/rpc", old).code).isEqualTo(409)
        // One ciphertext byte flipped (always a change: overwriting it with 00 left it as it was 1 time in 256).
        val tampered = json(c.envelope("echo")).let { o -> buildJsonObject { o.forEach { (k, v) -> if (k == "ct") v.jsonPrimitive.content.let { ct -> put(k, "%02x".format(ct.take(2).toInt(16) xor 0xff) + ct.drop(2)) } else put(k, v) } } }
        assertThat(http("POST", "/api/rpc", tampered.toString()).code).isEqualTo(401)

        // The code pairs one device only: it was replaced after success.
        assertThat(Client(c.code, null).pair().code).isEqualTo(403)
    }

    @Test fun `with pairing closed nobody new can pair, a paired phone carries on, and a restart keeps its session`() {
        val c = Client(pairing.currentOffer().code, null)
        assertThat(c.pair().code).isEqualTo(200)
        // The TV left its setup screen with the phone remote on: pairing closes, the session stays.
        pairing.pairingOpen = false
        val refused = http("POST", "/api/pair/start", buildJsonObject { put("a", CompanionCrypto.dhKeyPair().public.toString(16)) }.toString())
        assertThat(refused.code).isEqualTo(403)
        assertThat(refused.body).contains("Phone & web setup")
        assertThat(c.call("echo", buildJsonObject { put("x", 1) })["ok"]!!.jsonPrimitive.content).isEqualTo("true")
        // The app went to the background and came back: the server stops and starts again, sessions kept.
        server.close(keepSessions = true)
        assertThat(server.isRunning).isFalse()
        server = CompanionServer(pairing, { _, p -> p }, bind = java.net.InetAddress.getLoopbackAddress()).start()
        server.allowHosts(listOf("127.0.0.1"))
        assertThat(c.call("echo", buildJsonObject { put("x", 2) })["ok"]!!.jsonPrimitive.content).isEqualTo("true")
        // A plain close (the phone remote off) ends every session.
        server.close()
        assertThat(pairing.activeSessions).isEmpty()
    }

    @Test fun `wrong codes rotate the code and are rate limited`() {
        val first = pairing.currentOffer().code
        repeat(5) { assertThat(Client(if (first == "000000") "111111" else "000000", null).pair().code).isEqualTo(403) }
        assertThat(pairing.currentOffer().code).isNotEqualTo(first) // rotated after 5 failures
        repeat(5) { Client("999998", null).pair() }
        assertThat(Client("999997", null).pair().code).isEqualTo(429) // > 10 attempts a minute from one address
        now += 61_000
        assertThat(Client(pairing.currentOffer().code, null).pair().code).isEqualTo(200)
    }

    @Test fun `codes and sessions expire`() {
        val offer = pairing.currentOffer()
        now += 5 * 60_000 + 1
        assertThat(Client(offer.code, null).pair().code).isEqualTo(403) // stale code: a new one is shown on the TV
        val c = Client(pairing.currentOffer().code, null)
        assertThat(c.pair().code).isEqualTo(200)
        now += 31 * 60_000
        assertThat(http("POST", "/api/rpc", c.envelope("echo")).code).isEqualTo(401)
    }

    @Test fun `QR secret is required when the page says it scanned`() {
        val offer = pairing.currentOffer()
        assertThat(Client(offer.code, "wrong-secret").pair().code).isEqualTo(403)
        assertThat(Client(pairing.currentOffer().code, pairing.currentOffer().qrSecret).pair().code).isEqualTo(200)
    }

    /** Runs the page's real crypto (crypto-core.js + aes-js + js-sha256) in Node against this server. */
    @Test fun `browser crypto interoperates with the TV`() {
        val node = listOf("node", "/usr/local/bin/node", "/usr/bin/node").firstOrNull { runCatching { ProcessBuilder(it, "--version").start().waitFor() == 0 }.getOrDefault(false) }
        assumeTrue("node not installed", node != null)
        val res = File(javaClass.getResource("/companion/crypto-core.js")!!.toURI()).parentFile
        val script = File.createTempFile("companion", ".js").apply {
            writeText(
                """
                const fs = require('fs'), vm = require('vm'), path = require('path');
                globalThis.sha256 = require(path.join(process.argv[2], 'sha256.js'));
                globalThis.aesjs = require(path.join(process.argv[2], 'aes.js'));
                vm.runInThisContext(fs.readFileSync(path.join(process.argv[2], 'crypto-core.js'), 'utf8'));
                const C = globalThis.MagCrypto, base = process.argv[3], code = process.argv[4], qr = process.argv[5];
                const post = async (p, b) => { const r = await fetch(base + p, { method: 'POST', body: JSON.stringify(b) }); const j = await r.json(); if (!r.ok) throw new Error(j.error); return j; };
                (async () => {
                  const mine = C.keyPair();
                  const start = await post('/api/pair/start', { a: mine.pub.toString(16) });
                  const keys = C.deriveKeys(mine, start.b, code, qr);
                  const done = await post('/api/pair/finish', { hid: start.hid, proof: C.hex(C.hmac(keys.mac, C.utf8('client|' + start.hid))), qr: 'true' });
                  if (C.hex(C.hmac(keys.mac, C.utf8('server|' + start.hid))) !== done.proof) throw new Error('server proof');
                  const reply = await post('/api/rpc', C.seal(keys, done.sid, 1, JSON.stringify({ method: 'echo', params: { from: 'node ✓' } })));
                  console.log(C.open(keys, done.sid, reply));
                })().catch(e => { console.error(e.message); process.exit(1); });
                """.trimIndent(),
            )
        }
        val offer = pairing.currentOffer()
        val p = ProcessBuilder(node, script.absolutePath, res.absolutePath, base, offer.code, offer.qrSecret).redirectErrorStream(true).start()
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue()
        val out = p.inputStream.readBytes().decodeToString().trim()
        assertThat(p.exitValue()).isEqualTo(0)
        assertThat(json(out)["result"]!!.jsonObject["from"]!!.jsonPrimitive.content).isEqualTo("node ✓")
        assertThat(calls.last().first).isEqualTo("echo")
    }
}
