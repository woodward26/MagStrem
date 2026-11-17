package com.magstrem.core.data.onboarding

import com.google.common.truth.Truth.assertThat
import com.magstrem.data.xtream.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

class PlaylistProbeTest {
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                fun ok(body: String) = MockResponse.Builder().body(body).build()
                return when {
                    p == "/good.m3u" -> ok("#EXTM3U url-tvg=\"x\"\n#EXTINF:-1,One\nhttp://a/1\n#EXTINF:-1,Two\nhttp://a/2\n")
                    p == "/page.html" -> ok("<html><body>Hello</body></html>")
                    p == "/guide.xml" -> ok("<?xml version=\"1.0\"?><tv></tv>")
                    p == "/guide.xml.gz" -> MockResponse.Builder().body(Buffer().write(gzip("<?xml version=\"1.0\"?><tv>"))).build()
                    p == "/player_api.php" -> when (request.url.queryParameter("username")) {
                        "ok" -> ok("""{"user_info":{"auth":1,"status":"Active","exp_date":"0","max_connections":"2"},"server_info":{}}""")
                        "denied" -> ok("""{"user_info":{"auth":0}}""")
                        null -> ok("""{"user_info":{"auth":0},"server_info":{}}""") // what a panel answers without a login
                        else -> MockResponse.Builder().code(401).build()
                    }
                    p == "/slow.m3u" -> MockResponse.Builder().body("#EXTM3U").headersDelay(3, TimeUnit.SECONDS).build()
                    p == "/broken.m3u" -> MockResponse.Builder().code(503).build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        start()
    }
    private val http = OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).connectTimeout(1, TimeUnit.SECONDS).build()
    private val probe = PlaylistProbe(http, XtreamClient(http), Dispatchers.IO)

    private fun gzip(s: String) = java.io.ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()
    private fun url(p: String) = server.url(p).toString()

    @After fun tearDown() = server.close()

    @Test fun `m3u test passes on a real header and names the real failure otherwise`() = runBlocking<Unit> {
        assertThat((probe.m3u(url("/good.m3u")) as ProbeResult.Ok).summary).contains("2 entries")
        assertThat((probe.m3u(url("/page.html")) as ProbeResult.Failed).message).isEqualTo("Not an M3U file — no #EXTM3U header at the start")
        assertThat((probe.m3u(url("/missing.m3u")) as ProbeResult.Failed).message).startsWith("HTTP 404")
        assertThat((probe.m3u(url("/broken.m3u")) as ProbeResult.Failed).message).startsWith("HTTP 503")
        assertThat((probe.m3u(url("/slow.m3u")) as ProbeResult.Failed).message).startsWith("Timeout — server unreachable")
        assertThat((probe.m3u("http://no-such-host.invalid/x.m3u") as ProbeResult.Failed).message).startsWith("Server name not found")
    }

    @Test fun `xtream test signs in, and a wrong login or 401 says check username and password`() = runBlocking<Unit> {
        assertThat((probe.xtream(url("/"), "ok", "p") as ProbeResult.Ok).summary).contains("2 connections allowed")
        assertThat((probe.xtream(url("/"), "denied", "p") as ProbeResult.Failed).message).contains("check username/password")
        assertThat((probe.xtream(url("/"), "locked", "p") as ProbeResult.Failed).message).contains("check username/password")
        assertThat(PlaylistDetector.describe(PlaylistDetector.HttpStatus(401))).isEqualTo("HTTP 401 — check username/password (or the account is not active)")
    }

    @Test fun `guide test accepts XMLTV, gzipped or not, and nothing else`() = runBlocking<Unit> {
        assertThat(probe.epg(url("/guide.xml"))).isInstanceOf(ProbeResult.Ok::class.java)
        assertThat(probe.epg(url("/guide.xml.gz"))).isInstanceOf(ProbeResult.Ok::class.java)
        assertThat((probe.epg(url("/page.html")) as ProbeResult.Failed).message).contains("Not an XMLTV guide")
    }

    @Test fun `I'm not sure tells Xtream, M3U and portals apart from fixtures`() = runBlocking<Unit> {
        // From the address alone.
        val xt = PlaylistDetector.fromUrl("http://line.example:8080/get.php?username=bob&password=secret&type=m3u_plus") as Detection.Found
        assertThat(xt.kind).isEqualTo(PlaylistKind.XTREAM)
        assertThat(xt.login!!.server).isEqualTo("http://line.example:8080")
        assertThat(xt.login!!.username).isEqualTo("bob")
        assertThat(xt.login.toString()).doesNotContain("secret")
        assertThat((PlaylistDetector.fromUrl("line.example:8080/player_api.php") as Detection.Found).kind).isEqualTo(PlaylistKind.XTREAM)
        assertThat((PlaylistDetector.fromUrl("http://portal.example/stalker_portal/c/") as Detection.Found).kind).isEqualTo(PlaylistKind.PORTAL)
        assertThat((PlaylistDetector.fromUrl("http://portal.example/portal.php") as Detection.Found).kind).isEqualTo(PlaylistKind.PORTAL)
        assertThat((PlaylistDetector.fromUrl("http://portal.example/server/load.php") as Detection.Found).kind).isEqualTo(PlaylistKind.PORTAL)
        assertThat((PlaylistDetector.fromUrl("https://cdn.example/list.m3u8") as Detection.Found).kind).isEqualTo(PlaylistKind.M3U)
        assertThat(PlaylistDetector.fromUrl("ftp://x/y")).isInstanceOf(Detection.Unknown::class.java)
        assertThat(PlaylistDetector.fromUrl("")).isInstanceOf(Detection.Unknown::class.java)
        // From what the address returns.
        assertThat((probe.detect(url("/good.m3u").replace(".m3u", ".m3u")) as Detection.Found).kind).isEqualTo(PlaylistKind.M3U)
        assertThat((probe.detect(url("/player_api.php")) as Detection.Found).kind).isEqualTo(PlaylistKind.XTREAM)
        val unknown = probe.detect(url("/page.html")) as Detection.Unknown
        assertThat(unknown.reason).contains("Pick the type yourself")
        assertThat((probe.detect(url("/gone")) as Detection.Unknown).reason).contains("HTTP 404")
    }

    @Test fun `heads and MAC addresses`() {
        assertThat(PlaylistDetector.fromHead("﻿#EXTM3U\n")).isEqualTo(PlaylistKind.M3U)
        assertThat(PlaylistDetector.fromHead("""{"user_info":{}}""")).isEqualTo(PlaylistKind.XTREAM)
        assertThat(PlaylistDetector.fromHead("<html>")).isNull()
        assertThat(PlaylistDetector.isXmltv("  <tv generator=\"x\">")).isTrue()
        assertThat(PlaylistDetector.isMac("00:1A:79:12:34:56")).isTrue()
        assertThat(PlaylistDetector.isMac("00-1A-79-12-34")).isFalse()
    }
}
