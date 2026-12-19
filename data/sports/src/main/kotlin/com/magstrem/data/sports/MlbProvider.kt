package com.magstrem.data.sports

import com.magstrem.core.model.Broadcast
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
import java.time.ZoneId
import com.magstrem.core.model.metaLine

/**
 * MLB's own feed (statsapi.mlb.com), the JSON behind the league's site and apps. **The data is the league's, the
 * feed is undocumented**: MLB publishes no developer docs, can change it without notice, and its notice allows
 * "individual, non-commercial, non-bulk use" only, so this source is switchable in settings. Shapes were taken
 * from real responses (see test resources).
 *
 * What it adds to the other sources: every regional and national TV network carrying a game (which is what tells
 * a viewer which of their channels has it), the live count, outs and runners, and line scores by inning.
 *
 * One schedule call serves a day; nothing is polled faster than the feed's own cache (10–20 s) allows.
 *
 * Ids: fixture `MLB_STATS:<gamePk>`, league `MLB_STATS:1`, team `MLB_STATS:t<teamId>`.
 */
class MlbProvider(
    private val http: OkHttpClient,
    private val base: HttpUrl = "https://statsapi.mlb.com/api/".toHttpUrl(),
    private val limiter: RateLimiter = RateLimiter(30), // no published quota: self-imposed courtesy limit
    private val today: (ZoneId) -> LocalDate = { LocalDate.now(it) },
) : SportsProvider {
    override val id = SportsProviderId.MLB_STATS

    /** Abbreviation and nickname by team id, from one small call per app run (the schedule carries full names only). */
    @Volatile private var teamExtras: Map<Int, Pair<String?, String?>>? = null

    private fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject {
        val url = base.newBuilder().addPathSegments(path).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return http.getJson(Request.Builder().url(url).header("Accept", "application/json").build(), limiter) as? JsonObject
            ?: throw SportsException("Unexpected MLB response", SportsException.Kind.MALFORMED)
    }

    private fun schedule(params: Map<String, String>): List<JsonObject> =
        get("v1/schedule", mapOf("sportId" to "1", "hydrate" to "linescore,broadcasts(all),venue") + params).arr("dates").flatMap { it.arr("games") }

    override fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture> {
        // The feed files a game under the ballpark's calendar day. A late West Coast game is already "tomorrow"
        // for a viewer further east, so ask for the day before as well and keep what starts on the viewer's day.
        return schedule(mapOf("startDate" to date.minusDays(1).toString(), "endDate" to date.toString()))
            .mapNotNull(::fixture)
            .filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == date }
            .distinctBy { it.id }.sortedBy { it.startMillis }
    }

    override fun live(): List<Fixture> {
        val day = today(EASTERN)
        return schedule(mapOf("startDate" to day.minusDays(1).toString(), "endDate" to day.toString())).mapNotNull(::fixture).filter { it.status.isLive }
    }

    override fun detail(fixtureId: String): FixtureDetail {
        val game = schedule(mapOf("gamePk" to fixtureId.unscoped())).firstOrNull() ?: throw SportsException("Game not found", SportsException.Kind.NOT_FOUND)
        val f = fixture(game) ?: throw SportsException("Unexpected MLB response", SportsException.Kind.MALFORMED)
        val line = game.obj("linescore")
        val totals = line?.obj("teams")
        fun total(key: String) = totals?.let { t -> MatchStat(TOTALS.getValue(key), t.obj("home")?.str(key) ?: "–", t.obj("away")?.str(key) ?: "–") }
        val innings = line?.arr("innings").orEmpty().mapNotNull { inn ->
            val n = inn.str("ordinalNum") ?: return@mapNotNull null
            // An inning half not played yet has no runs field: shown as a dash, not as zero.
            MatchStat("$n inning", inn.obj("home")?.str("runs") ?: "–", inn.obj("away")?.str("runs") ?: "–")
        }
        return FixtureDetail(
            fixture = f,
            stats = listOfNotNull(total("runs"), total("hits"), total("errors"), total("leftOnBase")) + innings,
            lastPlay = if (f.status.isLive && line != null) situation(line) else null,
        )
    }

    /** "2-1 count, 2 out  At bat: Francisco Lindor  Pitching: José Alvarado  On base: 2nd", from the fields published. */
    private fun situation(line: JsonObject): String? {
        val offense = line.obj("offense")
        val bases = listOf("first" to "1st", "second" to "2nd", "third" to "3rd").filter { offense?.obj(it.first) != null }.map { it.second }
        val outs = line.int("outs")
        val count = line.int("balls")?.let { b -> line.int("strikes")?.let { s -> "$b-$s count" } }
        return listOfNotNull(
            listOfNotNull(count, outs?.let { "$it out" }).joinToString(", ").takeIf { it.isNotEmpty() },
            offense?.obj("batter")?.str("fullName")?.let { "At bat: $it" },
            line.obj("defense")?.obj("pitcher")?.str("fullName")?.let { "Pitching: $it" },
            if (bases.isEmpty()) "Bases empty" else "On base: ${bases.joinToString(", ")}",
        ).metaLine().takeIf { it.isNotEmpty() }
    }

    override fun standings(leagueId: String): List<StandingRow> {
        val season = today(EASTERN).let { if (it.monthValue < 3) it.year - 1 else it.year } // the table of the season last played until spring
        val records = get("v1/standings", mapOf("leagueId" to "103,104", "season" to season.toString(), "hydrate" to "team")).arr("records")
        return records.flatMap { it.arr("teamRecords") }.mapNotNull { r ->
            val t = r.obj("team") ?: return@mapNotNull null
            val name = t.str("name") ?: return@mapNotNull null
            val wins = r.int("wins") ?: 0
            val losses = r.int("losses") ?: 0
            StandingRow(
                position = r.int("sportRank") ?: return@mapNotNull null,
                team = Team(id.scoped("t${t.str("id")}"), name, t.str("abbreviation"), listOfNotNull(t.str("abbreviation"), t.str("teamName"))),
                played = r.int("gamesPlayed") ?: (wins + losses), won = wins, drawn = 0, lost = losses,
                goalsFor = r.int("runsScored"), goalsAgainst = r.int("runsAllowed"),
                // Baseball ranks by wins, not points (the same convention as the other US leagues here).
                points = wins,
                form = r.obj("streak")?.str("streakCode"),
            )
        }.sortedBy { it.position }
    }

    override fun searchTeams(query: String): List<Team> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return get("v1/teams", mapOf("sportId" to "1")).arr("teams").mapNotNull { t ->
            val name = t.str("name") ?: return@mapNotNull null
            Team(id.scoped("t${t.str("id")}"), name, t.str("abbreviation"), listOfNotNull(t.str("abbreviation"), t.str("teamName")))
        }.filter { t -> t.name.lowercase().contains(q) || t.alternates.any { it.lowercase() == q } }
    }

    override fun leagues(): List<League> = listOf(LEAGUE)

    private fun extras(): Map<Int, Pair<String?, String?>> = teamExtras ?: runCatching {
        get("v1/teams", mapOf("sportId" to "1")).arr("teams").mapNotNull { t -> t.int("id")?.let { it to (t.str("abbreviation") to t.str("teamName")) } }.toMap()
    }.getOrDefault(emptyMap()).also { if (it.isNotEmpty()) teamExtras = it }

    private fun team(side: JsonObject?): Team? {
        val t = side?.obj("team") ?: return null
        val name = t.str("name") ?: return null
        val (abbr, nick) = t.int("id")?.let { extras()[it] } ?: (null to null)
        return Team(id.scoped("t${t.str("id")}"), name, abbr, listOfNotNull(abbr, nick))
    }

    private fun fixture(g: JsonObject): Fixture? {
        val pk = g.str("gamePk") ?: return null
        val teams = g.obj("teams") ?: return null
        val home = team(teams.obj("home")) ?: return null
        val away = team(teams.obj("away")) ?: return null
        val start = g.str("gameDate")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        val status = status(g.obj("status"))
        val line = g.obj("linescore")
        val started = status == MatchStatus.LIVE || status == MatchStatus.FINISHED
        return Fixture(
            id = id.scoped(pk), sport = Sport.BASEBALL, league = LEAGUE, home = home, away = away, startMillis = start, status = status,
            clock = if (status == MatchStatus.LIVE) clock(g.obj("status"), line) else null,
            homeScore = teams.obj("home")?.int("score")?.takeIf { started }, awayScore = teams.obj("away")?.int("score")?.takeIf { started },
            venue = g.obj("venue")?.str("name"),
            round = round(g),
            broadcasts = broadcasts(g),
        )
    }

    /** "Top 5th, 2 out"; a game held up by weather says so ("Delayed") instead of showing a stale inning. */
    private fun clock(status: JsonObject?, line: JsonObject?): String? {
        val detailed = status?.str("detailedState").orEmpty()
        if (detailed.startsWith("Delayed", ignoreCase = true) || detailed.startsWith("Suspended", ignoreCase = true)) return detailed
        val inning = line?.str("currentInningOrdinal") ?: return null
        val half = line.str("inningState")
        return listOfNotNull(listOfNotNull(half, inning).joinToString(" "), line.int("outs")?.takeIf { half == "Top" || half == "Bottom" }?.let { "$it out" }).joinToString(", ")
    }

    private fun status(s: JsonObject?): MatchStatus {
        val detailed = s?.str("detailedState").orEmpty().lowercase()
        return when {
            detailed.startsWith("postponed") -> MatchStatus.POSTPONED
            detailed.startsWith("cancel") -> MatchStatus.CANCELLED
            else -> when (s?.str("abstractGameState")) {
                "Live" -> MatchStatus.LIVE
                "Final" -> MatchStatus.FINISHED
                "Preview" -> MatchStatus.SCHEDULED
                else -> MatchStatus.UNKNOWN
            }
        }
    }

    /** Postseason and special games as the feed names them ("World Series Game 5"); nothing for the regular season. */
    private fun round(g: JsonObject): String? {
        val series = g.str("seriesDescription")?.takeIf { !it.equals("Regular Season", ignoreCase = true) } ?: return null
        val n = g.int("seriesGameNumber")
        return if (n != null && g.str("gameType") in POSTSEASON) "$series Game $n" else series
    }

    /**
     * TV networks only (the feed also lists radio), national ones first, then the home side's, then the visitors'.
     * A sponsor's tail ("…Presented by Progressive") is cut so the name can match a channel. The feed publishes
     * no country for a network, so none is given.
     */
    private fun broadcasts(g: JsonObject): List<Broadcast> = g.arr("broadcasts")
        .filter { it.str("type") == "TV" }
        .sortedBy { b -> if (b.str("isNational") == "true") 0 else if (b.str("homeAway") == "home") 1 else 2 }
        .mapNotNull { b -> b.str("name")?.replace(SPONSOR, "")?.trim()?.takeIf { it.isNotEmpty() } }
        .distinctBy { it.lowercase() }
        .map { Broadcast(it) }

    companion object {
        private val EASTERN: ZoneId = ZoneId.of("America/New_York")
        private val LEAGUE = League("MLB_STATS:1", "MLB", "USA")
        private val SPONSOR = Regex("(?i),?\\s+presented by\\s.*$")
        private val POSTSEASON = setOf("F", "D", "L", "W")
        private val TOTALS = mapOf("runs" to "Runs", "hits" to "Hits", "errors" to "Errors", "leftOnBase" to "Left on base")
    }
}
