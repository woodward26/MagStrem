package com.magstrem.data.sports

import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.League
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import java.time.LocalDate
import java.time.ZoneId

class SportsException(message: String, val kind: Kind, cause: Throwable? = null) : java.io.IOException(message, cause) {
    enum class Kind { INVALID_KEY, NOT_AVAILABLE_ON_PLAN, RATE_LIMITED, NOT_FOUND, HTTP, MALFORMED }
}

/**
 * A documented sports-data API. Blocking: call on an IO dispatcher.
 * Anything a provider does not publish is returned empty/null rather than estimated.
 */
interface SportsProvider {
    val id: SportsProviderId

    /** Fixtures whose kick-off falls on [date] in [zone]. */
    fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture>

    /** Matches in progress right now. */
    fun live(): List<Fixture>

    fun detail(fixtureId: String): FixtureDetail

    fun standings(leagueId: String): List<StandingRow>

    fun searchTeams(query: String): List<Team>

    fun leagues(): List<League>
}

/** Provider-scoped ids: "FOOTBALL_DATA:12345". */
internal fun SportsProviderId.scoped(raw: String) = "$name:$raw"
internal fun String.unscoped(): String = substringAfter(':')

/**
 * Client-side sliding-window limiter so the app never exceeds a provider's published quota
 * (football-data.org free: 10/min; TheSportsDB free: 30/min). Blocks the calling IO thread.
 */
class RateLimiter(
    private val maxPerWindow: Int,
    private val windowMs: Long = 60_000,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    private val calls = ArrayDeque<Long>()

    @Synchronized
    fun acquire() {
        while (true) {
            val t = now()
            while (calls.isNotEmpty() && t - calls.first() >= windowMs) calls.removeFirst()
            if (calls.size < maxPerWindow) { calls.addLast(t); return }
            sleep(windowMs - (t - calls.first()) + 5)
        }
    }
}
