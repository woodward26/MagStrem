package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EventKind
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.TeamSide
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
 * Match-centre data parsed from real ESPN summary responses recorded on 2026-11-08 (resources
 * espn/live-2026-11-08): a finished Premier League match, a finished NFL game, and NBA and NHL games in
 * progress. Assertions use values visible in those responses.
 */
class EspnDetailTest {
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val league = request.url.encodedPath.removePrefix("/site/v2/sports/").removeSuffix("/summary").replace('/', '_')
                val res = javaClass.getResourceAsStream("/espn/live-2026-11-08/sum_$league.json.gz") ?: return MockResponse.Builder().code(404).build()
                val body = GZIPInputStream(res).bufferedReader().use { it.readText() }
                return MockResponse.Builder().body(Buffer().writeUtf8(body)).build()
            }
        }
        start()
    }
    private val espn = EspnProvider(OkHttpClient(), base = server.url("/"))

    @After fun stop() = server.close()

    @Test fun `soccer key events, leaders, form, head to head, odds and attendance`() {
        val d = espn.detail("ESPN:soccer/eng.1:401879240")
        assertThat(d.fixture.status).isEqualTo(MatchStatus.FINISHED)
        val first = d.events.first { it.kind == EventKind.GOAL }
        assertThat(first.player).isEqualTo("Alysson")
        assertThat(first.clock).isEqualTo("1'")
        assertThat(first.side).isEqualTo(TeamSide.AWAY) // Aston Villa at Old Trafford
        assertThat(first.wallclockMillis).isNotNull()
        assertThat(d.events.map { it.kind }).contains(EventKind.YELLOW_CARD)
        assertThat(d.events.map { it.kind }).contains(EventKind.PENALTY_GOAL)
        assertThat(d.leaders.map { it.category }).contains("Total Shots")
        assertThat(d.leaders.first { it.category == "Total Shots" && it.side == TeamSide.HOME }.player).isEqualTo("Bruno Fernandes")
        assertThat(d.headToHead).isEqualTo("MAN leads series 3-1-1")
        assertThat(d.odds).isEqualTo("MAN +100\u2003O/U 3.5 (DraftKings)")
        assertThat(d.attendance).isEqualTo(74149)
        assertThat(d.form[TeamSide.HOME]).hasSize(5)
        assertThat(d.form[TeamSide.AWAY]).hasSize(5)
        assertThat(d.form.values.flatten().toSet()).containsAnyOf("W", "D", "L")
        assertThat(d.stats.map { it.name }).contains("Shots")
    }

    @Test fun `american football scoring plays, leaders and win probability`() {
        val d = espn.detail("ESPN:football/nfl:401873045")
        assertThat(d.events).hasSize(9)
        assertThat(d.events.all { it.kind == EventKind.SCORE }).isTrue()
        assertThat(d.events.first().text).isEqualTo("Jason Sanders 23 Yd Field Goal")
        assertThat(d.events.first().side).isEqualTo(TeamSide.AWAY) // Jets at Chiefs
        assertThat(d.leaders.first { it.category == "Passing Yards" && it.side == TeamSide.HOME }.player).isEqualTo("Patrick Mahomes")
        assertThat(d.winProbabilityHome).isNotEmpty()
        assertThat(d.winProbabilityHome.size).isAtMost(120)
        assertThat(d.winProbabilityHome.last()).isEqualTo(1.0f)
        assertThat(d.lastPlay).isNull() // finished
    }

    @Test fun `hockey goals and basketball recent plays while live`() {
        val nhl = espn.detail("ESPN:hockey/nhl:401892677")
        val goals = nhl.events.filter { it.kind == EventKind.GOAL }
        assertThat(goals).hasSize(3)
        assertThat(goals.first().text).startsWith("Cole Perfetti Goal")
        assertThat(goals.first().side).isEqualTo(TeamSide.HOME) // Winnipeg at home
        assertThat(nhl.events.map { it.kind }).contains(EventKind.PENALTY)

        val nba = espn.detail("ESPN:basketball/nba:401909946")
        assertThat(nba.fixture.status.isLive).isTrue()
        assertThat(nba.events).hasSize(8)
        assertThat(nba.lastPlay).isEqualTo("Lakers offensive team rebound")
        assertThat(nba.leaders.map { it.category }.toSet()).containsAtLeast("Points", "Assists", "Rebounds")
        assertThat(nba.winProbabilityHome).isNotEmpty()
        // The match summary lists broadcasters as {"media": {"shortName": ...}}, unlike the scoreboard; without
        // them the match page could not find the viewer's channel for the game.
        assertThat(nba.fixture.broadcasts.map { it.name }).containsAtLeast("NBA TV", "Spectrum Sports Net")
    }

    @Test fun `team colours come from the summary header, as #rrggbb`() {
        // LAL at DET: values as published in the recorded summary (competitors[].team.color / alternateColor).
        val nba = espn.detail("ESPN:basketball/nba:401909946").fixture
        assertThat(nba.away.name).contains("Lakers")
        assertThat(nba.away.color).isEqualTo("#552583") // purple
        assertThat(nba.away.alternateColor).isEqualTo("#fdb927") // gold
        assertThat(nba.home.name).contains("Pistons")
        assertThat(nba.home.color).isEqualTo("#1d428a") // blue
        assertThat(nba.home.alternateColor).isEqualTo("#c8102e") // red
    }

    @Test fun `colour strings - with or without hash, short form, anything else rejected`() {
        assertThat(hexColor("552583")).isEqualTo("#552583")
        assertThat(hexColor(" #FDB927 ")).isEqualTo("#fdb927")
        assertThat(hexColor("fff")).isEqualTo("#ffffff")
        listOf(null, "", "#", "purple", "12345", "1234567", "ff00ff00", "gg0000").forEach { assertThat(hexColor(it)).isNull() }
    }
}
