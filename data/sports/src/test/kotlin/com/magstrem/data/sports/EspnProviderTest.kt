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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Fixtures in test/resources/espn are trimmed copies of real site.api.espn.com responses (2026-11-06). */
class EspnProviderTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private fun res(name: String) = javaClass.getResourceAsStream("/espn/$name")!!.readBytes().decodeToString()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                return when (p) {
                    "/apis/site/v2/sports/soccer/eng.1/scoreboard" -> ok(res("soccer_eng.1-scoreboard.json"))
                    "/apis/site/v2/sports/football/nfl/scoreboard" -> ok(res("football_nfl-scoreboard.json"))
                    "/apis/site/v2/sports/football/college-football/scoreboard" -> ok(res("cfb-scoreboard.json"))
                    "/apis/site/v2/sports/soccer/eng.1/summary" -> ok(res("soccer-summary.json"))
                    "/apis/site/v2/sports/football/nfl/summary" -> ok(NFL_LIVE_SUMMARY)
                    "/apis/v2/sports/soccer/eng.1/standings" -> ok(res("soccer-standings.json"))
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()
    private fun ok(b: String) = MockResponse.Builder().body(b).build()
    private val leagues = listOf(EspnLeague("soccer/eng.1", "Premier League", Sport.SOCCER), EspnLeague("football/nfl", "NFL", Sport.AMERICAN_FOOTBALL))
    private fun espn() = EspnProvider(http, leagues, server.url("/apis/"))

    @Test fun `real scoreboards parse with clock, broadcasters and status`() {
        val all = espn().fixtures(LocalDate.parse("2026-11-06"), ZoneOffset.UTC) + espn().fixtures(LocalDate.parse("2026-11-08"), ZoneId.of("America/New_York"))
        val epl = all.first { it.sport == Sport.SOCCER }
        assertThat(epl.title).isEqualTo("Everton vs Coventry City")
        assertThat(epl.status).isEqualTo(MatchStatus.LIVE)
        assertThat(epl.clock).isEqualTo("46'")
        assertThat(epl.scoreLine).isEqualTo("0 – 0")
        assertThat(epl.broadcasts.map { it.name }).containsAtLeast("USA Net", "Universo")
        assertThat(epl.id).isEqualTo("ESPN:soccer/eng.1:401879242")
        val upcoming = all.filter { it.sport == Sport.AMERICAN_FOOTBALL && it.status == MatchStatus.SCHEDULED }
        assertThat(upcoming).isNotEmpty()
        assertThat(upcoming.first().homeScore).isNull() // not started: no 0–0 invented
        assertThat(espn().live().map { it.id }).containsExactly("ESPN:soccer/eng.1:401879242")
    }

    /** cfb-scoreboard.json: two real college games (2026-11-28); the second edited to half time with a last play. */
    @Test fun `scoreboard lines - points per period, records, rankings, state and last play`() {
        val cfb = EspnProvider(http, listOf(EspnLeague("football/college-football", "NCAAF", Sport.AMERICAN_FOOTBALL)), server.url("/apis/"))
        val games = cfb.fixtures(LocalDate.parse("2026-11-28"), ZoneId.of("America/New_York"))
        val uga = games.first { it.home.name == "Georgia Bulldogs" }
        assertThat(uga.homeLine).isEqualTo(com.magstrem.core.model.TeamLine(listOf(14, 21, 14, 14), "11-1", 1))
        assertThat(uga.awayLine).isEqualTo(com.magstrem.core.model.TeamLine(listOf(0, 0, 0, 0), "3-9", null)) // 99: unranked
        assertThat(uga.statusDetail).isEqualTo("Final")
        assertThat(uga.lastPlay).isNull()
        val half = games.first { it.home.name == "Syracuse Orange" }
        assertThat(half.status).isEqualTo(MatchStatus.HALFTIME)
        assertThat(half.statusDetail).isEqualTo("Halftime")
        assertThat(half.lastPlay).isEqualTo("End of Half.")
        assertThat(half.awayLine?.rank).isEqualTo(4)
        assertThat(half.awayLine?.periods).containsExactly(21, 14).inOrder()
    }

    @Test fun `eastern dates covering a local day`() {
        val d = LocalDate.parse("2026-11-06")
        assertThat(EspnProvider.easternDatesCovering(d, ZoneId.of("America/New_York"))).containsExactly(d)
        assertThat(EspnProvider.easternDatesCovering(d, ZoneId.of("Europe/Berlin"))).containsExactly(d.minusDays(1), d).inOrder()
        assertThat(EspnProvider.easternDatesCovering(d, ZoneId.of("America/Los_Angeles"))).containsExactly(d, d.plusDays(1)).inOrder()
        // A single date per request: ranges are rejected by ESPN.
        espn().fixtures(d, ZoneOffset.UTC)
        val q = server.takeRequest().url.queryParameter("dates")!!
        assertThat(q).matches("\\d{8}")
    }

    @Test fun `real summary gives box score and possession`() {
        val d = espn().detail("ESPN:soccer/eng.1:401879242")
        assertThat(d.possessionHome).isEqualTo(52) // Everton 51.6 %
        assertThat(d.stats.map { it.name }).contains("Corner Kicks")
        assertThat(d.stats.none { it.name == "Possession" }).isTrue()
        assertThat(d.downAndDistance).isNull()
    }

    @Test fun `american football situation gives ball and down and distance`() {
        val d = espn().detail("ESPN:football/nfl:999")
        assertThat(d.downAndDistance).isEqualTo("3rd & 7 at KC 35")
        assertThat(d.ballPossession).isEqualTo("Kansas City Chiefs")
        assertThat(d.fixture.clock).isEqualTo("Q3 4:12")
    }

    @Test fun `real standings`() {
        val t = espn().standings("ESPN:soccer/eng.1")
        assertThat(t.first().team.name).isEqualTo("Arsenal")
        assertThat(t.first().points).isEqualTo(24)
        assertThat(t.first().played).isEqualTo(9)
    }

    /** Hits the live API. Run with MAGSTREM_ESPN_LIVE=1 (network access to site.api.espn.com required). */
    @Test fun `live api smoke test`() {
        assumeTrue("MAGSTREM_ESPN_LIVE not set", System.getenv("MAGSTREM_ESPN_LIVE") == "1")
        val p = EspnProvider(http)
        val today = LocalDate.now(ZoneOffset.UTC)
        val list = (0L..3L).flatMap { p.fixtures(today.plusDays(it), ZoneOffset.UTC) }
        assertThat(list).isNotEmpty()
        list.forEach { f -> assertThat(f.home.name).isNotEmpty(); assertThat(f.league.name).isNotEmpty() }
        assertThat(p.standings("ESPN:soccer/eng.1")).hasSize(20)
        val anyEvent = list.first { it.sport == Sport.SOCCER || it.sport == Sport.AMERICAN_FOOTBALL }
        val d = p.detail(anyEvent.id)
        assertThat(d.fixture.id).isEqualTo(anyEvent.id)
        println("ESPN live: ${list.size} fixtures over 4 days; ${list.count { it.status.isLive }} live; detail stats=${d.stats.size}")
    }

    private companion object {
        // Shape follows ESPN's NFL summary; no NFL game was live when the real samples were captured.
        const val NFL_LIVE_SUMMARY = """{"header":{"competitions":[{"date":"2026-11-08T18:00Z",
            "status":{"type":{"name":"STATUS_IN_PROGRESS","state":"in","shortDetail":"Q3 4:12"}},
            "situation":{"downDistanceText":"3rd & 7 at KC 35","shortDownDistanceText":"3rd & 7","possession":"12"},
            "competitors":[{"homeAway":"home","score":"17","team":{"id":"12","displayName":"Kansas City Chiefs","abbreviation":"KC"}},
                           {"homeAway":"away","score":"10","team":{"id":"7","displayName":"Denver Broncos","abbreviation":"DEN"}}]}]},
            "boxscore":{"teams":[]}}"""
    }

    @Test fun `Brazilian football is followed, under names that cannot be taken for Italy's Serie A`() {
        val names = EspnProvider.DEFAULT_LEAGUES.associate { it.path to it.name }
        assertThat(names).containsAtLeast("soccer/bra.1", "Brasileirão", "soccer/bra.2", "Brasileirão Série B", "soccer/bra.copa_do_brazil", "Copa do Brasil")
        assertThat(names["soccer/ita.1"]).isEqualTo("Serie A")
    }
}
