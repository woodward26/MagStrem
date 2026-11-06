package com.magstrem.core.model

/** Supported data providers; both have public, documented APIs and user-supplied keys. */
enum class SportsProviderId(val label: String) {
    FOOTBALL_DATA("football-data.org"),
    THESPORTSDB("TheSportsDB"),
    /** Undocumented public JSON used by espn.com; may change without notice; terms restrict commercial reuse. */
    ESPN("ESPN (unofficial)"),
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
) {
    val title: String get() = "${home.name} vs ${away.name}"
    val scoreLine: String? get() = if (homeScore != null && awayScore != null) "$homeScore – $awayScore" else null
}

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
)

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
)

data class FavoriteTeam(val provider: SportsProviderId, val teamId: String, val name: String, val badgeUrl: String?)

data class SportsSettings(
    val footballDataKey: Boolean = false,
    val sportsDbKey: Boolean = false,
    /** Preferred feed countries/languages ("uk", "us", "ar"): matching channels are ranked first. */
    val preferredFeeds: List<String> = emptyList(),
    val overlayEnabled: Boolean = true,
    val espnEnabled: Boolean = true,
)

data class ScoreAlert(val fixtureId: String, val title: String, val message: String)
