package com.magstrem.data.sports

import com.magstrem.core.model.Broadcast
import com.magstrem.core.model.EventKind
import com.magstrem.core.model.GameLeader
import com.magstrem.core.model.MatchEvent
import com.magstrem.core.model.TeamSide
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStat
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamLine
import com.magstrem.core.model.TickerFeed
import com.magstrem.core.model.TickerItem
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.magstrem.core.model.metaLine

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

    /**
     * Today's scoreboard for one league as ticker entries (any ESPN path, followed or not), live games first,
     * then finished ones, then those still to start. ESPN's day is the US-Eastern calendar day.
     */
    fun tickerScores(feed: TickerFeed): List<TickerItem.Score> {
        val path = feed.espnPath ?: return emptyList()
        val root = get("site/v2/sports/$path/scoreboard")
        val logo = root.arr("leagues").firstOrNull()?.arr("logos")?.firstOrNull()?.str("href")
        return root.arr("events").mapNotNull { e ->
            val comp = e.arr("competitions").firstOrNull() ?: return@mapNotNull null
            val type = (e.obj("status") ?: comp.obj("status"))?.obj("type") ?: return@mapNotNull null
            val sides = comp.arr("competitors")
            val home = sides.firstOrNull { it.str("homeAway") == "home" } ?: return@mapNotNull null
            val away = sides.firstOrNull { it.str("homeAway") == "away" } ?: return@mapNotNull null
            fun abbr(c: JsonObject): String? = c.obj("team")?.let { it.str("abbreviation") ?: it.str("shortDisplayName") }
            val awayName = abbr(away) ?: return@mapNotNull null
            val homeName = abbr(home) ?: return@mapNotNull null
            val short = type.str("shortDetail").orEmpty()
            val state = when (type.str("state")) {
                "in" -> TickerItem.State.LIVE
                "post" -> TickerItem.State.FINAL
                else -> TickerItem.State.UPCOMING
            }
            val detail = when (state) {
                TickerItem.State.LIVE -> short
                // "Final" → FINAL, "Final/OT" → F/OT; anything else that is over ("Postponed") as published.
                TickerItem.State.FINAL -> if (short.startsWith("Final", ignoreCase = true)) short.substring(5).let { rest -> if (rest.isBlank()) "FINAL" else "F$rest".uppercase() } else short.uppercase()
                TickerItem.State.UPCOMING -> ""
            }
            val started = state != TickerItem.State.UPCOMING
            TickerItem.Score(
                feed, logo, awayName, away.str("score")?.takeIf { started }, homeName, home.str("score")?.takeIf { started },
                state, detail, (e.str("date") ?: comp.str("date"))?.let { runCatching { parseDate(it) }.getOrNull() } ?: 0L,
            )
        }.sortedWith(compareBy({ it.state.ordinal }, { it.startMillis }))
    }

    /** The league's current headlines from ESPN, newest first, as published. */
    fun headlines(feed: TickerFeed, limit: Int): List<String> {
        val path = feed.espnPath ?: return emptyList()
        return get("site/v2/sports/$path/news", mapOf("limit" to limit.toString())).arr("articles")
            .mapNotNull { it.str("headline")?.trim()?.takeIf { h -> h.isNotEmpty() } }.distinct().take(limit)
    }

    private fun scoreboard(l: EspnLeague, params: Map<String, String>): List<Fixture> =
        get("site/v2/sports/${l.path}/scoreboard", params).arr("events").mapNotNull { e ->
            val comp = e.arr("competitions").firstOrNull() ?: return@mapNotNull null
            fixture(l, e.str("id") ?: return@mapNotNull null, e.str("date") ?: comp.str("date"), e.obj("status") ?: comp.obj("status"), comp)
        }

    /**
     * A game's summary. ESPN's feed is unofficial and changes without notice: the JSON is read as a tree (fields the
     * app does not know are ignored), each optional part is read on its own, and if the layout has changed so much
     * that reading it fails anywhere, that is reported as [SportsException.Kind.MALFORMED], never as a crash.
     */
    override fun detail(fixtureId: String): FixtureDetail {
        val (path, eventId) = fixtureId.unscoped().let { it.substringBeforeLast(':') to it.substringAfterLast(':') }
        val league = leaguesToFollow.firstOrNull { it.path == path } ?: EspnLeague(path, path, Sport.OTHER)
        val root = get("site/v2/sports/$path/summary", mapOf("event" to eventId))
        return try {
            summary(root, league, path, eventId)
        } catch (e: SportsException) {
            throw e
        } catch (e: RuntimeException) {
            throw SportsException("ESPN's game data changed shape", SportsException.Kind.MALFORMED, e)
        }
    }

    private fun summary(root: JsonObject, league: EspnLeague, path: String, eventId: String): FixtureDetail {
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
            // ESPN mixes "Corner Kicks" and "SHOTS"; shouting labels are brought to the same case.
            val nice = if (label.length > 3 && label.none { it.isLowerCase() }) label.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } else label
            MatchStat(nice.replaceFirstChar { it.uppercase() }, hs.str("displayValue") ?: "–", av)
        }
        val possession = home?.arr("statistics")?.firstOrNull { it.str("name") == "possessionPct" }?.str("displayValue")?.toDoubleOrNull()?.let { Math.round(it).toInt() }
        // American football live situation (present only while a game is in progress).
        val situation = comp.obj("situation") ?: root.obj("situation")
        val ballTeamId = situation?.str("possession")
        val ball = ballTeamId?.let { tid -> listOf(fixture.home, fixture.away).firstOrNull { it.id.endsWith(":t$tid") }?.name }
        fun side(teamId: String?): TeamSide? = when {
            teamId == null -> null
            fixture.home.id.endsWith(":t$teamId") -> TeamSide.HOME
            fixture.away.id.endsWith(":t$teamId") -> TeamSide.AWAY
            else -> null
        }
        val plays = root.arr("plays")
        return FixtureDetail(
            fixture = fixture,
            stats = stats.filterNot { it.name.equals("Possession", true) },
            possessionHome = possession,
            downAndDistance = situation?.str("downDistanceText") ?: situation?.str("shortDownDistanceText"),
            ballPossession = ball,
            events = events(root, league.sport, ::side),
            leaders = root.arr("leaders").flatMap { t ->
                val s = side(t.obj("team")?.str("id")) ?: return@flatMap emptyList()
                t.arr("leaders").take(5).mapNotNull { cat ->
                    val top = cat.arr("leaders").firstOrNull() ?: return@mapNotNull null
                    GameLeader(s, cat.str("displayName") ?: cat.str("name") ?: return@mapNotNull null, top.obj("athlete")?.str("displayName") ?: return@mapNotNull null, top.str("displayValue") ?: "")
                }
            },
            winProbabilityHome = root.arr("winprobability").mapNotNull { it.str("homeWinPercentage")?.toFloatOrNull() }.let { downsample(it, 120) },
            lastPlay = (situation?.obj("lastPlay")?.str("text") ?: plays.lastOrNull()?.str("text")).takeIf { fixture.status.isLive },
            odds = root.arr("pickcenter").firstOrNull()?.let { o ->
                val details = o.str("details") ?: return@let null
                listOfNotNull(details, o.str("overUnder")?.let { "O/U $it" }).metaLine() + (o.obj("provider")?.str("name")?.let { " ($it)" } ?: "")
            },
            headToHead = root.arr("seasonseries").firstOrNull()?.str("summary")?.takeIf { it.isNotBlank() },
            form = root.arr("lastFiveGames").mapNotNull { t ->
                val tid = t.obj("team")?.str("id")
                val s = side(tid) ?: return@mapNotNull null
                s to t.arr("events").mapNotNull { e -> e.str("gameResult") ?: result(tid, e) }.reversed()
            }.toMap(),
            attendance = root.obj("gameInfo")?.int("attendance")?.takeIf { it > 0 },
            baseball = if (league.sport == Sport.BASEBALL || path.startsWith("baseball/")) runCatching { EspnBaseball.situation(root, ::side) }.getOrNull() else null,
            football = if (path.startsWith("football/")) runCatching { EspnFanData.football(root, ::side) }.getOrNull() else null,
            basketball = if (path.startsWith("basketball/")) runCatching { EspnFanData.basketball(root, ::side) }.getOrNull() else null,
            hockey = if (path.startsWith("hockey/")) runCatching { EspnFanData.hockey(root, ::side) }.getOrNull() else null,
            players = when {
                league.sport == Sport.BASEBALL || path.startsWith("baseball/") -> runCatching { EspnBaseball.players(root, ::side) }.getOrDefault(emptyList())
                path.startsWith("football/") -> runCatching { EspnFanData.players(root, Sport.AMERICAN_FOOTBALL, ::side) }.getOrDefault(emptyList())
                path.startsWith("basketball/") -> runCatching { EspnFanData.players(root, Sport.BASKETBALL, ::side) }.getOrDefault(emptyList())
                path.startsWith("hockey/") -> runCatching { EspnFanData.players(root, Sport.ICE_HOCKEY, ::side) }.getOrDefault(emptyList())
                else -> emptyList()
            },
        )
    }

    private fun events(root: JsonObject, sport: Sport, side: (String?) -> TeamSide?): List<MatchEvent> {
        fun ev(e: JsonObject, kind: EventKind) = MatchEvent(
            clock = e.obj("clock")?.str("displayValue").orEmpty(),
            period = e.obj("period")?.int("number"),
            kind = kind,
            text = e.str("text") ?: e.str("shortText").orEmpty(),
            side = side(e.obj("team")?.str("id")),
            player = e.arr("participants").firstOrNull()?.obj("athlete")?.str("displayName"),
            wallclockMillis = e.str("wallclock")?.let { parseDate(it) },
            homeScore = e.int("homeScore"),
            awayScore = e.int("awayScore"),
        )
        val key = root.arr("keyEvents")
        if (key.isNotEmpty()) return key.mapNotNull { e ->
            val t = (e.obj("type")?.str("type") ?: e.obj("type")?.str("text") ?: "").lowercase()
            val kind = when {
                "own" in t && "goal" in t -> EventKind.OWN_GOAL
                "penalty" in t && "scored" in t -> EventKind.PENALTY_GOAL
                "goal" in t -> EventKind.GOAL
                "yellow" in t -> EventKind.YELLOW_CARD
                "red" in t -> EventKind.RED_CARD
                "substitution" in t -> EventKind.SUBSTITUTION
                "half" in t || "kickoff" in t || "end-regular" in t -> EventKind.PERIOD
                else -> return@mapNotNull null
            }
            ev(e, kind)
        }
        val scoring = root.arr("scoringPlays")
        if (scoring.isNotEmpty()) return scoring.map { ev(it, EventKind.SCORE) }
        val plays = root.arr("plays")
        return when (sport) {
            Sport.BASKETBALL -> plays.takeLast(8).map { ev(it, EventKind.PLAY) }
            else -> plays.mapNotNull { p ->
                val type = p.obj("type")?.str("text").orEmpty()
                when {
                    p.str("scoringPlay") == "true" -> ev(p, EventKind.GOAL)
                    type.lowercase() in PENALTIES -> ev(p, EventKind.PENALTY)
                    else -> null
                }
            }
        }
    }

    private fun result(teamId: String?, e: JsonObject): String? {
        val home = e.str("homeTeamId") ?: return null
        val hs = e.str("homeTeamScore")?.toIntOrNull() ?: return null
        val aws = e.str("awayTeamScore")?.toIntOrNull() ?: return null
        val mine = if (teamId == home) hs else aws
        val theirs = if (teamId == home) aws else hs
        return when { mine > theirs -> "W"; mine < theirs -> "L"; else -> "D" }
    }

    private fun downsample(values: List<Float>, max: Int): List<Float> =
        if (values.size <= max) values else List(max) { i -> values[(i.toLong() * (values.size - 1) / (max - 1)).toInt()] }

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
            homeLine = line(home, started),
            awayLine = line(away, started),
            statusDetail = type?.str("detail")?.takeIf { it.isNotBlank() },
            lastPlay = comp.obj("situation")?.obj("lastPlay")?.str("text")?.takeIf { st.isLive && it.isNotBlank() },
        )
    }

    /** Points per period (once started), the overall record, and the poll ranking (ESPN writes 99 for unranked). */
    private fun line(c: JsonObject, started: Boolean): TeamLine? {
        val periods = if (started) c.arr("linescores").mapNotNull { it.str("value")?.toDoubleOrNull()?.toInt() } else emptyList()
        val records = c.arr("records")
        val record = (records.firstOrNull { it.str("type") == "total" } ?: records.firstOrNull())?.str("summary")?.takeIf { it.isNotBlank() }
        val rank = c.obj("curatedRank")?.int("current")?.takeIf { it in 1..50 }
        return TeamLine(periods, record, rank).takeIf { periods.isNotEmpty() || record != null || rank != null }
    }

    private fun broadcasts(comp: JsonObject): List<Broadcast> {
        val geo = comp.arr("geoBroadcasts").mapNotNull { g -> g.obj("media")?.str("shortName")?.let { Broadcast(it, g.str("region")) } }
        // The scoreboard lists {"names": [...]}; the match summary lists {"media": {"shortName": ...}, "region": ...}.
        val plain = comp.arr("broadcasts").flatMap { b ->
            val names = (b["names"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.map { Broadcast(it, null) }
            names + listOfNotNull(b.obj("media")?.str("shortName")?.let { Broadcast(it, b.str("region")) })
        }
        return (geo + plain).distinctBy { it.name.lowercase() }
    }

    private fun team(l: EspnLeague, t: JsonObject): Team? = Team(
        id = "ESPN:${l.path}:t${t.str("id") ?: return null}",
        name = t.str("displayName") ?: return null,
        shortName = t.str("shortDisplayName"),
        alternates = listOfNotNull(t.str("abbreviation"), t.str("shortDisplayName"), t.str("name")?.takeIf { it.length > 3 }, t.str("location")?.takeIf { it != t.str("displayName") }).distinct(),
        badgeUrl = t.str("logo") ?: t.arr("logos").firstOrNull()?.str("href"),
        color = hexColor(t.str("color")),
        alternateColor = hexColor(t.str("alternateColor")),
    )

    companion object {
        private val YMD = DateTimeFormatter.BASIC_ISO_DATE
        private val PENALTIES = setOf("tripping", "slashing", "hooking", "holding", "interference", "roughing", "cross checking", "high sticking", "high-sticking", "boarding", "charging", "delay of game", "too many men on the ice", "unsportsmanlike conduct", "fighting", "elbowing", "kneeing", "penalty shot")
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
            // The name used in Brazil, so its first division is never taken for Italy's Serie A in a guide.
            EspnLeague("soccer/bra.1", "Brasileirão", Sport.SOCCER),
            EspnLeague("soccer/bra.2", "Brasileirão Série B", Sport.SOCCER),
            EspnLeague("soccer/bra.copa_do_brazil", "Copa do Brasil", Sport.SOCCER),
        )
    }
}
