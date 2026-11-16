package com.magstrem.data.wetrakr

import com.google.common.truth.Truth.assertThat
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class WeTrakrClientTest {
    private val server = MockWebServer().apply { start() }
    private var creds: WeTrakrCredentials? = WeTrakrCredentials("app-key-1234", "access-1")
    private val client = WeTrakrClient(OkHttpClient(), { creds }, "MagStremAI-test/1.0", server.url("/"))

    @After fun stop() = server.close()

    private fun respond(code: Int, body: String = "{}") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun `every request carries the app key, version and the own user agent, account calls the token`() {
        respond(200)
        client.validateAppKey()
        val pub = server.takeRequest()
        assertThat(pub.url.encodedPath).isEqualTo("/movies/126")
        assertThat(pub.headers["wetrakr-api-key"]).isEqualTo("app-key-1234")
        assertThat(pub.headers["wetrakr-api-version"]).isEqualTo("1")
        assertThat(pub.headers["User-Agent"]).isEqualTo("MagStremAI-test/1.0")
        assertThat(pub.headers["Authorization"]).isNull() // public read: no user token sent

        respond(200)
        client.validateAccount()
        val acct = server.takeRequest()
        assertThat(acct.url.encodedPath).isEqualTo("/account/settings")
        assertThat(acct.headers["Authorization"]).isEqualTo("Bearer access-1")
    }

    @Test fun `without an app key nothing is sent, and account calls need a sign-in`() {
        creds = null
        assertThat(assertThrows(WeTrakrException::class.java) { client.validateAppKey() }.kind).isEqualTo(WeTrakrException.Kind.NOT_CONFIGURED)
        creds = WeTrakrCredentials("k", null)
        assertThat(assertThrows(WeTrakrException::class.java) { client.validateAccount() }.kind).isEqualTo(WeTrakrException.Kind.SIGNED_OUT)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test fun `refused keys and tokens are told apart`() {
        respond(401, """{"error":"INVALID_CLIENT"}""")
        assertThat(assertThrows(WeTrakrException::class.java) { client.validateAppKey() }.kind).isEqualTo(WeTrakrException.Kind.BAD_APP_KEY)
        respond(401, """{"error":"TOKEN_REVOKED"}""")
        val e = assertThrows(WeTrakrException::class.java) { client.validateAccount() }
        assertThat(e.kind).isEqualTo(WeTrakrException.Kind.SIGNED_OUT)
        assertThat(e.code).isEqualTo("TOKEN_REVOKED")
    }

    @Test fun `device sign-in follows the documented status codes`() {
        respond(200, """{"device_code":"dev-secret","user_code":"AB12CD","verification_url":"https://wetrakr.com/activate","expires_in":600,"interval":5}""")
        val code = client.deviceCode()
        assertThat(code.userCode).isEqualTo("AB12CD")
        assertThat(code.qrUrl).isEqualTo("https://wetrakr.com/activate?code=AB12CD")
        assertThat(code.toString()).doesNotContain("dev-secret")
        assertThat(server.takeRequest().body!!.utf8()).contains("\"client_id\":\"app-key-1234\"")

        respond(400, """{"error":"authorization_pending"}""")
        assertThat(client.pollDevice("dev-secret")).isEqualTo(DevicePoll.Pending)
        assertThat(server.takeRequest().body!!.utf8()).contains("\"code\":\"dev-secret\"")
        respond(429); assertThat(client.pollDevice("dev-secret")).isEqualTo(DevicePoll.SlowDown)
        respond(410); assertThat(client.pollDevice("dev-secret")).isEqualTo(DevicePoll.Expired)
        respond(418); assertThat(client.pollDevice("dev-secret")).isEqualTo(DevicePoll.Denied)
        respond(200, """{"access_token":"a2","refresh_token":"r2","expires_in":604800}""")
        val granted = client.pollDevice("dev-secret") as DevicePoll.Granted
        assertThat(granted.tokens.accessToken).isEqualTo("a2")
        assertThat(granted.tokens.toString()).doesNotContain("a2")
    }

    @Test fun `refresh reads the rotated token under either name`() {
        respond(200, """{"access_token":"a3","new_refresh_token":"r3","expires_in":100}""")
        val t = client.refresh("r2")
        assertThat(t.refreshToken).isEqualTo("r3")
        assertThat(t.expiresInSec).isEqualTo(100)
    }

    @Test fun `scrobble events - watched on stop past the threshold, paused below, unknown titles change nothing`() {
        val movie = ScrobbleMedia.Movie("Dune", 2021, WeTrakrIds(tmdb = 438631, imdb = "tt1160419"))
        respond(201, """{"action":"start","progress":1}""")
        assertThat(client.scrobble(ScrobbleAction.START, movie, 1.0, 80, "0.29.0")).isEqualTo(ScrobbleOutcome.Recorded(false, "start"))
        val start = server.takeRequest()
        assertThat(start.url.encodedPath).isEqualTo("/scrobble/start")
        assertThat(start.url.queryParameter("min_progress")).isEqualTo("80")
        assertThat(start.headers["Authorization"]).isEqualTo("Bearer access-1")
        assertThat(start.body!!.utf8()).contains("\"tmdb\":438631")

        respond(200, """{"action":"pause"}""")
        client.scrobble(ScrobbleAction.PAUSE, movie, 40.0, 80, null)
        assertThat(server.takeRequest().url.queryParameter("min_progress")).isNull() // pause takes no threshold

        respond(201, """{"action":"scrobble"}""")
        assertThat((client.scrobble(ScrobbleAction.STOP, movie, 92.0, 80, null) as ScrobbleOutcome.Recorded).watched).isTrue()
        respond(200, """{"action":"pause"}""")
        assertThat((client.scrobble(ScrobbleAction.STOP, movie, 30.0, 80, null) as ScrobbleOutcome.Recorded).watched).isFalse()
        respond(404)
        assertThat(client.scrobble(ScrobbleAction.START, movie, 0.0, 80, null)).isEqualTo(ScrobbleOutcome.NotFound)
        repeat(3) { server.takeRequest() }

        val episode = ScrobbleMedia.Episode("Severance", 2022, WeTrakrIds(tvdb = 371980), 2, 3)
        respond(201)
        client.scrobble(ScrobbleAction.START, episode, 0.0, 80, null)
        val body = server.takeRequest().body!!.utf8()
        assertThat(body).contains("\"show\":{\"title\":\"Severance\"")
        assertThat(body).contains("\"episode\":{\"season\":2,\"number\":3}")
    }
}
