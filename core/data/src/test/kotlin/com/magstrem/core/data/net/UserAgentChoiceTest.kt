package com.magstrem.core.data.net

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.HttpIdentity
import com.magstrem.core.data.HttpFetcher
import com.magstrem.core.model.UserAgentChoice
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The user agent picked in Settings goes out with playlist, guide and Xtream requests; a playlist's own wins. */
class UserAgentChoiceTest {
    private lateinit var server: MockWebServer
    private val fetcher = HttpFetcher(OkHttpClient())

    @Before fun setUp() { server = MockWebServer().apply { start() } }

    @After fun tearDown() {
        HttpIdentity.chosen = null
        server.close()
    }

    private fun agentOfNextFetch(own: String?): String? = runBlocking {
        server.enqueue(MockResponse.Builder().body("#EXTM3U\n").build())
        fetcher.fetch(server.url("/list.m3u").toString(), own) { it.readBytes() }
        server.takeRequest().headers["User-Agent"]
    }

    @Test fun `the app's own user agent until another is picked`() {
        assertThat(agentOfNextFetch(null)).isEqualTo(HttpIdentity.APP_DEFAULT)
        HttpIdentity.chosen = UserAgentChoice.VLC.value
        assertThat(agentOfNextFetch(null)).isEqualTo("VLC/3.0.21 LibVLC/3.0.21")
        HttpIdentity.chosen = UserAgentChoice.APP.value
        assertThat(agentOfNextFetch(null)).isEqualTo(HttpIdentity.APP_DEFAULT)
    }

    @Test fun `a user agent the playlist asks for wins over the one picked`() {
        HttpIdentity.chosen = UserAgentChoice.KODI.value
        assertThat(agentOfNextFetch("Box/1.0")).isEqualTo("Box/1.0")
        assertThat(agentOfNextFetch("  ")).isEqualTo(UserAgentChoice.KODI.value) // blank counts as none
    }

    @Test fun `Xtream logins and lists use the picked user agent`() {
        HttpIdentity.chosen = UserAgentChoice.ANDROID.value
        server.enqueue(MockResponse.Builder().body("""{"user_info":{"auth":1,"status":"Active"},"server_info":{}}""").build())
        XtreamClient(OkHttpClient()).authenticate(XtreamCredentials(server.url("/").toString(), "u", "p"))
        assertThat(server.takeRequest().headers["User-Agent"]).isEqualTo(UserAgentChoice.ANDROID.value)
    }

    @Test fun `every choice but the app's own carries a user agent`() {
        for (c in UserAgentChoice.entries) {
            if (c == UserAgentChoice.APP) assertThat(c.value).isNull() else assertThat(c.value).isNotEmpty()
        }
    }
}
