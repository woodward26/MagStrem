package com.magstrem.data.sports

import com.magstrem.core.model.Broadcast
import com.magstrem.core.model.EventKind
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.GameLeader
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchEvent
import com.magstrem.core.model.MatchStat
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamSide
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import com.magstrem.core.model.metaLine

/**
 * The NHL's own feed (api-web.nhle.com), the JSON behind nhl.com and the league's app. **The data is the league's,
 * the feed is undocumented**: the NHL publishes no developer docs, has already retired one host without notice,
 * and its terms allow "non-commercial, informational, personal use" only, so this source is switchable in
 * settings. Shapes were taken from real responses (see test resources).
 *
 * What it adds to the other sources: the TV networks carrying each game with their country and whether they are
 * the national, home or away broadcast, shots on goal, every goal with its scorer and assists, penalties and the
 * three stars.
 *
 * Ids: fixture `NHL_WEB:<gameId>`, league `NHL_WEB:nhl`, team `NHL_WEB:<abbrev>`.
 */
class NhlProvider(
    private val http: OkHttpClient,
    private val base: HttpUrl = "https://api-web.nhle.com/v1/".toHttpUrl(),
    private val limiter: RateLimiter = RateLimiter(30), // no published quota: self-imposed courtesy limit
    private val today: (ZoneId) -> LocalDate = { LocalDate.now(it) },
) : SportsProvider {
    override val id = SportsProviderId.NHL_WEB

    /** Full team names by abbreviation ("SEA" → "Seattle Kraken"): the live scores carry the nickname only. */
    private val fullNames = ConcurrentHashMap<String, String>()

    private fun get(path: String): JsonObject {
        val url = base.newBuilder().addPathSegments(path).build()
        return http.getJson(Request.Builder().url(url).header("Accept", "application/json").build(), limiter) as? JsonObject
            ?: throw SportsException("Unexpected NHL response", SportsException.Kind.MALFORMED)
    }

    override fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture> {
        // One call answers with a week of games from the date asked. Start a day early: the league's day is
        // North American, and an evening game there is already the next day for a viewer further east.
        return get("schedule/${date.minusDays(1)}").arr("gameWeek").flatMap { it.arr("games") }
            .mapNotNull(::fixture)
            .filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == date }
            .distinctBy { it.id }.sortedBy { it.startMillis }
    }

    override fun live(): List<Fixture> {
        // The dated address rather than "now", which answers with a redirect first.
        val games = get("score/${today(EASTERN)}").arr("games")
        if (games.any { g -> listOf("homeTeam", "awayTeam").any { side -> g.obj(side)?.str("abbrev")?.let { !fullNames.containsKey(it) } == true } }) learnNames()
        return games.mapNotNull(::fixture).filter { it.status.isLive }
    }

    override fun detail(fixtureId: String): FixtureDetail {
        val g = get("gamecenter/${fixtureId.unscoped()}/landing")
        val f = fixture(g) ?: throw SportsException("Unexpected NHL response", SportsException.Kind.MALFORMED)
        val homeAbbr = g.obj("homeTeam")?.str("abbrev")
        fun side(abbr: String?): TeamSide? = when (abbr) { null -> null; homeAbbr -> TeamSide.HOME; else -> TeamSide.AWAY }
        val summary = g.obj("summary")
        val goals = summary?.arr("scoring").orEmpty().flatMap { period ->
            val n = period.obj("periodDescriptor")?.int("number")
            period.arr("goals").mapNotNull { goal ->
                val scorer = goal.name("name") ?: return@mapNotNull null
                val assists = goal.arr("assists").mapNotNull { it.name("name") }
                val strength = STRENGTH[goal.str("strength")]
                MatchEvent(
                    clock = goal.str("timeInPeriod").orEmpty(), period = n, kind = EventKind.GOAL,
                    text = listOfNotNull(scorer + (strength?.let { " ($it)" } ?: ""), assists.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Assists: ")).metaLine(),
                    side = side(goal.name("teamAbbrev")), player = scorer,
                    homeScore = goal.int("homeScore"), awayScore = goal.int("awayScore"),
                )
            }
        }
        val penalties = summary?.arr("penalties").orEmpty().flatMap { period ->
            val n = period.obj("periodDescriptor")?.int("number")
            period.arr("penalties").mapNotNull { p ->
                val what = p.str("descKey")?.replace('-', ' ')?.replaceFirstChar { it.uppercase() } ?: return@mapNotNull null
                val who = p.obj("committedByPlayer")?.let { c -> listOfNotNull(c.name("firstName"), c.name("lastName")).joinToString(" ").takeIf { it.isNotEmpty() } }
                MatchEvent(
                    clock = p.str("timeInPeriod").orEmpty(), period = n, kind = EventKind.PENALTY,
                    text = listOfNotNull(what, p.int("duration")?.let { "$it min" }, who).metaLine(),
                    side = side(p.name("teamAbbrev")), player = who,
                )
            }
        }
        val stars = summary?.arr("threeStars").orEmpty().mapNotNull { s ->
            val who = s.name("name") ?: return@mapNotNull null
            val line = if (s.int("goals") != null || s.int("assists") != null) "${s.int("goals") ?: 0} G, ${s.int("assists") ?: 0} A"
            else s.str("savePctg")?.let { "Save % $it" } ?: ""
            GameLeader(side(s.str("teamAbbrev")) ?: return@mapNotNull null, "Star ${s.int("star") ?: return@mapNotNull null}", who, line)
        }
        val shots = g.obj("homeTeam")?.str("sog")?.let { h -> g.obj("awayTeam")?.str("sog")?.let { a -> MatchStat("Shots on goal", h, a) } }
        return FixtureDetail(
            fixture = f,
            stats = listOfNotNull(shots),
            events = (goals + penalties).sortedWith(compareBy({ it.period ?: 0 }, { it.clock })),
            leaders = stars,
        )
    }

    override fun standings(leagueId: String): List<StandingRow> = standingRows(get("standings/${today(EASTERN)}"))

    override fun searchTeams(query: String): List<Team> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return standingRows(get("standings/${today(EASTERN)}")).map { it.team }.filter { t -> t.name.lowercase().contains(q) || t.alternates.any { it.lowercase() == q } }
    }

    override fun leagues(): List<League> = listOf(LEAGUE)

    private fun standingRows(root: JsonObject): List<StandingRow> = root.arr("standings").mapNotNull { r ->
        val name = r.name("teamName") ?: return@mapNotNull null
        val abbr = r.name("teamAbbrev") ?: return@mapNotNull null
        fullNames[abbr] = name
        StandingRow(
            position = r.int("leagueSequence") ?: return@mapNotNull null,
            team = Team(id.scoped(abbr), name, abbr, listOfNotNull(abbr, r.name("teamCommonName"))),
            played = r.int("gamesPlayed") ?: 0, won = r.int("wins") ?: 0,
            // Hockey has no draws: this column carries overtime and shootout losses, which earn a point.
            drawn = r.int("otLosses") ?: 0, lost = r.int("losses") ?: 0,
            goalsFor = r.int("goalFor"), goalsAgainst = r.int("goalAgainst"), points = r.int("points") ?: 0,
            form = r.str("streakCode")?.let { c -> c + (r.str("streakCount") ?: "") },
        )
    }.sortedBy { it.position }

    private fun learnNames() { runCatching { standingRows(get("standings/${today(EASTERN)}")) } }

    private fun team(t: JsonObject?): Team? {
        val abbr = t?.str("abbrev") ?: return null
        val nick = t.name("commonName") ?: t.name("name")
        val place = t.name("placeName")
        val full = if (place != null && nick != null) "$place $nick".also { fullNames[abbr] = it } else fullNames[abbr] ?: nick ?: return null
        return Team(id.scoped(abbr), full, abbr, listOfNotNull(abbr, nick))
    }

    private fun fixture(g: JsonObject): Fixture? {
        val gameId = g.str("id") ?: return null
        val home = team(g.obj("homeTeam")) ?: return null
        val away = team(g.obj("awayTeam")) ?: return null
        val start = g.str("startTimeUTC")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        val status = when (g.str("gameScheduleState")) {
            "PPD" -> MatchStatus.POSTPONED
            "CNCL" -> MatchStatus.CANCELLED
            else -> when (g.str("gameState")) {
                "LIVE", "CRIT" -> MatchStatus.LIVE
                "OFF", "FINAL" -> MatchStatus.FINISHED // both mean over: preseason games read FINAL, the others OFF
                "FUT", "PRE" -> MatchStatus.SCHEDULED
                else -> MatchStatus.UNKNOWN
            }
        }
        val started = status == MatchStatus.LIVE || status == MatchStatus.FINISHED
        return Fixture(
            id = id.scoped(gameId), sport = Sport.ICE_HOCKEY, league = LEAGUE, home = home, away = away, startMillis = start, status = status,
            clock = if (status == MatchStatus.LIVE) clock(g) else null,
            homeScore = g.obj("homeTeam")?.int("score")?.takeIf { started }, awayScore = g.obj("awayTeam")?.int("score")?.takeIf { started },
            venue = g.name("venue"),
            round = g.obj("specialEvent")?.name("name") ?: when (g.int("gameType")) { 1 -> "Preseason"; 3 -> "Playoffs"; else -> null },
            broadcasts = g.arr("tvBroadcasts")
                .sortedBy { MARKET_ORDER.indexOf(it.str("market")).let { i -> if (i < 0) MARKET_ORDER.size else i } }
                .mapNotNull { b -> b.str("network")?.let { Broadcast(it, b.str("countryCode")?.lowercase()) } }
                .distinctBy { it.name.lowercase() + "|" + it.region },
        )
    }

    /** "2nd 12:34", "OT 03:21", "Shootout", "End of 1st" during an intermission; as the feed's clock and period say. */
    private fun clock(g: JsonObject): String? {
        val p = g.obj("periodDescriptor") ?: return null
        val period = when (p.str("periodType")) {
            "SO" -> return "Shootout"
            "OT" -> "OT"
            else -> ordinal(p.int("number") ?: return null)
        }
        val c = g.obj("clock") ?: return period
        return if (c.str("inIntermission") == "true") "End of $period" else listOfNotNull(period, c.str("timeRemaining")).joinToString(" ")
    }

    private fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }

    /** Names arrive as objects keyed by language (`{"default": "Maple Leafs"}`), or now and then as plain text. */
    private fun JsonObject.name(key: String): String? = obj(key)?.str("default") ?: str(key)

    companion object {
        private val EASTERN: ZoneId = ZoneId.of("America/New_York")
        private val LEAGUE = League("NHL_WEB:nhl", "NHL", "USA / Canada")
        private val MARKET_ORDER = listOf("N", "H", "A") // national, home, away
        private val STRENGTH = mapOf("pp" to "power play", "sh" to "short-handed", "en" to "empty net")
    }
}
