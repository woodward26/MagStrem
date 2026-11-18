package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Team badges from TheSportsDB's team search (v1 `searchteams.php?t=`), answered here in the documented shape:
 * `{"teams": [{"strTeam", "strLeague", "strBadge"}]}` (older answers name the field `strTeamBadge`).
 */
class TheSportsDbBadgeTest {
    private val requests = mutableListOf<String>()
    @Volatile private var code = 200
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.url.toString()
                val body = when (request.url.queryParameter("t")) {
                    "Rangers" -> """{"teams":[
                        {"idTeam":"1","strTeam":"Rangers","strLeague":"Scottish Premiership","strBadge":"https://img.example/rangers-fc.png"},
                        {"idTeam":"2","strTeam":"New York Rangers","strLeague":"NHL","strBadge":"https://img.example/nyr.png"},
                        {"idTeam":"3","strTeam":"Texas Rangers","strLeague":"MLB","strBadge":"https://img.example/tex.png"}]}"""
                    "Old Club" -> """{"teams":[{"idTeam":"9","strTeam":"Old Club","strLeague":"Some League","strTeamBadge":"https://img.example/old.png"}]}"""
                    "Arsenal" -> """{"teams":[{"idTeam":"4","strTeam":"Arsenal","strLeague":"English Premier League","strBadge":"https://img.example/ars.png","zz_new_field":{"a":1}}]}"""
                    else -> """{"teams":null}"""
                }
                return MockResponse.Builder().code(code).body(body).build()
            }
        }
        start()
    }
    private val tsdb = TheSportsDbProvider(OkHttpClient(), "user-key", server.url("/v1/"), server.url("/v2/"))

    @After fun stop() = server.close()

    @Test fun `the team in the game's league is picked when the name matches several`() {
        assertThat(tsdb.teamBadge("Rangers", "NHL")).isEqualTo("https://img.example/nyr.png")
        assertThat(tsdb.teamBadge("Rangers", "MLB")).isEqualTo("https://img.example/tex.png")
        assertThat(tsdb.teamBadge("Arsenal", "Premier League")).isEqualTo("https://img.example/ars.png") // loose league names
        assertThat(tsdb.teamBadge("Rangers", null)).isEqualTo("https://img.example/rangers-fc.png") // no league: the first
        // The viewer's key is in the path, the name in the documented query parameter.
        assertThat(requests.first()).contains("/v1/user-key/searchteams.php?t=Rangers")
    }

    @Test fun `the older badge field is read, and no team means no badge`() {
        assertThat(tsdb.teamBadge("Old Club", "Some League")).isEqualTo("https://img.example/old.png")
        assertThat(tsdb.teamBadge("Nobody FC", "NBA")).isNull()
        assertThat(tsdb.teamBadge(" ", "NBA")).isNull()
    }

    @Test fun `a failed request throws, so it is not mistaken for a missing team`() {
        code = 500
        assertThrows(SportsException::class.java) { tsdb.teamBadge("Arsenal", "Premier League") }
    }
}
