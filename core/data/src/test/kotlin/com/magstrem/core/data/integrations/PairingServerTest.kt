package com.magstrem.core.data.integrations

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList

class PairingServerTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val saved = CopyOnWriteArrayList<String>()
    private val finished = CopyOnWriteArrayList<PairingServer.Finish>()

    private fun server(timeoutMs: Long = 60_000) = PairingServer(
        loopback, "TMDB API key", isUrl = false,
        check = { v -> if (v.startsWith("good")) { saved += v; null } else "That key was not accepted." },
        timeoutMs = timeoutMs, onFinished = { finished += it },
    ).start()

    private data class Reply(val code: Int, val body: String)

    private fun get(url: String): Reply = (URL(url).openConnection() as HttpURLConnection).run {
        val c = responseCode; Reply(c, (if (c < 400) inputStream else errorStream)?.bufferedReader()?.readText().orEmpty())
    }

    private fun post(s: PairingServer, token: String, secret: String, raw: String? = null): Reply =
        (URL(s.url.substringBefore('?')).openConnection() as HttpURLConnection).run {
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body = raw ?: "token=${URLEncoder.encode(token, "UTF-8")}&secret=${URLEncoder.encode(secret, "UTF-8")}"
            outputStream.use { it.write(body.toByteArray()) }
            val c = responseCode; Reply(c, (if (c < 400) inputStream else errorStream)?.bufferedReader()?.readText().orEmpty())
        }

    @Test fun `never binds every interface, and picks a private LAN address`() {
        assertThrows(IllegalArgumentException::class.java) { PairingServer(InetAddress.getByName("0.0.0.0"), "x", false, { null }) }
        val picked = PairingServer.pickLanAddress(listOf(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("0.0.0.0"), InetAddress.getByName("fe80::1"), InetAddress.getByName("192.168.1.20")))
        assertThat(picked?.hostAddress).isEqualTo("192.168.1.20")
        assertThat(PairingServer.pickLanAddress(listOf(InetAddress.getByName("127.0.0.1")))).isNull()
    }

    @Test fun `the form needs the token, one good submit saves and stops, and the token is then spent`() {
        val s = server()
        assertThat(s.url).startsWith("http://127.0.0.1:")
        assertThat(get(s.url.substringBefore('?') + "?token=wrong").code).isEqualTo(403)
        val form = get(s.url)
        assertThat(form.code).isEqualTo(200)
        assertThat(form.body).contains("name=\"token\" value=\"${s.token}\"")
        assertThat(form.body).doesNotContain("<script")
        assertThat(post(s, "wrong", "good-key").code).isEqualTo(403)
        val ok = post(s, s.token, "good-key-123")
        assertThat(ok.code).isEqualTo(200)
        assertThat(ok.body).doesNotContain("good-key-123") // never echoed
        assertThat(saved).containsExactly("good-key-123")
        Thread.sleep(200)
        assertThat(s.isRunning).isFalse()
        assertThat(finished).containsExactly(PairingServer.Finish.SAVED)
    }

    @Test fun `a refused value is not echoed, three refusals stop the server, and big bodies get 413`() {
        val s = server()
        assertThat(post(s, s.token, "x".repeat(5_000)).code).isEqualTo(413)
        val bad = post(s, s.token, "bad-secret-value")
        assertThat(bad.code).isEqualTo(400)
        assertThat(bad.body).doesNotContain("bad-secret-value")
        assertThat(post(s, s.token, "bad-2").code).isEqualTo(400)
        assertThat(post(s, s.token, "bad-3").code).isEqualTo(400)
        Thread.sleep(200)
        assertThat(s.isRunning).isFalse()
        assertThat(finished).containsExactly(PairingServer.Finish.TOO_MANY_FAILURES)
        assertThat(saved).isEmpty()
    }

    @Test fun `it stops on its own after the timeout, and stop is safe twice`() {
        val s = server(timeoutMs = 300)
        Thread.sleep(1_800)
        assertThat(s.isRunning).isFalse()
        assertThat(finished).containsExactly(PairingServer.Finish.TIMED_OUT)
        s.stop(); s.stop()
        assertThat(finished).hasSize(1)
        val t1 = PairingServer.newToken(); val t2 = PairingServer.newToken()
        assertThat(t1).isNotEqualTo(t2)
        assertThat(t1.length).isEqualTo(22) // 128 bits, URL-safe base64
    }
}
