package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EventKind
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.TeamSide
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Fixtures in test/resources/mlb and /nhl are trimmed copies of real responses from statsapi.mlb.com and
 * api-web.nhle.com (fetched 2026-11-17). Both leagues' sample days were over, so the two "live" files are real
 * games with their state put back to mid-game; everything else is as the feeds sent it.
 */
class LeagueFeedsTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val requests = ArrayList<String>()
    @Volatile private var mlbLive = false
    @Volatile private var broken = false
    private fun res(name: String) = javaClass.getResourceAsStream("/$name")!!.readBytes().decodeToString()
    private fun ok(b: String) = MockResponse.Builder().body(b).build()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath
                synchronized(requests) { requests += p + (request.url.encodedQuery?.let { "?$it" } ?: "") }
                if (broken) return MockResponse.Builder().code(404).addHeader("Content-Type", "text/html").body("<html>Not Found</html>").build()
                return when {
                    p == "/mlb/v1/schedule" -> ok(res(if (mlbLive || request.url.queryParameter("gamePk") == "823570") "mlb/schedule-live.json" else "mlb/schedule-2026-09-20.json"))
                    p == "/mlb/v1/teams" -> ok(res("mlb/teams.json"))
                    p == "/mlb/v1/standings" -> ok(res("mlb/standings-2026.json"))
                    p.startsWith("/nhl/schedule/") -> ok(res("nhl/schedule-2026-11-17.json"))
                    p == "/nhl/score/2026-11-14" -> ok(res("nhl/score-2026-11-14.json"))
                    p.startsWith("/nhl/standings/") -> ok(res("nhl/standings-2026-11-16.json"))
                    p == "/nhl/gamecenter/2026020321/landing" -> ok(res("nhl/landing-2026020321.json"))
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private val eastern = ZoneId.of("America/New_York")
    private fun mlb(day: String = "2026-09-20") = MlbProvider(http, server.url("/mlb/"), today = { LocalDate.parse(day) })
    private fun nhl(day: String = "2026-11-14") = NhlProvider(http, server.url("/nhl/"), today = { LocalDate.parse(day) })

    // ---------------- MLB ----------------

    @Test fun `MLB day - teams, scores, venue and every TV network, national first, radio left out`() {
        val games = mlb().fixtures(LocalDate.parse("2026-09-20"), eastern)
        assertThat(games).hasSize(3)
        val mets = games.first { it.home.name == "New York Mets" }
        assertThat(mets.id).isEqualTo("MLB_STATS:823570")
        assertThat(mets.sport).isEqualTo(Sport.BASEBALL)
        assertThat(mets.league.name).isEqualTo("MLB")
        assertThat(mets.away.name).isEqualTo("Philadelphia Phillies")
        assertThat(mets.away.shortName).isEqualTo("PHI")
        assertThat(mets.home.alternates).containsExactly("NYM", "Mets")
        assertThat(mets.status).isEqualTo(MatchStatus.FINISHED)
        assertThat(mets.awayScore).isEqualTo(7)
        assertThat(mets.homeScore).isEqualTo(2)
        assertThat(mets.clock).isNull()
        assertThat(mets.venue).isEqualTo("Citi Field")
        assertThat(mets.round).isNull() // regular season
        // Home network before the visitors'; the four radio stations of this game are not TV.
        assertThat(mets.broadcasts.map { it.name }).containsExactly("WPIX", "NBCSP").inOrder()
        assertThat(mets.broadcasts.map { it.region }.toSet()).containsExactly(null) // the feed gives no country

        val orioles = games.first { it.home.name == "Baltimore Orioles" }
        assertThat(orioles.broadcasts.first().name).isEqualTo("Peacock/NBCSN") // the national broadcast leads
        assertThat(orioles.broadcasts.count { it.name == "Peacock/NBCSN" }).isEqualTo(1) // listed for both sides, shown once

        val guardians = games.first { it.home.name == "Cleveland Guardians" }
        assertThat(guardians.broadcasts.map { it.name }).containsExactly("Guardians.TV", "NBCSCA").inOrder() // sponsor tail cut

        // One schedule call for the day and the one before it, one small call for abbreviations, no team hydrate.
        val calls = synchronized(requests) { requests.toList() }
        assertThat(calls.count { it.startsWith("/mlb/v1/schedule") }).isEqualTo(1)
        assertThat(calls.first { it.startsWith("/mlb/v1/schedule") }).contains("startDate=2026-09-19&endDate=2026-09-20")
        assertThat(calls.first { it.startsWith("/mlb/v1/schedule") }).contains("sportId=1")
        assertThat(calls.count { it.startsWith("/mlb/v1/teams") }).isEqualTo(1)
    }

    @Test fun `MLB day follows the viewer's calendar, not the ballpark's`() {
        // 23:20 UTC on the 20th is already the 21st in Tokyo, and still the 20th in New York.
        val tokyo = mlb().fixtures(LocalDate.parse("2026-09-21"), ZoneId.of("Asia/Tokyo"))
        assertThat(tokyo.map { it.home.name }).contains("Baltimore Orioles")
        assertThat(mlb().fixtures(LocalDate.parse("2026-09-21"), eastern)).isEmpty()
    }

    @Test fun `MLB live game - inning, outs, count, who is up, and innings not played yet shown as a dash`() {
        mlbLive = true
        val live = mlb().live().single()
        assertThat(live.status).isEqualTo(MatchStatus.LIVE)
        assertThat(live.clock).isEqualTo("Top 5th, 2 out")
        assertThat(live.awayScore).isEqualTo(3)
        assertThat(live.homeScore).isEqualTo(1)

        val d = mlb().detail(live.id)
        assertThat(d.fixture.id).isEqualTo("MLB_STATS:823570")
        assertThat(d.stats.take(4).map { it.name }).containsExactly("Runs", "Hits", "Errors", "Left on base").inOrder()
        assertThat(d.stats.first { it.name == "1st inning" }.away).isEqualTo("2")
        assertThat(d.stats.first { it.name == "5th inning" }.home).isEqualTo("–") // the bottom of the 5th has not been played
        assertThat(d.lastPlay).isEqualTo("2-1 count, 2 out\u2003At bat: Francisco Lindor\u2003Pitching: José Alvarado\u2003On base: 2nd")
        assertThat(synchronized(requests) { requests.last { it.startsWith("/mlb/v1/schedule") } }).contains("gamePk=823570")
    }

    @Test fun `MLB table - ranked by wins, runs for and against, streak`() {
        val table = mlb().standings("MLB_STATS:1")
        assertThat(table.map { it.team.name }).containsExactly("Tampa Bay Rays", "New York Yankees", "Cleveland Guardians", "Chicago White Sox").inOrder()
        val rays = table.first()
        assertThat(rays.position).isEqualTo(3) // the feed's own rank across both leagues
        assertThat(rays.won).isEqualTo(98)
        assertThat(rays.lost).isEqualTo(64)
        assertThat(rays.played).isEqualTo(162)
        assertThat(rays.goalsFor).isEqualTo(736)
        assertThat(rays.goalsAgainst).isEqualTo(650)
        assertThat(rays.form).isEqualTo("L1")
        assertThat(rays.team.shortName).isEqualTo("TB")
        assertThat(mlb().searchTeams("phil").map { it.name }).containsExactly("Philadelphia Phillies")
        assertThat(mlb().searchTeams("NYM").map { it.name }).containsExactly("New York Mets")
    }

    // ---------------- NHL ----------------

    @Test fun `NHL day - full team names, networks with country, national before home before away`() {
        // Games at 00:00 UTC on the 18th are the evening of the 17th in New York.
        val games = nhl().fixtures(LocalDate.parse("2026-11-17"), eastern)
        assertThat(games.map { it.title }).containsExactly("Boston Bruins vs Los Angeles Kings", "Florida Panthers vs Edmonton Oilers")
        val bruins = games.first { it.home.name == "Boston Bruins" }
        assertThat(bruins.id).isEqualTo("NHL_WEB:2026020333")
        assertThat(bruins.sport).isEqualTo(Sport.ICE_HOCKEY)
        assertThat(bruins.status).isEqualTo(MatchStatus.SCHEDULED)
        assertThat(bruins.homeScore).isNull()
        assertThat(bruins.venue).isEqualTo("TD Garden")
        assertThat(bruins.home.shortName).isEqualTo("BOS")
        assertThat(bruins.home.alternates).containsExactly("BOS", "Bruins")
        assertThat(bruins.broadcasts.map { it.name to it.region }).containsExactly("NESN" to "us", "ABTV" to "us").inOrder()
        val panthers = games.first { it.home.name == "Florida Panthers" }
        assertThat(panthers.broadcasts.map { it.name to it.region }).containsExactly("SN" to "ca", "TVAS" to "ca", "SCRIPPS" to "us").inOrder()
        assertThat(synchronized(requests) { requests.filter { it.startsWith("/nhl/schedule/") } }).containsExactly("/nhl/schedule/2026-11-16") // one call, a day early
        // The same evening is the next calendar day in Helsinki.
        assertThat(nhl().fixtures(LocalDate.parse("2026-11-18"), ZoneId.of("Europe/Helsinki")).map { it.home.name }).containsExactly("Boston Bruins", "Florida Panthers")
    }

    @Test fun `NHL live - only games in play, with period clock or intermission, and names the scores feed leaves out`() {
        val live = nhl().live()
        assertThat(live.map { it.id }).containsExactly("NHL_WEB:2026020313", "NHL_WEB:2026020314")
        val wild = live.first()
        assertThat(wild.title).isEqualTo("Boston Bruins vs Minnesota Wild") // the scores feed says only "Bruins" and "Wild"
        assertThat(wild.clock).isEqualTo("2nd 12:34")
        assertThat(wild.awayScore).isEqualTo(1)
        assertThat(wild.homeScore).isEqualTo(0)
        assertThat(live.last().clock).isEqualTo("End of 2nd")
        assertThat(live.last().title).isEqualTo("Toronto Maple Leafs vs Edmonton Oilers")
        // The dated address, not "now" (which answers with a redirect); names came from one standings call.
        val calls = synchronized(requests) { requests.toList() }
        assertThat(calls).contains("/nhl/score/2026-11-14")
        assertThat(calls.count { it.startsWith("/nhl/standings/") }).isEqualTo(1)
    }

    @Test fun `NHL game - goals with strength and assists, penalties, shots, the three stars, special event`() {
        val d = nhl().detail("NHL_WEB:2026020321")
        assertThat(d.fixture.title).isEqualTo("Carolina Hurricanes vs Seattle Kraken")
        assertThat(d.fixture.status).isEqualTo(MatchStatus.FINISHED)
        assertThat(d.fixture.homeScore).isEqualTo(5)
        assertThat(d.fixture.awayScore).isEqualTo(1)
        assertThat(d.fixture.round).isEqualTo("2026 NHL Global Series")
        assertThat(d.fixture.venue).isEqualTo("Veikkaus Arena")
        assertThat(d.fixture.broadcasts.map { it.name }).containsExactly("NHLN", "SN1", "CARNHL", "Prime Video").inOrder()
        assertThat(d.stats.single().let { Triple(it.name, it.home, it.away) }).isEqualTo(Triple("Shots on goal", "37", "13"))
        // In game order: the penalty at 05:14 comes before the goal it led to at 11:12.
        assertThat(d.events.map { it.kind }).containsExactly(EventKind.PENALTY, EventKind.GOAL, EventKind.GOAL, EventKind.GOAL).inOrder()
        assertThat(d.events[0].text).isEqualTo("High sticking\u20032 min\u2003Brandon Montour")
        assertThat(d.events[0].side).isEqualTo(TeamSide.AWAY)
        val first = d.events[1]
        assertThat(first.text).isEqualTo("J. Blake (power play)\u2003Assists: S. Aho, N. Ehlers")
        assertThat(first.side).isEqualTo(TeamSide.HOME)
        assertThat(first.period).isEqualTo(1)
        assertThat(first.clock).isEqualTo("11:12")
        assertThat(first.homeScore).isEqualTo(1)
        assertThat(d.events[2].text).isEqualTo("M. Jankowski\u2003Assists: J. Kotkaniemi") // even strength: nothing added
        assertThat(d.events[3].side).isEqualTo(TeamSide.AWAY)
        assertThat(d.leaders.map { Triple(it.category, it.player, it.value) }).containsExactly(Triple("Star 1", "M. Jankowski", "2 G, 0 A"), Triple("Star 3", "N. Ehlers", "0 G, 3 A")).inOrder()
    }

    @Test fun `NHL table - points, overtime losses in their own column, streak`() {
        val table = nhl("2026-11-16").standings("NHL_WEB:nhl")
        assertThat(table.first().team.name).isEqualTo("Edmonton Oilers")
        assertThat(table.map { it.position }).isInOrder()
        val oilers = table.first()
        assertThat(oilers.points).isEqualTo(35)
        assertThat(oilers.played).isEqualTo(22)
        assertThat(oilers.drawn).isEqualTo(3) // overtime and shootout losses
        assertThat(oilers.goalsFor).isEqualTo(87)
        assertThat(oilers.goalsAgainst).isEqualTo(60)
        assertThat(oilers.form).isEqualTo("W5")
        assertThat(nhl("2026-11-16").searchTeams("maple").map { it.name }).containsExactly("Toronto Maple Leafs")
    }

    // ---------------- both ----------------

    @Test fun `a feed that changed or went away fails as a sports error, never as a crash`() {
        broken = true // the NHL's own error page: 404 with an HTML body
        assertThrows(SportsException::class.java) { nhl().live() }
        assertThrows(SportsException::class.java) { nhl().fixtures(LocalDate.parse("2026-11-17"), eastern) }
        assertThrows(SportsException::class.java) { mlb().fixtures(LocalDate.parse("2026-09-20"), eastern) }
        assertThrows(SportsException::class.java) { mlb().detail("MLB_STATS:1") }
    }
}
