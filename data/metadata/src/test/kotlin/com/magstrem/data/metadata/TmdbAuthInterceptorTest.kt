package com.magstrem.data.metadata

import com.google.common.truth.Truth.assertThat
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class TmdbAuthInterceptorTest {
    private val server = MockWebServer().apply { start() }
    private var credential: TmdbCredential? = null
    private val client = TmdbClient(OkHttpClient(), { credential }, apiBase = server.url("/3/"))

    @After fun stop() = server.close()

    @Test fun `no key - nothing is sent and the caller gets TMDB_KEY_MISSING`() {
        val e = assertThrows(TmdbKeyMissingException::class.java) { client.validate() }
        assertThat(e.message).isEqualTo("TMDB_KEY_MISSING")
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test fun `the key is read at request time, and the token wins over the key`() {
        server.enqueue(MockResponse.Builder().body("{}").build())
        credential = TmdbCredential("v3key", null)
        client.validate()
        val first = server.takeRequest()
        assertThat(first.url.encodedPath).isEqualTo("/3/configuration")
        assertThat(first.url.queryParameter("api_key")).isEqualTo("v3key")

        server.enqueue(MockResponse.Builder().body("{}").build())
        credential = TmdbCredential("v3key", "v4token")
        client.validate()
        val second = server.takeRequest()
        assertThat(second.headers["Authorization"]).isEqualTo("Bearer v4token")
        assertThat(second.url.queryParameter("api_key")).isNull()

        server.enqueue(MockResponse.Builder().code(401).body("{}").build())
        assertThat(assertThrows(MetadataException::class.java) { client.validate() }.kind).isEqualTo(MetadataException.Kind.INVALID_KEY)
        assertThat(credential.toString()).doesNotContain("v4token")
    }
}
