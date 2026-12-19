package com.magstrem.core.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.GameLeader
import com.magstrem.core.model.League
import com.magstrem.core.model.LiveGameFeed
import com.magstrem.core.model.UnavailableReason
import com.magstrem.data.sports.EspnProvider
import com.magstrem.data.sports.SportsException
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamSide
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SportsDataProviderTest {
    private val game = Fixture(
        "ESPN:baseball/mlb:1", Sport.BASEBALL, League("MLB", "MLB"), Team("h", "New York Yankees"), Team("a", "Boston Red Sox"),
        0L, MatchStatus.LIVE, homeScore = 2, awayScore = 1,
    )

    @Test fun `the mock emits a changed game every 10 seconds`() = runTest {
        val mock = MockSportsDataProvider(game, intervalMs = 10_000, steps = 4)
        val times = mutableListOf<Long>()
        val states = mutableListOf<com.magstrem.core.model.LiveGameState>()
        val job = launch { mock.getLiveGame(game.id).collect { states += (it as LiveGameFeed.Live).state; times += currentTime } }
        advanceTimeBy(35_000)
        job.join()
        assertThat(times).containsExactly(0L, 10_000L, 20_000L, 30_000L).inOrder()
        assertThat(states.map { it.baseball!!.atBatPitches.size }).containsExactly(1, 2, 3, 4).inOrder()
        assertThat(states.zipWithNext().all { (a, b) -> a != b }).isTrue()
        assertThat(states.all { it.winProbabilityHome!! in 0f..1f }).isTrue()
        assertThat(mock.getPlayerStats(game.id).take(1).toList().single()).isNotEmpty()
    }

    @Test fun `live data polls while the game is live, skips unchanged answers, and stops when it is over`() = runTest {
        var calls = 0
        val answers = listOf(
            FixtureDetail(game, winProbabilityHome = listOf(0.4f, 0.55f)),
            FixtureDetail(game, winProbabilityHome = listOf(0.4f, 0.55f)), // nothing new: not emitted again
            FixtureDetail(game.copy(homeScore = 3), winProbabilityHome = listOf(0.4f, 0.55f, 0.7f), lastPlay = "Judge homers"),
            FixtureDetail(game.copy(homeScore = 3, status = MatchStatus.FINISHED), winProbabilityHome = listOf(1f)),
        )
        val provider = LiveSportsDataProvider({ answers[minOf(calls++, answers.lastIndex)] }, pollMs = 15_000, clock = { 0L })
        val states = provider.getLiveGame(game.id).toList().map { (it as LiveGameFeed.Live).state }
        assertThat(states.map { it.fixture.homeScore to it.winProbabilityHome }).containsExactly(2 to 0.55f, 3 to 0.7f, 3 to 1f).inOrder()
        assertThat(states[1].lastPlay).isEqualTo("Judge homers")
        assertThat(calls).isEqualTo(4)
        assertThat(currentTime).isEqualTo(45_000L) // three waits of 15 s, none after the final whistle
    }

    @Test fun `players come from the box score, else from the game's leaders`() = runTest {
        val finished = game.copy(status = MatchStatus.FINISHED)
        val box = listOf(PlayerStat("Aaron Judge", TeamSide.HOME, "RF", "H-AB 2-4\u2003HR 1\u2003K 1"))
        assertThat(LiveSportsDataProvider({ FixtureDetail(finished, players = box) }, 15_000, { 0L }).getPlayerStats(game.id).toList().single()).isEqualTo(box)
        val leaders = listOf(GameLeader(TeamSide.AWAY, "Points", "Jayson Tatum", "31"))
        assertThat(LiveSportsDataProvider({ FixtureDetail(finished, leaders = leaders) }, 15_000, { 0L }).getPlayerStats(game.id).toList().single())
            .containsExactly(PlayerStat("Jayson Tatum", TeamSide.AWAY, null, "Points: 31"))
    }

    @Test fun `team colours travel from the fixture into the live state`() = runTest {
        val coloured = game.copy(home = game.home.copy(color = "#003087", alternateColor = "#e4002c"), away = game.away.copy(color = "#bd3039"))
        val provider = LiveSportsDataProvider({ FixtureDetail(coloured.copy(status = MatchStatus.FINISHED)) }, 1_000, { 0L })
        val s = (provider.getLiveGame(game.id).take(1).toList().single() as LiveGameFeed.Live).state
        assertThat(listOf(s.homeColorHex, s.homeAltColorHex, s.awayColorHex, s.awayAltColorHex)).containsExactly("#003087", "#e4002c", "#bd3039", null).inOrder()
    }

    @Test fun `an answer that cannot be read is Unavailable at once, and the next good one replaces it`() = runTest {
        var calls = 0
        val provider = LiveSportsDataProvider({
            when (calls++) {
                0 -> FixtureDetail(game)
                1 -> throw SportsException("ESPN's game data changed shape", SportsException.Kind.MALFORMED)
                2 -> throw IllegalStateException("anything unexpected") // not a SportsException: still no crash
                else -> FixtureDetail(game.copy(homeScore = 5, status = MatchStatus.FINISHED))
            }
        }, 15_000, { 0L })
        val feed = provider.getLiveGame(game.id).toList()
        assertThat(feed.map { it::class.simpleName }).containsExactly("Live", "Unavailable", "Live").inOrder()
        assertThat((feed[1] as LiveGameFeed.Unavailable).reason).isEqualTo(UnavailableReason.DATA_CHANGED)
        assertThat((feed[2] as LiveGameFeed.Live).state.fixture.homeScore).isEqualTo(5)
    }

    @Test fun `no answer - Unavailable before anything is shown, else only after three misses in a row`() = runTest {
        var calls = 0
        val down = SportsException("Sports API HTTP 500", SportsException.Kind.HTTP)
        val script: List<() -> FixtureDetail> = listOf(
            { throw down }, // nothing shown yet: say so
            { FixtureDetail(game) },
            { throw down }, { throw down }, // two misses: the last state stays
            { FixtureDetail(game.copy(homeScore = 4)) },
            { throw down }, { throw down }, { throw down }, // three in a row: say so
            { FixtureDetail(game.copy(homeScore = 4, status = MatchStatus.FINISHED)) },
        )
        val provider = LiveSportsDataProvider({ script[calls++]() }, 15_000, { 0L })
        val feed = provider.getLiveGame(game.id).toList()
        assertThat(feed.map { (it as? LiveGameFeed.Live)?.state?.fixture?.homeScore ?: (it as LiveGameFeed.Unavailable).reason })
            .containsExactly(UnavailableReason.UNREACHABLE, 2, 4, UnavailableReason.UNREACHABLE, 4).inOrder()
        assertThat(calls).isEqualTo(script.size)
    }

    @Test fun `end to end - ESPN answering 500 or broken JSON gives Unavailable, never an exception`() = runTest {
        val server = mockwebserver3.MockWebServer()
        server.start()
        try {
            val espn = EspnProvider(okhttp3.OkHttpClient(), base = server.url("/"))
            val provider = LiveSportsDataProvider({ espn.detail(it) }, 15_000, { 0L })
            server.enqueue(mockwebserver3.MockResponse.Builder().code(500).body("down").build())
            server.enqueue(mockwebserver3.MockResponse.Builder().body("{\"header\": {\"competitions\": [").build())
            val feed = provider.getLiveGame("ESPN:basketball/nba:1").take(2).toList()
            assertThat(feed).containsExactly(
                LiveGameFeed.Unavailable(UnavailableReason.UNREACHABLE),
                LiveGameFeed.Unavailable(UnavailableReason.DATA_CHANGED),
            ).inOrder()
        } finally {
            server.close()
        }
    }

    @Test fun `logos are resolved once per game, not on every poll, and a failing lookup leaves the monogram`() = runTest {
        var polls = 0
        val lookups = mutableListOf<String>()
        val provider = LiveSportsDataProvider(
            { polls++; FixtureDetail(if (polls < 3) game.copy(homeScore = polls) else game.copy(status = MatchStatus.FINISHED)) }, 15_000, { 0L },
            { t, _ -> lookups += t.name; if (t.name == game.home.name) "https://img.example/home.png" else throw IllegalStateException("lookup failed") },
        )
        val states = provider.getLiveGame(game.id).toList().map { (it as LiveGameFeed.Live).state }
        assertThat(states).hasSize(3)
        assertThat(states.map { it.homeLogoUrl }.distinct()).containsExactly("https://img.example/home.png")
        assertThat(states.map { it.awayLogoUrl }.distinct()).containsExactly(null)
        assertThat(lookups).containsExactly(game.home.name, game.away.name)
    }
}
