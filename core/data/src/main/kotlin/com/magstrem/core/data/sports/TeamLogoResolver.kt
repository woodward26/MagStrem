package com.magstrem.core.data.sports

import com.magstrem.core.database.SportsCacheEntity
import com.magstrem.core.database.SportsDao
import com.magstrem.core.model.League
import com.magstrem.core.model.Team
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A team's logo for Fan View. The source's own logo first (ESPN publishes one per team); when there is none, a
 * lookup by team name in TheSportsDB, kept in Room (the sports cache, keyed by league + team name) so each team is
 * looked up once: a badge is kept for good, "no such team" for [NOT_FOUND_RETRY_MS]. A lookup that fails (no
 * network, no TheSportsDB key) is not stored and is tried again after [FAILURE_RETRY_MS]. With no logo the panel
 * draws the team's monogram in its colour.
 */
@Singleton
class TeamLogoResolver internal constructor(
    private val lookup: suspend (team: String, league: String?) -> Lookup,
    private val dao: SportsDao,
    private val clock: () -> Long,
) {
    @Inject constructor(repository: SportsRepository, dao: SportsDao) :
        this({ t, l -> repository.teamBadge(t, l) }, dao, System::currentTimeMillis)

    sealed interface Lookup {
        data class Found(val url: String) : Lookup
        data object NotFound : Lookup
        /** No answer: network failure, or no TheSportsDB key set up. */
        data object Unavailable : Lookup
    }

    private val failedAt = ConcurrentHashMap<String, Long>()

    suspend fun logo(team: Team, league: League): String? {
        team.badgeUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val key = cacheKey(team, league)
        dao.cached(key)?.let { e ->
            if (e.json.isNotEmpty()) return e.json
            if (clock() - e.fetchedAt < NOT_FOUND_RETRY_MS) return null
        }
        failedAt[key]?.let { if (clock() - it < FAILURE_RETRY_MS) return null }
        return when (val r = lookup(team.name, league.name)) {
            is Lookup.Found -> r.url.also { dao.putCache(SportsCacheEntity(key, it, clock())); failedAt.remove(key) }
            Lookup.NotFound -> null.also { dao.putCache(SportsCacheEntity(key, "", clock())); failedAt.remove(key) }
            Lookup.Unavailable -> null.also { failedAt[key] = clock() }
        }
    }

    /** [f] with both teams' logos filled in where one can be found (a failure leaves that team as it was). */
    suspend fun withLogos(f: com.magstrem.core.model.Fixture): com.magstrem.core.model.Fixture {
        suspend fun fill(t: Team): Team = if (!t.badgeUrl.isNullOrBlank()) t else try {
            logo(t, f.league)?.let { t.copy(badgeUrl = it) } ?: t
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            t
        }
        return f.copy(home = fill(f.home), away = fill(f.away))
    }

    companion object {
        const val NOT_FOUND_RETRY_MS = 7L * 24 * 60 * 60_000
        const val FAILURE_RETRY_MS = 30L * 60_000

        /** "logo:<league>|<team>", lower case, spaces collapsed: the same team in the same league is one entry. */
        fun cacheKey(team: Team, league: League): String {
            fun n(s: String) = s.lowercase().trim().replace(Regex("\\s+"), " ")
            return "logo:${n(league.name)}|${n(team.name)}"
        }
    }
}
