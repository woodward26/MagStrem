package com.magstrem.data.sports

import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * football-data.org API v4 (documented at docs.football-data.org). Football only.
 * Auth: `X-Auth-Token`. The free plan covers the "Tier One" competitions, 10 requests/minute, and does
 * not include live match minutes or match statistics: those fields stay null/empty.
 */
class FootballDataProvider(
    private val http: OkHttpClient,
    private val token: String,
    private val base: HttpUrl = "https://api.football-data.org/v4/".toHttpUrl(),
    private val limiter: RateLimiter = RateLimiter(10),
) : SportsProvider {
    override val id = SportsProviderId.FOOTBALL_DATA

    private fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject {
        val url = base.newBuilder().addPathSegments(path).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return http.getJson(Request.Builder().url(url).header("X-Auth-Token", token).build(), limiter) as? JsonObject
            ?: throw SportsException("Unexpected response", SportsException.Kind.MALFORMED)
    }

    override fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture> =
        // Query one day either side, then keep matches whose kick-off is on [date] in the viewer's zone.
        get("matches", mapOf("dateFrom" to date.minusDays(1).toString(), "dateTo" to date.plusDays(1).toString()))
            .arr("matches").mapNotNull(::fixture)
            .filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == date }

    override fun live(): List<Fixture> = get("matches", mapOf("status" to "IN_PLAY,PAUSED")).arr("matches").mapNotNull(::fixture)

    override fun detail(fixtureId: String): FixtureDetail {
        val m = get("matches/${fixtureId.unscoped()}")
        val f = fixture(m) ?: throw SportsException("Unexpected match", SportsException.Kind.MALFORMED)
        return FixtureDetail(f) // statistics are not part of the documented v4 match resource on the free plan
    }

    override fun standings(leagueId: String): List<StandingRow> =
        get("competitions/${leagueId.unscoped()}/standings").arr("standings").firstOrNull { it.str("type") == "TOTAL" }
            ?.arr("table").orEmpty().mapNotNull { r ->
                val t = r.obj("team")?.let(::team) ?: return@mapNotNull null
                StandingRow(
                    position = r.int("position") ?: return@mapNotNull null, team = t, played = r.int("playedGames") ?: 0,
                    won = r.int("won") ?: 0, drawn = r.int("draw") ?: 0, lost = r.int("lost") ?: 0,
                    goalsFor = r.int("goalsFor"), goalsAgainst = r.int("goalsAgainst"), points = r.int("points") ?: 0, form = r.str("form"),
                )
            }

    /** The v4 API has no team search; teams are reached through fixtures and tables instead. */
    override fun searchTeams(query: String): List<Team> = emptyList()

    override fun leagues(): List<League> = get("competitions").arr("competitions").mapNotNull { c ->
        League(id.scoped(c.str("id") ?: return@mapNotNull null), c.str("name") ?: return@mapNotNull null, c.obj("area")?.str("name"), c.str("emblem"))
    }

    private fun team(t: JsonObject): Team? = Team(
        id = id.scoped(t.str("id") ?: return null),
        name = t.str("name") ?: t.str("shortName") ?: return null,
        shortName = t.str("shortName"),
        alternates = listOfNotNull(t.str("shortName"), t.str("tla")).distinct(),
        badgeUrl = t.str("crest"),
    )

    private fun fixture(m: JsonObject): Fixture? {
        val comp = m.obj("competition") ?: return null
        val score = m.obj("score")
        val current = score?.obj("fullTime")?.takeIf { it.int("home") != null } ?: score?.obj("halfTime")
        return Fixture(
            id = id.scoped(m.str("id") ?: return null),
            sport = Sport.SOCCER,
            league = League(id.scoped(comp.str("id") ?: return null), comp.str("name") ?: "", m.obj("area")?.str("name"), comp.str("emblem")),
            home = m.obj("homeTeam")?.let(::team) ?: return null,
            away = m.obj("awayTeam")?.let(::team) ?: return null,
            startMillis = m.str("utcDate")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null,
            status = status(m.str("status")),
            clock = m.int("minute")?.let { min -> "$min'" + (m.int("injuryTime")?.let { "+$it" } ?: "") },
            homeScore = current?.int("home"),
            awayScore = current?.int("away"),
            venue = m.str("venue"),
            round = m.int("matchday")?.let { "Matchday $it" } ?: m.str("stage")?.replace('_', ' ')?.lowercase()?.replaceFirstChar { it.uppercase() },
        )
    }

    private fun status(raw: String?) = when (raw) {
        "SCHEDULED", "TIMED" -> MatchStatus.SCHEDULED
        "IN_PLAY" -> MatchStatus.LIVE
        "PAUSED" -> MatchStatus.HALFTIME
        "FINISHED", "AWARDED" -> MatchStatus.FINISHED
        "POSTPONED", "SUSPENDED" -> MatchStatus.POSTPONED
        "CANCELLED" -> MatchStatus.CANCELLED
        else -> MatchStatus.UNKNOWN
    }
}
