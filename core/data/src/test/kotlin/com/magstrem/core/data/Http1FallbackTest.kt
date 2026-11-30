package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** A server that resets downloads over HTTP/2: remembered, and fetched over HTTP/1.1 from then on. */
class Http1FallbackTest {
    private lateinit var server: MockWebServer
    private val resets = AtomicInteger(1)

    @Before fun setUp() {
        server = MockWebServer()
        repeat(3) { server.enqueue(MockResponse.Builder().body("guide").build()) }
        server.start()
    }

    @After fun tearDown() = server.close()

    // The test server speaks HTTP/1.1 only, so the reset is simulated where OkHttp would raise it.
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        if (resets.getAndDecrement() > 0) throw StreamResetException(ErrorCode.PROTOCOL_ERROR)
        chain.proceed(chain.request())
    }.build()

    @Test fun `a reset download says to retry, and the host is then fetched over HTTP 1_1 for a week`() = runBlocking {
        val hosts = Http1Hosts.InMemory()
        val fetcher = HttpFetcher(http, hosts)
        val url = server.url("/guide.xml").toString()
        val e = runCatching { fetcher.fetch(url, null) { it.readBytes().decodeToString() } }.exceptionOrNull()
        assertThat(e).isInstanceOf(Http2FallbackException::class.java)
        assertThat(hosts.prefersHttp1(server.hostName.lowercase(), System.currentTimeMillis())).isTrue()
        assertThat(fetcher.fetch(url, null) { it.readBytes().decodeToString() }).isEqualTo("guide")
        // A week later HTTP/2 is tried again.
        assertThat(hosts.prefersHttp1(server.hostName.lowercase(), System.currentTimeMillis() + Http1Hosts.REMEMBER_MS + 1)).isFalse()
    }

    @Test fun `a second reset on a host already on HTTP 1_1 is an ordinary failure`() {
        resets.set(2)
        val hosts = Http1Hosts.InMemory()
        val fetcher = HttpFetcher(http, hosts)
        val url = server.url("/guide.xml").toString()
        runBlocking { runCatching { fetcher.fetch(url, null) { } } }
        val e = assertThrows(java.io.IOException::class.java) { runBlocking { fetcher.fetch(url, null) { } } }
        assertThat(e).isNotInstanceOf(Http2FallbackException::class.java)
    }
}
