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
import java.time.format.DateTimeFormatter

/** An ESPN competition, addressed by its URL path ("football/nfl", "soccer/eng.1"). */
data class EspnLeague(val path: String, val name: String, val sport: Sport)

/**
 * ESPN's public site JSON (site.api.espn.com) — **unofficial and undocumented**. Shapes were taken from
 * live responses (see test resources); ESPN can change them at any time and its terms restrict commercial
 * reuse, so this provider is switchable in settings. Gives live clocks, box-score stats, broadcasters and,
 * for American football, ball possession and down & distance.
 *
 * Ids: fixture `ESPN:<path>:<eventId>`, league `ESPN:<path>`, team `ESPN:<path>:t<teamId>`.
 */
class EspnProvider(
    private val http: OkHttpClient,
    private val leaguesToFollow: List<EspnLeague> = DEFAULT_LEAGUES,
    private val base: HttpUrl = "https://site.api.espn.com/apis/".toHttpUrl(),
    private val limiter: RateLimiter = RateLimiter(60), // no published quota: self-imposed courtesy limit
) : SportsProvider {
    override val id = SportsProviderId.ESPN
    private val teamCache = HashMap<String, List<Team>>()

    private fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject {
        val url = base.newBuilder().addPathSegments(path).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return http.getJson(Request.Builder().url(url).header("Accept", "application/json").build(), limiter) as? JsonObject
            ?: throw SportsException("Unexpected ESPN response", SportsException.Kind.MALFORMED)
    }

    override fun fixtures(date: LocalDate, zone: ZoneId): List<Fixture> {
        // ESPN groups scoreboards by US-Eastern calendar day and accepts single dates only (a date range is
        // rejected with HTTP 400, verified against the live API). Ask for the Eastern days that overlap the
        // viewer's local day, then filter by local date.
        val days = easternDatesCovering(date, zone)
        return leaguesToFollow.flatMap { l -> days.flatMap { d -> runCatching { scoreboard(l, mapOf("dates" to d.format(YMD))) }.getOrDefault(emptyList()) } }
            .filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == date }
            .distinctBy { it.id }.sortedBy { it.startMillis }
    }

    override fun live(): List<Fixture> =
        leaguesToFollow.flatMap { l -> runCatching { scoreboard(l, emptyMap()) }.getOrDefault(emptyList()) }.filter { it.status.isLive }

    private fun scoreboard(l: EspnLeague, params: Map<String, String>): List<Fixture> =
        get("site/v2/sports/${l.path}/scoreboard", params).arr("events").mapNotNull { e ->
            val comp = e.arr("competitions").firstOrNull() ?: return@mapNotNull null
            fixture(l, e.str("id") ?: return@mapNotNull null, e.str("date") ?: comp.str("date"), e.obj("status") ?: comp.obj("status"), comp)
        }

    override fun detail(fixtureId: String): FixtureDetail {
        val (path, eventId) = fixtureId.unscoped().let { it.substringBeforeLast(':') to it.substringAfterLast(':') }
        val league = leaguesToFollow.firstOrNull { it.path == path } ?: EspnLeague(path, path, Sport.OTHER)
        val root = get("site/v2/sports/$path/summary", mapOf("event" to eventId))
        val comp = root.obj("header")?.arr("competitions")?.firstOrNull() ?: throw SportsException("Unknown event", SportsException.Kind.NOT_FOUND)
        val fixture = fixture(league, eventId, comp.str("date"), comp.obj("status"), comp)
            ?: throw SportsException("Unexpected ESPN event", SportsException.Kind.MALFORMED)
        val teams = root.obj("boxscore")?.arr("teams").orEmpty()
        val home = teams.firstOrNull { it.str("homeAway") == "home" } ?: teams.getOrNull(1)
        val away = teams.firstOrNull { it.str("homeAway") == "away" } ?: teams.getOrNull(0)
        val stats = home?.arr("statistics").orEmpty().mapNotNull { hs ->
            val name = hs.str("name") ?: return@mapNotNull null
            val label = hs.str("label") ?: name
            val av = away?.arr("statistics")?.firstOrNull { it.str("name") == name }?.str("displayValue") ?: "–"
            MatchStat(label.replaceFirstChar { it.uppercase() }, hs.str("displayValue") ?: "–", av)
        }
        val possession = home?.arr("statistics")?.firstOrNull { it.str("name") == "possessionPct" }?.str("displayValue")?.toDoubleOrNull()?.let { Math.round(it).toInt() }
        // American football live situation (present only while a game is in progress).
        val situation = comp.obj("situation") ?: root.obj("situation")
        val ballTeamId = situation?.str("possession")
        val ball = ballTeamId?.let { tid -> listOf(fixture.home, fixture.away).firstOrNull { it.id.endsWith(":t$tid") }?.name }
        return FixtureDetail(
            fixture = fixture,
            stats = stats.filterNot { it.name.equals("Possession", true) },
            possessionHome = possession,
            downAndDistance = situation?.str("downDistanceText") ?: situation?.str("shortDownDistanceText"),
            ballPossession = ball,
        )
    }

    override fun standings(leagueId: String): List<StandingRow> {
        val path = leagueId.unscoped()
        val root = get("v2/sports/$path/standings")
        val groups = root.arr("children").ifEmpty { listOf(root) }
        val entries = groups.flatMap { it.obj("standings")?.arr("entries").orEmpty() }
        return entries.mapIndexedNotNull { i, e ->
            val t = e.obj("team") ?: return@mapIndexedNotNull null
            fun stat(n: String) = e.arr("stats").firstOrNull { it.str("name") == n }?.let { it.str("value")?.toDoubleOrNull() ?: it.str("displayValue")?.toDoubleOrNull() }?.toInt()
            StandingRow(
                position = stat("rank") ?: (i + 1),
                team = Team("ESPN:$path:t${t.str("id")}", t.str("displayName") ?: return@mapIndexedNotNull null, t.str("abbreviation"), listOfNotNull(t.str("abbreviation")),
                    badgeUrl = t.arr("logos").firstOrNull()?.str("href")),
                played = stat("gamesPlayed") ?: ((stat("wins") ?: 0) + (stat("losses") ?: 0) + (stat("ties") ?: 0)),
                won = stat("wins") ?: 0, drawn = stat("ties") ?: 0, lost = stat("losses") ?: 0,
                goalsFor = stat("pointsFor"), goalsAgainst = stat("pointsAgainst"),
                // US leagues rank by wins, not points: "points" is only published for football (soccer).
                points = stat("points") ?: stat("wins") ?: 0,
            )
        }.sortedBy { it.position }
    }

    override fun searchTeams(query: String): List<Team> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return leaguesToFollow.flatMap { l ->
            synchronized(teamCache) { teamCache[l.path] } ?: runCatching {
                get("site/v2/sports/${l.path}/teams").arr("sports").flatMap { it.arr("leagues") }.flatMap { it.arr("teams") }
                    .mapNotNull { it.obj("team")?.let { t -> team(l, t) } }
            }.getOrDefault(emptyList()).also { synchronized(teamCache) { teamCache[l.path] = it } }
        }.filter { t -> (listOf(t.name) + t.alternates).any { it.lowercase().contains(q) } }.distinctBy { it.id }
    }

    override fun leagues(): List<League> = leaguesToFollow.map { League("ESPN:${it.path}", it.name) }

    private fun fixture(l: EspnLeague, eventId: String, date: String?, status: JsonObject?, comp: JsonObject): Fixture? {
        val competitors = comp.arr("competitors")
        val home = competitors.firstOrNull { it.str("homeAway") == "home" } ?: return null
        val away = competitors.firstOrNull { it.str("homeAway") == "away" } ?: return null
        val type = status?.obj("type")
        val state = type?.str("state")
        val name = type?.str("name").orEmpty()
        val st = when {
            name.contains("POSTPONED") || name.contains("DELAYED") || name.contains("SUSPENDED") -> MatchStatus.POSTPONED
            name.contains("CANCELED") || name.contains("CANCELLED") || name.contains("ABANDONED") -> MatchStatus.CANCELLED
            name == "STATUS_HALFTIME" -> MatchStatus.HALFTIME
            state == "in" -> MatchStatus.LIVE
            state == "post" -> MatchStatus.FINISHED
            state == "pre" -> MatchStatus.SCHEDULED
            else -> MatchStatus.UNKNOWN
        }
        val started = st == MatchStatus.LIVE || st == MatchStatus.HALFTIME || st == MatchStatus.FINISHED
        return Fixture(
            id = "${SportsProviderId.ESPN.name}:${l.path}:$eventId",
            sport = l.sport,
            league = League("ESPN:${l.path}", l.name),
            home = team(l, home.obj("team") ?: return null) ?: return null,
            away = team(l, away.obj("team") ?: return null) ?: return null,
            startMillis = date?.let { parseDate(it) } ?: return null,
            status = st,
            clock = type?.str("shortDetail")?.takeIf { st.isLive },
            homeScore = if (started) home.int("score") else null,
            awayScore = if (started) away.int("score") else null,
            venue = comp.obj("venue")?.str("fullName"),
            broadcasts = broadcasts(comp),
        )
    }

    private fun broadcasts(comp: JsonObject): List<Broadcast> {
        val geo = comp.arr("geoBroadcasts").mapNotNull { g -> g.obj("media")?.str("shortName")?.let { Broadcast(it, g.str("region")) } }
        val plain = comp.arr("broadcasts").flatMap { b -> (b["names"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } }
            .map { Broadcast(it, null) }
        return (geo + plain).distinctBy { it.name.lowercase() }
    }

    private fun team(l: EspnLeague, t: JsonObject): Team? = Team(
        id = "ESPN:${l.path}:t${t.str("id") ?: return null}",
        name = t.str("displayName") ?: return null,
        shortName = t.str("shortDisplayName"),
        alternates = listOfNotNull(t.str("abbreviation"), t.str("shortDisplayName"), t.str("name")?.takeIf { it.length > 3 }, t.str("location")?.takeIf { it != t.str("displayName") }).distinct(),
        badgeUrl = t.str("logo") ?: t.arr("logos").firstOrNull()?.str("href"),
    )

    companion object {
        private val YMD = DateTimeFormatter.BASIC_ISO_DATE
        private val EASTERN: ZoneId = ZoneId.of("America/New_York")

        /** US-Eastern calendar dates overlapping [date] in [zone] (one or two dates). */
        fun easternDatesCovering(date: LocalDate, zone: ZoneId): List<LocalDate> {
            val start = date.atStartOfDay(zone).withZoneSameInstant(EASTERN).toLocalDate()
            val end = date.plusDays(1).atStartOfDay(zone).minusNanos(1).withZoneSameInstant(EASTERN).toLocalDate()
            return generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.toList()
        }

        /** ESPN dates look like "2026-11-06T20:00Z" (no seconds). */
        fun parseDate(raw: String): Long? = runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(raw.removeSuffix("Z") + ":00Z").toEpochMilli() }.getOrNull()

        val DEFAULT_LEAGUES = listOf(
            EspnLeague("football/nfl", "NFL", Sport.AMERICAN_FOOTBALL),
            EspnLeague("football/college-football", "College Football", Sport.AMERICAN_FOOTBALL),
            EspnLeague("basketball/nba", "NBA", Sport.BASKETBALL),
            EspnLeague("basketball/wnba", "WNBA", Sport.BASKETBALL),
            EspnLeague("hockey/nhl", "NHL", Sport.ICE_HOCKEY),
            EspnLeague("baseball/mlb", "MLB", Sport.BASEBALL),
            EspnLeague("soccer/eng.1", "Premier League", Sport.SOCCER),
            EspnLeague("soccer/esp.1", "LaLiga", Sport.SOCCER),
            EspnLeague("soccer/ger.1", "Bundesliga", Sport.SOCCER),
            EspnLeague("soccer/ita.1", "Serie A", Sport.SOCCER),
            EspnLeague("soccer/fra.1", "Ligue 1", Sport.SOCCER),
            EspnLeague("soccer/usa.1", "MLS", Sport.SOCCER),
            EspnLeague("soccer/uefa.champions", "UEFA Champions League", Sport.SOCCER),
            EspnLeague("soccer/uefa.europa", "UEFA Europa League", Sport.SOCCER),
        )
    }
}
