package com.magstrem.core.model

/** Supported data providers; both have public, documented APIs and user-supplied keys. */
enum class SportsProviderId(val label: String) {
    FOOTBALL_DATA("football-data.org"),
    THESPORTSDB("TheSportsDB"),
    /** Undocumented public JSON used by espn.com; may change without notice; terms restrict commercial reuse. */
    ESPN("ESPN (unofficial)"),
    /** MLB's own feed behind its site and apps: the league's data, undocumented, personal non-commercial use only. */
    MLB_STATS("MLB (league feed)"),
    /** The NHL's own feed behind nhl.com and its app: the league's data, undocumented, personal non-commercial use only. */
    NHL_WEB("NHL (league feed)"),
}

/** A broadcaster the data source lists for a fixture, with its region when known ("us"). */
data class Broadcast(val name: String, val region: String? = null)

enum class Sport(val label: String) {
    SOCCER("Football"), AMERICAN_FOOTBALL("American football"), BASKETBALL("Basketball"), ICE_HOCKEY("Ice hockey"),
    BASEBALL("Baseball"), TENNIS("Tennis"), MOTORSPORT("Motorsport"), RUGBY("Rugby"), CRICKET("Cricket"), OTHER("Other");

    companion object {
        fun parse(raw: String?): Sport = when (raw?.trim()?.lowercase()) {
            "soccer", "football" -> SOCCER
            "american football" -> AMERICAN_FOOTBALL
            "basketball" -> BASKETBALL
            "ice hockey" -> ICE_HOCKEY
            "baseball" -> BASEBALL
            "tennis" -> TENNIS
            "motorsport", "formula 1", "racing" -> MOTORSPORT
            "rugby", "rugby union", "rugby league" -> RUGBY
            "cricket" -> CRICKET
            else -> OTHER
        }
    }
}

enum class MatchStatus { SCHEDULED, LIVE, HALFTIME, FINISHED, POSTPONED, CANCELLED, UNKNOWN;
    val isLive: Boolean get() = this == LIVE || this == HALFTIME
}

data class Team(
    val id: String,
    val name: String,
    val shortName: String? = null,
    /** Other names the provider knows ("Man Utd", "MUFC"): used for channel/EPG matching. */
    val alternates: List<String> = emptyList(),
    val badgeUrl: String? = null,
    val country: String? = null,
    /** The team's colour as "#rrggbb", when the source publishes one (ESPN does). */
    val color: String? = null,
    /** Its second colour ("#rrggbb"), when published. */
    val alternateColor: String? = null,
)

data class League(val id: String, val name: String, val country: String? = null, val badgeUrl: String? = null)

/** A match. [id] is provider-scoped ("FOOTBALL_DATA:12345") so ids never collide across providers. */
data class Fixture(
    val id: String,
    val sport: Sport,
    val league: League,
    val home: Team,
    val away: Team,
    val startMillis: Long,
    val status: MatchStatus,
    /** Clock as the provider publishes it ("63'", "HT", "Q3 4:12"); null when not provided. */
    val clock: String? = null,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val venue: String? = null,
    val round: String? = null,
    val broadcasts: List<Broadcast> = emptyList(),
    /** Score by period, record and ranking of each side, when the source publishes them (ESPN does). */
    val homeLine: TeamLine? = null,
    val awayLine: TeamLine? = null,
    /** The state in words as published ("Halftime", "End of 3rd", "Final/OT"); null when not provided. */
    val statusDetail: String? = null,
    /** The last play as published, while the game is on. */
    val lastPlay: String? = null,
) {
    val title: String get() = "${home.name} vs ${away.name}"
    val scoreLine: String? get() = if (homeScore != null && awayScore != null) "$homeScore – $awayScore" else null
}

/** One side's line on a scoreboard: points per period, season record ("5-6"), poll ranking (null when unranked). */
data class TeamLine(val periods: List<Int> = emptyList(), val record: String? = null, val rank: Int? = null)

data class MatchStat(val name: String, val home: String, val away: String)

/**
 * Extra live data. Every field is optional: a provider that does not publish possession or
 * down & distance leaves it null and the overlay simply does not show it.
 */
data class FixtureDetail(
    val fixture: Fixture,
    val stats: List<MatchStat> = emptyList(),
    val possessionHome: Int? = null,
    val downAndDistance: String? = null,
    /** Team that has the ball (American football), when published. */
    val ballPossession: String? = null,
    /** Goals, cards, substitutions, scoring plays… in match order. */
    val events: List<MatchEvent> = emptyList(),
    /** Top performers per category ("Points", "Passing Yards", "Total Shots"). */
    val leaders: List<GameLeader> = emptyList(),
    /** Home team's win probability after each play, 0..1 (published for some US sports). */
    val winProbabilityHome: List<Float> = emptyList(),
    val lastPlay: String? = null,
    /** Betting line as published with the source, e.g. "DET -8.5 · O/U 216.5 (DraftKings)". */
    val odds: String? = null,
    val headToHead: String? = null,
    /** Recent results per team, oldest first ("W", "D", "L"). */
    val form: Map<TeamSide, List<String>> = emptyMap(),
    val attendance: Int? = null,
    /** Baseball: count, runners, matchup, spray chart and pitches (from the play-by-play), when published. */
    val baseball: BaseballSituation? = null,
    /** American football: down, distance, ball position and drives. */
    val football: FootballSituation? = null,
    /** Basketball: the shot chart. */
    val basketball: BasketballSituation? = null,
    /** Ice hockey: the shot map. */
    val hockey: HockeySituation? = null,
    /** Box-score lines for this game, both teams. */
    val players: List<PlayerStat> = emptyList(),
)

enum class TeamSide { HOME, AWAY }

enum class EventKind { GOAL, OWN_GOAL, PENALTY_GOAL, YELLOW_CARD, RED_CARD, SUBSTITUTION, SCORE, PENALTY, PERIOD, PLAY }

data class MatchEvent(
    /** As published: "61'", "6:47". */
    val clock: String,
    val period: Int?,
    val kind: EventKind,
    val text: String,
    val side: TeamSide?,
    val player: String?,
    /** Real-world time of the event when the provider gives it (used to place markers on a live timeline). */
    val wallclockMillis: Long? = null,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
)

data class GameLeader(val side: TeamSide, val category: String, val player: String, val value: String)

data class StandingRow(
    val position: Int,
    val team: Team,
    val played: Int,
    val won: Int,
    val drawn: Int,
    val lost: Int,
    val goalsFor: Int?,
    val goalsAgainst: Int?,
    val points: Int,
    val form: String? = null,
)

enum class MatchEvidence { STRONG, LIKELY, POSSIBLE }

/** A channel that may be showing a fixture, with the evidence behind the suggestion. */
data class ChannelSuggestion(
    val channelId: Long,
    val channelName: String,
    val channelNumber: Int,
    val logoUrl: String?,
    val confidence: Double,
    val evidence: MatchEvidence,
    /** Human-readable reason, e.g. "Guide: 'Premier League: Arsenal v Chelsea' 20:00". */
    val reason: String,
    /** The channel's own guide shows the game (rather than the sports data naming a broadcaster). */
    val fromGuide: Boolean = false,
)

data class FavoriteTeam(val provider: SportsProviderId, val teamId: String, val name: String, val badgeUrl: String?)

data class SportsSettings(
    val footballDataKey: Boolean = false,
    val sportsDbKey: Boolean = false,
    /** Preferred feed countries/languages ("uk", "us", "ar"): matching channels are ranked first. */
    val preferredFeeds: List<String> = emptyList(),
    val overlayEnabled: Boolean = true,
    val espnEnabled: Boolean = true,
    /** The leagues' own feeds for MLB and the NHL (no key). */
    val leagueFeedsEnabled: Boolean = true,
)

data class ScoreAlert(val fixtureId: String, val title: String, val message: String)

/** Where the score ticker sits: a strip across the bottom or the top, or a shorter box in a bottom corner. */
enum class TickerPosition(val label: String) {
    BOTTOM("Bottom"),
    BOTTOM_LEFT("Bottom left"),
    BOTTOM_RIGHT("Bottom right"),
    TOP("Top");

    val corner: Boolean get() = this == BOTTOM_LEFT || this == BOTTOM_RIGHT
}

/**
 * How solid the ticker's background is. Below solid the picture shows through; 65% is the floor, where every theme's
 * ticker text still reads at 4.5:1 over a white picture (TickerRulesTest).
 */
enum class TickerOpacity(val label: String, val alpha: Float) {
    SOLID("Solid", 1f),
    HIGH("85%", 0.85f),
    MEDIUM("75%", 0.75f),
    LOW("65%", 0.65f),
}

/** The ticker's look and where it shows. [overChannels]: also over a live channel played full screen. */
data class TickerLook(
    val opacity: TickerOpacity = TickerOpacity.SOLID,
    val position: TickerPosition = TickerPosition.BOTTOM,
    val overChannels: Boolean = false,
)

/** What the score ticker can carry; the viewer picks any set of these. [espnPath] is the ESPN league path. */
enum class TickerFeed(val label: String, val espnPath: String?) {
    NFL("NFL", "football/nfl"),
    NBA("NBA", "basketball/nba"),
    NHL("NHL", "hockey/nhl"),
    MLB("MLB", "baseball/mlb"),
    COLLEGE_FOOTBALL("College football", "football/college-football"),
    COLLEGE_BASKETBALL("College basketball", "basketball/mens-college-basketball"),
    WNBA("WNBA", "basketball/wnba"),
    MLS("MLS", "soccer/usa.1"),
    PREMIER_LEAGUE("Premier League", "soccer/eng.1"),
    CHAMPIONS_LEAGUE("Champions League", "soccer/uefa.champions"),
    NEWS("Sports headlines", null),
    ;

    companion object {
        val DEFAULT: Set<TickerFeed> = setOf(NFL, NBA, NHL, MLB, NEWS)
    }
}

/** One entry of the score ticker. Only what the source publishes: no guessed scores or invented headlines. */
sealed interface TickerItem {
    val feed: TickerFeed

    enum class State { LIVE, FINAL, UPCOMING }

    data class Score(
        override val feed: TickerFeed,
        val leagueLogo: String?,
        val away: String,
        val awayScore: String?,
        val home: String,
        val homeScore: String?,
        val state: State,
        /** Clock and period while live ("4:48 - 4th"), "FINAL" / "F/OT" when over; empty when upcoming. */
        val detail: String,
        val startMillis: Long,
    ) : TickerItem

    data class Headline(override val feed: TickerFeed, val leagueLogo: String?, val text: String) : TickerItem
}
