package com.magstrem.data.sports

import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStat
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
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * TheSportsDB (documented at thesportsdb.com/documentation). Multi-sport.
 * v1: key in the URL path. Live scores are a premium v2 endpoint (`X-API-KEY` header); on a free key
 * they are unavailable, so [live] falls back to today's schedule filtered by in-progress status
 * (refreshed less often by the provider: [liveIsRealtime] reports which path was used).
 */
class TheSportsDbProvider(
    private val http: OkHttpClient,
    private val key: String,
    private val v1Base: HttpUrl = "https://www.thesportsdb.com/api/v1/json/".toHttpUrl(),
    private val v2Base: HttpUrl = "https://www.thesportsdb.com/api/v2/json/".toHttpUrl(),
    private val limiter: RateLimiter = RateLimiter(30),
    private val clock: () -> Long = System::currentTimeMillis,
) : SportsProvider {
    override val id = SportsProviderId.THESPORTSDB

    @Volatile var liveIsRealtime: Boolean? = null
        private set

    private fun v1(endpoint: String, params: Map<String, String>): JsonObject {
        val url = v1Base.newBuilder().addPathSegment(key).addPathSegment(endpoint).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return http.getJson(Request.Builder().url(url).build(), limiter) as? JsonObject ?: JsonObject(emptyMap())
    }

    override fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture> =
        // Event dates are UTC: fetch the neighbouring UTC days, then keep the viewer's local date.
        listOf(date.minusDays(1), date, date.plusDays(1)).flatMap { d -> v1("eventsday.php", mapOf("d" to d.toString())).arr("events") }
            .mapNotNull(::fixture).distinctBy { it.id }
            .filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == date }
            .sortedBy { it.startMillis }

    override fun live(): List<Fixture> {
        if (liveIsRealtime != false) {
            try {
                val url = v2Base.newBuilder().addPathSegments("livescore/all").build()
                val root = http.getJson(Request.Builder().url(url).header("X-API-KEY", key).build(), limiter) as? JsonObject
                liveIsRealtime = true
                return root?.arr("livescore").orEmpty().mapNotNull(::fixture)
            } catch (e: SportsException) {
                if (e.kind != SportsException.Kind.INVALID_KEY && e.kind != SportsException.Kind.NOT_AVAILABLE_ON_PLAN && e.kind != SportsException.Kind.NOT_FOUND) throw e
                liveIsRealtime = false // free key: no premium live endpoint
            }
        }
        val today = Instant.ofEpochMilli(clock()).atZone(ZoneOffset.UTC).toLocalDate()
        return v1("eventsday.php", mapOf("d" to today.toString())).arr("events").mapNotNull(::fixture).filter { it.status.isLive }
    }

    override fun detail(fixtureId: String): FixtureDetail {
        val raw = fixtureId.unscoped()
        val event = v1("lookupevent.php", mapOf("id" to raw)).arr("events").firstOrNull()?.let(::fixture)
            ?: throw SportsException("Unknown event", SportsException.Kind.NOT_FOUND)
        val stats = runCatching { v1("lookupeventstats.php", mapOf("id" to raw)).arr("eventstats") }.getOrDefault(emptyList())
            .mapNotNull { s -> MatchStat(s.str("strStat") ?: return@mapNotNull null, s.str("intHome") ?: "–", s.str("intAway") ?: "–") }
        val possession = stats.firstOrNull { it.name.contains("possession", ignoreCase = true) }?.home?.removeSuffix("%")?.trim()?.toIntOrNull()
        return FixtureDetail(event, stats, possession, downAndDistance = null)
    }

    override fun standings(leagueId: String): List<StandingRow> =
        v1("lookuptable.php", mapOf("l" to leagueId.unscoped())).arr("table").mapNotNull { r ->
            StandingRow(
                position = r.int("intRank") ?: return@mapNotNull null,
                team = Team(id.scoped(r.str("idTeam") ?: return@mapNotNull null), r.str("strTeam") ?: return@mapNotNull null, badgeUrl = r.str("strBadge") ?: r.str("strTeamBadge")),
                played = r.int("intPlayed") ?: 0, won = r.int("intWin") ?: 0, drawn = r.int("intDraw") ?: 0, lost = r.int("intLoss") ?: 0,
                goalsFor = r.int("intGoalsFor"), goalsAgainst = r.int("intGoalsAgainst"), points = r.int("intPoints") ?: 0, form = r.str("strForm"),
            )
        }

    /**
     * A team's badge from TheSportsDB's documented team search (`searchteams.php?t=`): the team in [league] when the
     * name matches several (league names compared loosely: "NBA", "English Premier League" for "Premier League"),
     * else the only or first match. `strBadge` is the current field; `strTeamBadge` is read for older answers. Null
     * when no team or no badge is found; a failed request throws [SportsException].
     */
    fun teamBadge(name: String, league: String?): String? {
        if (name.trim().length < 2) return null
        val teams = v1("searchteams.php", mapOf("t" to name.trim())).arr("teams")
        fun badge(t: JsonObject) = t.str("strBadge") ?: t.str("strTeamBadge")
        val l = league?.lowercase()?.trim().orEmpty()
        val inLeague = if (l.isEmpty()) null else teams.firstOrNull { t ->
            val tl = t.str("strLeague")?.lowercase().orEmpty()
            tl.isNotEmpty() && (tl == l || tl.contains(l) || l.contains(tl))
        }
        return (inLeague ?: teams.firstOrNull { badge(it) != null })?.let(::badge)
    }

    override fun searchTeams(query: String): List<Team> =
        if (query.trim().length < 2) emptyList()
        else v1("searchteams.php", mapOf("t" to query.trim())).arr("teams").mapNotNull { t ->
            Team(
                id = id.scoped(t.str("idTeam") ?: return@mapNotNull null),
                name = t.str("strTeam") ?: return@mapNotNull null,
                shortName = t.str("strTeamShort"),
                alternates = (t.str("strTeamAlternate")?.split(',').orEmpty() + listOfNotNull(t.str("strTeamShort"))).map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                badgeUrl = t.str("strBadge") ?: t.str("strTeamBadge"),
                country = t.str("strCountry"),
            )
        }

    override fun leagues(): List<League> = v1("all_leagues.php", emptyMap()).arr("leagues").mapNotNull { l ->
        League(id.scoped(l.str("idLeague") ?: return@mapNotNull null), l.str("strLeague") ?: return@mapNotNull null)
    }

    private fun fixture(e: JsonObject): Fixture? {
        val start = startMillis(e) ?: return null
        val status = status(e.str("strStatus"), start)
        return Fixture(
            id = id.scoped(e.str("idEvent") ?: return null),
            sport = Sport.parse(e.str("strSport")),
            league = League(id.scoped(e.str("idLeague") ?: "0"), e.str("strLeague") ?: "", e.str("strCountry"), e.str("strLeagueBadge")),
            home = Team(id.scoped(e.str("idHomeTeam") ?: "h"), e.str("strHomeTeam") ?: return null, badgeUrl = e.str("strHomeTeamBadge")),
            away = Team(id.scoped(e.str("idAwayTeam") ?: "a"), e.str("strAwayTeam") ?: return null, badgeUrl = e.str("strAwayTeamBadge")),
            startMillis = start,
            status = status,
            clock = e.str("strProgress")?.let { p -> if (p.all { it.isDigit() }) "$p'" else p }?.takeIf { status.isLive },
            homeScore = e.int("intHomeScore"),
            awayScore = e.int("intAwayScore"),
            venue = e.str("strVenue"),
            round = e.str("intRound")?.let { "Round $it" },
        )
    }

    private fun startMillis(e: JsonObject): Long? {
        e.str("strTimestamp")?.let { ts ->
            runCatching { Instant.parse(if (ts.endsWith("Z") || ts.contains('+')) ts else "${ts}Z").toEpochMilli() }.getOrNull()?.let { return it }
        }
        val date = e.str("dateEvent") ?: return null
        val time = e.str("strTime")?.take(8) ?: "00:00:00"
        return runCatching { LocalDateTime.parse("${date}T$time").toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    private fun status(raw: String?, start: Long): MatchStatus {
        val s = raw?.trim()?.uppercase().orEmpty()
        return when {
            s in setOf("FT", "AET", "PEN", "MATCH FINISHED", "FINISHED", "AOT", "AP") -> MatchStatus.FINISHED
            s in setOf("HT", "HALFTIME", "HALF TIME", "BREAK") -> MatchStatus.HALFTIME
            s in setOf("1H", "2H", "ET", "P", "LIVE", "IN PROGRESS", "Q1", "Q2", "Q3", "Q4", "OT", "P1", "P2", "P3", "IN1", "IN2") -> MatchStatus.LIVE
            s in setOf("PST", "POSTPONED", "SUSP", "INT") -> MatchStatus.POSTPONED
            s in setOf("CANC", "CANCELLED", "ABD", "ABANDONED") -> MatchStatus.CANCELLED
            s.isEmpty() || s == "NS" || s == "NOT STARTED" || s == "TBD" -> if (start > clock()) MatchStatus.SCHEDULED else MatchStatus.UNKNOWN
            else -> MatchStatus.UNKNOWN
        }
    }
}
