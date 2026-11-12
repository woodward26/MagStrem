package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.TickerFeed
import com.magstrem.core.model.TickerItem
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Test
import java.util.zip.GZIPInputStream

/**
 * Score ticker entries from real ESPN scoreboards recorded on 2026-11-08 (resources espn/live-2026-11-08), and
 * the status wording ESPN uses for games that went to overtime or did not happen, from a minimal scoreboard.
 */
class EspnTickerTest {
    private var extra: Map<String, String> = emptyMap()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                extra[path]?.let { return MockResponse.Builder().body(Buffer().writeUtf8(it)).build() }
                val league = path.removePrefix("/site/v2/sports/").removeSuffix("/scoreboard").replace('/', '_')
                val res = javaClass.getResourceAsStream("/espn/live-2026-11-08/sb_$league.json.gz") ?: return MockResponse.Builder().code(404).build()
                return MockResponse.Builder().body(Buffer().writeUtf8(GZIPInputStream(res).bufferedReader().use { it.readText() })).build()
            }
        }
        start()
    }
    private val espn = EspnProvider(OkHttpClient(), base = server.url("/"))

    @After fun stop() = server.close()

    @Test fun `scores come live first, then finished, then still to start, with the league logo`() {
        val nba = espn.tickerScores(TickerFeed.NBA)
        assertThat(nba).hasSize(7)
        assertThat(nba.map { it.state }).isInOrder(compareBy<TickerItem.State> { it.ordinal })
        val lakers = nba.first { it.away == "LAL" }
        assertThat(lakers.state).isEqualTo(TickerItem.State.LIVE)
        assertThat(lakers.home).isEqualTo("DET")
        assertThat(lakers.awayScore to lakers.homeScore).isEqualTo("97" to "94")
        assertThat(lakers.detail).isEqualTo("4:48 - 4th")
        val bulls = nba.first { it.home == "CHI" }
        assertThat(bulls.state).isEqualTo(TickerItem.State.FINAL)
        assertThat(bulls.detail).isEqualTo("FINAL")
        assertThat(bulls.awayScore to bulls.homeScore).isEqualTo("127" to "121")
        // Games not started carry no score: a 0–0 that has not happened would be made up.
        assertThat(nba.filter { it.state == TickerItem.State.UPCOMING }.map { it.awayScore to it.homeScore }.toSet()).containsExactly(null to null)
        assertThat(nba.first().leagueLogo).isEqualTo("https://a.espncdn.com/i/teamlogos/leagues/500/nba.png")

        val nfl = espn.tickerScores(TickerFeed.NFL)
        assertThat(nfl.count { it.state == TickerItem.State.FINAL }).isEqualTo(13)
        assertThat(espn.tickerScores(TickerFeed.NEWS)).isEmpty()
    }

    @Test fun `overtime and postponed finals are shortened the way scoreboards print them`() {
        fun event(id: String, short: String) = """{"id":"$id","date":"2026-11-08T20:00Z","status":{"type":{"state":"post","shortDetail":"$short"}},
            "competitions":[{"competitors":[{"homeAway":"home","score":"3","team":{"abbreviation":"FLA"}},{"homeAway":"away","score":"2","team":{"abbreviation":"TOR"}}]}]}"""
        extra = mapOf("/site/v2/sports/hockey/nhl/scoreboard" to """{"events":[${event("1", "Final/OT")},${event("2", "Final/SO")},${event("3", "Postponed")}]}""")
        assertThat(espn.tickerScores(TickerFeed.NHL).map { it.detail }).containsExactly("F/OT", "F/SO", "POSTPONED").inOrder()
    }

    @Test fun `headlines are the league's article headlines, trimmed and without repeats`() {
        extra = mapOf("/site/v2/sports/football/nfl/news" to """{"articles":[{"headline":" First "},{"headline":"First"},{"headline":"Second"},{"headline":""},{"headline":"Third"}]}""")
        assertThat(espn.headlines(TickerFeed.NFL, 2)).containsExactly("First", "Second").inOrder()
        assertThat(server.takeRequest().url.queryParameter("limit")).isEqualTo("2")
    }
}
