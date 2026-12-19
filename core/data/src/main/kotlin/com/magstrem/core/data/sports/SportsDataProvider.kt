package com.magstrem.core.data.sports

import com.magstrem.core.model.BaseballSituation
import com.magstrem.core.model.BattedBall
import com.magstrem.core.model.BattedResult
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.LiveGameFeed
import com.magstrem.core.model.LiveGameState
import com.magstrem.core.model.UnavailableReason
import com.magstrem.data.sports.SportsException
import kotlinx.coroutines.CancellationException
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Pitch
import com.magstrem.core.model.PitchResult
import com.magstrem.core.model.PlayerLine
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.TeamSide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where Fan View gets a game's live data. The panel only knows this interface: which service answers (ESPN through
 * [SportsRepository], a mock for development and tests) is decided in one place.
 */
interface SportsDataProvider {
    /**
     * The game, a new [LiveGameFeed.Live] each time it changes, or [LiveGameFeed.Unavailable] while live stats cannot
     * be shown; ends after the game is over.
     */
    suspend fun getLiveGame(gameId: String): Flow<LiveGameFeed>

    /** Box-score lines (or the leaders, when no box score is published), refreshed with the game. */
    suspend fun getPlayerStats(gameId: String): Flow<List<PlayerStat>>
}

/**
 * Live data from the configured sports sources (ESPN first, see [SportsRepository]): the game's detail polled every
 * [pollMs] while it is live (the repository keeps each answer 30 s, so two flows share one request), once otherwise.
 *
 * Failures never reach the panel as exceptions. An answer that cannot be read (malformed JSON, a changed layout) is
 * [UnavailableReason.DATA_CHANGED] at once; no answer at all is [UnavailableReason.UNREACHABLE] when nothing has been
 * shown yet, or after [MAX_MISSES] polls in a row (one missed poll keeps the last state on screen). Polling carries on
 * either way, and the next good answer replaces the notice.
 */
@Singleton
class LiveSportsDataProvider internal constructor(
    private val detail: suspend (String) -> FixtureDetail?,
    private val pollMs: Long,
    private val clock: () -> Long,
    private val logo: suspend (com.magstrem.core.model.Team, com.magstrem.core.model.League) -> String? = { t, _ -> t.badgeUrl },
) : SportsDataProvider {
    @Inject constructor(repository: SportsRepository, logos: TeamLogoResolver) :
        this({ repository.liveDetail(it) }, POLL_MS, System::currentTimeMillis, { t, l -> logos.logo(t, l) })

    override suspend fun getLiveGame(gameId: String): Flow<LiveGameFeed> = flow {
        var shown = false
        var misses = 0
        var logos: Pair<String?, String?>? = null // resolved once per game: a logo lookup is never repeated per poll
        while (true) {
            val (d, error) = fetch(gameId)
            if (d != null) {
                shown = true
                misses = 0
                val (home, away) = logos ?: (logoOf(d.fixture.home, d) to logoOf(d.fixture.away, d)).also { logos = it }
                emit(LiveGameFeed.Live(toState(d).copy(homeLogoUrl = home, awayLogoUrl = away)))
                if (!d.fixture.status.isLive) break
            } else {
                misses++
                val unreadable = error != null && (error !is SportsException || error.kind == SportsException.Kind.MALFORMED)
                when {
                    unreadable -> emit(LiveGameFeed.Unavailable(UnavailableReason.DATA_CHANGED))
                    !shown || misses >= MAX_MISSES -> emit(LiveGameFeed.Unavailable(UnavailableReason.UNREACHABLE))
                }
            }
            delay(pollMs)
        }
    }.distinctUntilChanged { a, b -> a.withoutTime() == b.withoutTime() }

    override suspend fun getPlayerStats(gameId: String): Flow<List<PlayerStat>> = flow {
        while (true) {
            val d = fetch(gameId).first
            if (d != null) emit(d.players.ifEmpty { d.leaders.map { PlayerStat(it.player, it.side, null, "${it.category}: ${it.value}") } })
            if (d != null && !d.fixture.status.isLive) break
            delay(pollMs)
        }
    }.distinctUntilChanged()

    /** One poll: the detail, or why there is none (cancellation is passed on, never swallowed). */
    private suspend fun fetch(gameId: String): Pair<FixtureDetail?, Throwable?> = try {
        detail(gameId) to null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null to e
    }

    private suspend fun logoOf(team: com.magstrem.core.model.Team, d: FixtureDetail): String? = try {
        logo(team, d.fixture.league)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        team.badgeUrl // a cache or lookup failure never stops the game data
    }

    private fun LiveGameFeed.withoutTime(): LiveGameFeed = if (this is LiveGameFeed.Live) LiveGameFeed.Live(state.copy(updatedAt = 0)) else this

    private fun toState(d: FixtureDetail) = LiveGameState(
        fixture = d.fixture, winProbabilityHome = d.winProbabilityHome.lastOrNull(), baseball = d.baseball,
        football = d.football, basketball = d.basketball, hockey = d.hockey,
        lastPlay = d.lastPlay, leaders = d.leaders, updatedAt = clock(),
        homeColorHex = d.fixture.home.color, awayColorHex = d.fixture.away.color,
        homeAltColorHex = d.fixture.home.alternateColor, awayAltColorHex = d.fixture.away.alternateColor,
    )

    companion object {
        const val POLL_MS = 15_000L
        const val MAX_MISSES = 3
    }
}

/**
 * A made-up game for building and testing the panel without a live game: a new pitch every [intervalMs] (10 s by
 * default), the count, outs, runners, spray chart and win probability moving with it. Deterministic: the same steps
 * give the same states.
 */
class MockSportsDataProvider(private val fixture: Fixture, private val intervalMs: Long = 10_000L, private val steps: Int = Int.MAX_VALUE) : SportsDataProvider {
    override suspend fun getLiveGame(gameId: String): Flow<LiveGameFeed> = flow {
        var i = 0
        while (i < steps) {
            emit(LiveGameFeed.Live(state(i)))
            i++
            if (i < steps) delay(intervalMs)
        }
    }

    override suspend fun getPlayerStats(gameId: String): Flow<List<PlayerStat>> = flow {
        var i = 0
        while (i < steps) {
            emit(players(i))
            i++
            if (i < steps) delay(intervalMs)
        }
    }

    /** The game after [step] pitches. */
    fun state(step: Int): LiveGameState {
        val pitchInAtBat = step % 5
        val atBat = step / 5
        val balls = minOf(pitchInAtBat / 2, 3)
        val strikes = minOf(pitchInAtBat - pitchInAtBat / 2, 2)
        val outs = atBat % 3
        val spray = (0..minOf(atBat, 20)).map { n ->
            val angle = ((n * 37) % 90 - 45).toFloat()
            val dist = 60f + (n * 23) % 100
            val rad = Math.toRadians(angle.toDouble())
            BattedBall(
                x = 125f + (dist * kotlin.math.sin(rad)).toFloat(), y = 200f - (dist * kotlin.math.cos(rad)).toFloat(),
                result = when (n % 7) { 0 -> BattedResult.HOME_RUN; 1, 4 -> BattedResult.HIT; else -> BattedResult.OUT },
                side = if (n % 2 == 0) TeamSide.AWAY else TeamSide.HOME, batter = BATTERS[n % BATTERS.size], description = "Play ${n + 1}",
                trajectory = listOf("G", "L", "F", "P")[n % 4],
            )
        }
        val pitches = (0..pitchInAtBat).map { n ->
            Pitch(n + 1, 90f + (n * 13) % 50, 150f + (n * 17) % 60, listOf("Four-seam FB", "Slider", "Curve", "Changeup")[n % 4], 84 + (n * 5) % 15,
                if (n % 2 == 0) PitchResult.BALL else PitchResult.STRIKE)
        }
        val home = 2 + atBat / 4
        val away = 1 + atBat / 5
        return LiveGameState(
            fixture = fixture.copy(status = MatchStatus.LIVE, homeScore = home, awayScore = away, clock = "Bot 6th"),
            winProbabilityHome = (0.5f + (home - away) * 0.12f + (step % 7) * 0.01f).coerceIn(0.02f, 0.98f),
            baseball = BaseballSituation(
                inning = 6 + atBat / 6, top = atBat % 2 == 1, balls = balls, strikes = strikes, outs = outs,
                onFirst = BATTERS[(atBat + 1) % BATTERS.size].takeIf { atBat % 2 == 0 }, onSecond = null,
                onThird = BATTERS[(atBat + 2) % BATTERS.size].takeIf { atBat % 3 == 0 },
                pitcher = PlayerLine("M. Fried", TeamSide.HOME, "5.2 IP\u20031 ER\u20033 H\u20036 K\u20031 BB"),
                batter = PlayerLine(BATTERS[atBat % BATTERS.size], TeamSide.AWAY, "H-AB 0-2\u2003K 1"),
                battedBalls = spray, atBatPitches = pitches, lastPitch = pitches.last(),
            ),
            lastPlay = "Pitch ${pitchInAtBat + 1}: ${pitches.last().label}",
            updatedAt = step.toLong(),
            homeColorHex = fixture.home.color, awayColorHex = fixture.away.color,
            homeAltColorHex = fixture.home.alternateColor, awayAltColorHex = fixture.away.alternateColor,
        )
    }

    fun players(step: Int): List<PlayerStat> = BATTERS.mapIndexed { i, n ->
        PlayerStat(n, if (i % 2 == 0) TeamSide.AWAY else TeamSide.HOME, listOf("DH", "1B", "SS", "CF", "RF")[i % 5], "H-AB ${(step + i) % 3}-${2 + (step / 5) % 3}\u2003K ${i % 2}")
    } + PlayerStat("M. Fried", TeamSide.HOME, "SP", "5.2 IP\u20031 ER\u20033 H\u20036 K\u20031 BB", pitcher = true)

    private companion object {
        val BATTERS = listOf("Jahmai Jones", "Ben Rice", "W. Abreu", "J. Duran", "A. Judge", "R. Devers")
    }
}

/**
 * The game the "Simulate Live Sports Data" developer option offers on every channel: two made-up teams (with colours,
 * so the colour handling is exercised), live, its id routed to the mock provider by [FanViewDataProvider].
 */
object SimulatedGame {
    const val ID = "SIMULATED:baseball/sim:1"
    const val INTERVAL_MS = 5_000L

    val fixture = Fixture(
        id = ID, sport = com.magstrem.core.model.Sport.BASEBALL, league = com.magstrem.core.model.League("SIMULATED:sim", "Simulated game"),
        home = com.magstrem.core.model.Team("SIMULATED:h", "Riverside Comets", alternates = listOf("RIV"), color = "#0b4f8a", alternateColor = "#f2a900"),
        away = com.magstrem.core.model.Team("SIMULATED:a", "Lakeside Owls", alternates = listOf("LAK"), color = "#8a1538", alternateColor = "#c9c9c9"),
        startMillis = 0L, status = MatchStatus.LIVE,
    )
}

/**
 * What Fan View is bound to: the live sources, except for [SimulatedGame], which the mock plays with a new pitch every
 * [SimulatedGame.INTERVAL_MS] (no network at all). The simulated game is only ever offered while the developer option
 * is on, in a debug build.
 */
@Singleton
class FanViewDataProvider @Inject constructor(private val live: LiveSportsDataProvider) : SportsDataProvider {
    private val simulated by lazy { MockSportsDataProvider(SimulatedGame.fixture, SimulatedGame.INTERVAL_MS) }

    override suspend fun getLiveGame(gameId: String): Flow<LiveGameFeed> =
        if (gameId == SimulatedGame.ID) simulated.getLiveGame(gameId) else live.getLiveGame(gameId)

    override suspend fun getPlayerStats(gameId: String): Flow<List<PlayerStat>> =
        if (gameId == SimulatedGame.ID) simulated.getPlayerStats(gameId) else live.getPlayerStats(gameId)
}

/** Fan View reads live games from the configured sports sources (or the simulated game, see [FanViewDataProvider]). */
@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
abstract class SportsDataModule {
    @dagger.Binds abstract fun bind(impl: FanViewDataProvider): SportsDataProvider
}
