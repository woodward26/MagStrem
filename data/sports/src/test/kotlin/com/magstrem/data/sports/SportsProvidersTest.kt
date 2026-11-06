package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SportsProvidersTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val now = Instant.parse("2026-11-06T21:00:00Z").toEpochMilli()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                val q = request.url
                return when {
                    // football-data.org
                    p == "/v4/matches" && request.headers["X-Auth-Token"] != "fd" -> code(401)
                    p == "/v4/matches" && q.queryParameter("status") == "IN_PLAY,PAUSED" -> ok("""{"matches":[$FD_LIVE]}""")
                    p == "/v4/matches" -> ok("""{"matches":[$FD_LIVE,$FD_LATE]}""")
                    p == "/v4/competitions/2021/standings" -> ok(FD_TABLE)
                    p == "/v4/competitions/2001/standings" -> code(403)
                    // TheSportsDB v1
                    p == "/v1/free/eventsday.php" -> ok(if (q.queryParameter("d") == "2026-11-06") """{"events":[$TSDB_EVENT,$TSDB_NBA]}""" else """{"events":null}""")
                    p == "/v1/free/lookupevent.php" -> ok("""{"events":[$TSDB_EVENT]}""")
                    p == "/v1/free/lookupeventstats.php" -> ok("""{"eventstats":[{"strStat":"Ball Possession","intHome":"58","intAway":"42"},{"strStat":"Shots on Goal","intHome":"6","intAway":"2"}]}""")
                    p == "/v1/free/searchteams.php" -> ok("""{"teams":[{"idTeam":"133612","strTeam":"Manchester United","strTeamShort":"MUN","strTeamAlternate":"Man United, Man Utd","strBadge":"b.png","strCountry":"England"}]}""")
                    p == "/v1/free/lookuptable.php" -> ok("""{"table":[{"intRank":"1","idTeam":"133604","strTeam":"Arsenal","intPlayed":"10","intWin":"8","intDraw":"1","intLoss":"1","intGoalsFor":"20","intGoalsAgainst":"6","intPoints":"25","strForm":"WWDWW"}]}""")
                    p == "/v2/livescore/all" -> code(401) // free key: premium endpoint refused
                    else -> code(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun ok(b: String) = MockResponse.Builder().body(b).build()
    private fun code(c: Int) = MockResponse.Builder().code(c).build()
    private fun fd(token: String = "fd") = FootballDataProvider(http, token, server.url("/v4/"))
    private fun tsdb() = TheSportsDbProvider(http, "free", server.url("/v1/"), server.url("/v2/"), clock = { now })

    @Test fun `football-data fixtures are filtered to the viewer's local date`() {
        val london = fd().fixtures(LocalDate.parse("2026-11-06"), ZoneId.of("Europe/Berlin")) // 23:30 UTC = 00:30 on the 7th
        assertThat(london.map { it.title }).containsExactly("Arsenal FC vs Chelsea FC")
        // 23:30 UTC on the 6th is already the 7th in Tokyo.
        val tokyo = fd().fixtures(LocalDate.parse("2026-11-07"), ZoneId.of("Asia/Tokyo"))
        assertThat(tokyo.map { it.title }).contains("Liverpool FC vs Everton FC")
        val f = london.single()
        assertThat(f.id).isEqualTo("FOOTBALL_DATA:500")
        assertThat(f.status).isEqualTo(MatchStatus.LIVE)
        assertThat(f.scoreLine).isEqualTo("1 – 0")
        assertThat(f.home.alternates).containsExactly("Arsenal", "ARS")
        assertThat(f.clock).isNull() // minute is not published on the free plan
    }

    @Test fun `football-data standings, plan restrictions and bad keys are typed`() {
        val table = fd().standings("FOOTBALL_DATA:2021")
        assertThat(table.single().team.name).isEqualTo("Arsenal FC")
        assertThat(table.single().points).isEqualTo(25)
        assertThat(assertThrows(SportsException::class.java) { fd().standings("FOOTBALL_DATA:2001") }.kind).isEqualTo(SportsException.Kind.NOT_AVAILABLE_ON_PLAN)
        assertThat(assertThrows(SportsException::class.java) { fd("wrong").live() }.kind).isEqualTo(SportsException.Kind.INVALID_KEY)
    }

    @Test fun `thesportsdb multi-sport fixtures, stats and teams`() {
        val list = tsdb().fixtures(LocalDate.parse("2026-11-06"), ZoneId.of("UTC"))
        assertThat(list.map { it.sport }).containsExactly(Sport.SOCCER, Sport.BASKETBALL).inOrder()
        val match = list.first()
        assertThat(match.status).isEqualTo(MatchStatus.LIVE)
        assertThat(match.clock).isEqualTo("63'")
        val d = tsdb().detail(match.id)
        assertThat(d.possessionHome).isEqualTo(58)
        assertThat(d.stats.map { it.name }).containsExactly("Ball Possession", "Shots on Goal")
        assertThat(d.downAndDistance).isNull()
        val team = tsdb().searchTeams("man").single()
        assertThat(team.alternates).containsExactly("Man United", "Man Utd", "MUN")
        assertThat(tsdb().standings("THESPORTSDB:4328").single().form).isEqualTo("WWDWW")
    }

    @Test fun `free key falls back from premium livescore to the schedule`() {
        val p = tsdb()
        val live = p.live()
        assertThat(p.liveIsRealtime).isFalse()
        assertThat(live.map { it.home.name }).containsExactly("Arsenal") // the scheduled NBA game is not live
    }

    @Test fun `rate limiter waits once the window is full`() {
        var t = 0L
        val sleeps = mutableListOf<Long>()
        val limiter = RateLimiter(2, 60_000, now = { t }, sleep = { sleeps += it; t += it })
        repeat(3) { limiter.acquire() }
        assertThat(sleeps).containsExactly(60_005L)
    }

    private companion object {
        const val FD_LIVE = """{"id":500,"utcDate":"2026-11-06T20:00:00Z","status":"IN_PLAY","matchday":11,
            "competition":{"id":2021,"name":"Premier League","emblem":"pl.png"},"area":{"name":"England"},
            "homeTeam":{"id":57,"name":"Arsenal FC","shortName":"Arsenal","tla":"ARS","crest":"ars.png"},
            "awayTeam":{"id":61,"name":"Chelsea FC","shortName":"Chelsea","tla":"CHE"},
            "score":{"fullTime":{"home":1,"away":0},"halfTime":{"home":1,"away":0}}}"""
        const val FD_LATE = """{"id":501,"utcDate":"2026-11-06T23:30:00Z","status":"TIMED","competition":{"id":2021,"name":"Premier League"},
            "homeTeam":{"id":64,"name":"Liverpool FC"},"awayTeam":{"id":62,"name":"Everton FC"},"score":{"fullTime":{"home":null,"away":null}}}"""
        const val FD_TABLE = """{"standings":[{"type":"HOME","table":[]},{"type":"TOTAL","table":[{"position":1,"team":{"id":57,"name":"Arsenal FC"},"playedGames":10,"won":8,"draw":1,"lost":1,"points":25,"goalsFor":20,"goalsAgainst":6}]}]}"""
        const val TSDB_EVENT = """{"idEvent":"999","strEvent":"Arsenal vs Chelsea","strSport":"Soccer","idLeague":"4328","strLeague":"English Premier League",
            "strHomeTeam":"Arsenal","strAwayTeam":"Chelsea","idHomeTeam":"133604","idAwayTeam":"133610","intHomeScore":"1","intAwayScore":"0",
            "strTimestamp":"2026-11-06T20:00:00","strStatus":"2H","strProgress":"63","strVenue":"Emirates Stadium"}"""
        const val TSDB_NBA = """{"idEvent":"1000","strSport":"Basketball","idLeague":"4387","strLeague":"NBA","strHomeTeam":"Lakers","strAwayTeam":"Celtics",
            "strTimestamp":"2026-11-06T23:59:00+00:00","strStatus":"NS"}"""
    }
}
