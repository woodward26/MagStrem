package com.magstrem.core.model

/**
 * Everything the Fan View panel shows about one live game, as one immutable snapshot. Each refresh produces a new
 * one; the panel reads it inside its own composables only, so the video beside it is never recomposed by a pitch.
 */
data class LiveGameState(
    val fixture: Fixture,
    /** Home team's latest win probability, 0..1, when the source publishes one. */
    val winProbabilityHome: Float? = null,
    /** Baseball only: count, runners, the matchup, batted balls and pitches. */
    val baseball: BaseballSituation? = null,
    /** American football: down, distance, ball position and the drive. */
    val football: FootballSituation? = null,
    /** Basketball: period, clock and the shot chart. */
    val basketball: BasketballSituation? = null,
    /** Ice hockey: period, strength and the shot map. */
    val hockey: HockeySituation? = null,
    val lastPlay: String? = null,
    /** Top performers per category (all sports), for the players list when no box score is published. */
    val leaders: List<GameLeader> = emptyList(),
    val updatedAt: Long = 0L,
    /** Team colours as "#rrggbb" from the source (null when not published or not a valid colour). */
    val homeColorHex: String? = null,
    val awayColorHex: String? = null,
    /** Second colours, used when the first is unreadable on the panel or too close to the other team's. */
    val homeAltColorHex: String? = null,
    val awayAltColorHex: String? = null,
    /** Team logos (the source's own, else TheSportsDB's badge); null draws the monogram in the team's colour. */
    val homeLogoUrl: String? = null,
    val awayLogoUrl: String? = null,
)

/**
 * What Fan View's data source says about a game: its latest [Live] state, or that live stats cannot be shown right now
 * ([Unavailable]): the source cannot be reached, or its answer no longer has the shape the app reads.
 */
sealed interface LiveGameFeed {
    data class Live(val state: LiveGameState) : LiveGameFeed
    data class Unavailable(val reason: UnavailableReason) : LiveGameFeed
}

enum class UnavailableReason {
    /** No answer (network, HTTP 5xx, rate limit) before anything was shown, or several in a row. */
    UNREACHABLE,

    /** An answer that could not be read: malformed JSON, or the source changed its layout. */
    DATA_CHANGED,
}

/** The batting and pitching state of a baseball game, derived from the source's play-by-play. */
data class BaseballSituation(
    val inning: Int,
    /** Top of the inning: the away team bats. */
    val top: Boolean,
    val balls: Int,
    val strikes: Int,
    val outs: Int,
    /** Runner's name on each base, or null when empty. */
    val onFirst: String? = null,
    val onSecond: String? = null,
    val onThird: String? = null,
    val pitcher: PlayerLine? = null,
    val batter: PlayerLine? = null,
    /** Every ball put in play so far (spray chart), oldest first. */
    val battedBalls: List<BattedBall> = emptyList(),
    /** Pitches of the current at-bat, first pitch first. */
    val atBatPitches: List<Pitch> = emptyList(),
    val lastPitch: Pitch? = null,
) {
    val battingSide: TeamSide get() = if (top) TeamSide.AWAY else TeamSide.HOME
    val inningLabel: String get() = (if (top) "Top " else "Bot ") + ordinal(inning)
    val runnersLabel: String get() = listOfNotNull("1st".takeIf { onFirst != null }, "2nd".takeIf { onSecond != null }, "3rd".takeIf { onThird != null })
        .let { if (it.isEmpty()) "Bases empty" else "Runners: " + it.joinToString(", ") }

    companion object {
        fun ordinal(n: Int): String = n.toString() + when {
            n % 100 in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }
    }
}

/** A player in the matchup cards: who, for which team, and today's line as published ("5.2 IP, 1 ER, 6 K"). */
data class PlayerLine(val name: String, val side: TeamSide?, val line: String)

enum class BattedResult { HIT, HOME_RUN, OUT, OTHER }

/**
 * A ball put in play. [x]/[y] are the source's spray-chart coordinates (see [FieldGeometry]); [description] is the
 * play as published ("Judge doubles to left").
 */
data class BattedBall(
    val x: Float,
    val y: Float,
    val result: BattedResult,
    val side: TeamSide,
    val batter: String?,
    val description: String,
    /** G ground ball, L line drive, F fly ball, P pop-up, when published. */
    val trajectory: String? = null,
)

enum class PitchResult { BALL, STRIKE, FOUL, IN_PLAY }

/** One pitch. [x]/[y] are the source's pitch-location coordinates (see [FieldGeometry.STRIKE_ZONE]). */
data class Pitch(
    val number: Int,
    val x: Float?,
    val y: Float?,
    val type: String?,
    val mph: Int?,
    val result: PitchResult,
) {
    val label: String get() = listOfNotNull(mph?.let { "$it mph" }, type).joinToString(" ").ifBlank { result.name.lowercase().replace('_', ' ') }
}

/** A row of the players list: the box-score line for one player in this game. */
data class PlayerStat(
    val name: String,
    val side: TeamSide,
    val position: String?,
    /** The headline numbers: "H-AB 1-3 · K 1" for a batter, "5.2 IP · 1 ER · 6 K" for a pitcher. */
    val line: String,
    val pitcher: Boolean = false,
) {
    val initials: String get() = name.split(' ').filter { it.isNotBlank() }.let { p -> (p.firstOrNull()?.take(1).orEmpty() + (p.drop(1).lastOrNull()?.take(1).orEmpty())).uppercase() }
}

/**
 * The coordinate spaces of baseball play-by-play (ESPN's, the same as MLB Gameday's): a 250 × 250 spray chart with
 * home plate near (125, 200) and about 2.5 ft per unit; pitch locations from the catcher's view, where called strikes
 * land roughly inside [STRIKE_ZONE] (measured on recorded games, not published by the source).
 */
object FieldGeometry {
    const val HOME_X = 125f
    const val HOME_Y = 200f
    const val FEET_PER_UNIT = 2.5f

    /** Approximate strike zone in pitch coordinates: left, top, right, bottom. */
    val STRIKE_ZONE = floatArrayOf(85f, 150f, 145f, 200f)

    /** Distance from home plate in feet. */
    fun feet(x: Float, y: Float): Float = kotlin.math.hypot(x - HOME_X, y - HOME_Y) * FEET_PER_UNIT

    /**
     * Angle from the centre-field line in degrees: negative toward left field, positive toward right field (foul
     * lines at ±45°).
     */
    fun sprayAngle(x: Float, y: Float): Float = Math.toDegrees(kotlin.math.atan2((x - HOME_X).toDouble(), (HOME_Y - y).toDouble())).toFloat()
}

// ---------------- American football ----------------

/**
 * Where the ball is and what the offense needs, from the drive chart. Yards are counted from the offense's own goal
 * line (0) to the opponent's (100), so the drive always runs left to right; [ballOn] = 100 - yards to the end zone.
 */
data class FootballSituation(
    val quarter: Int?,
    val clock: String?,
    /** The team with the ball. */
    val possession: TeamSide?,
    val down: Int?,
    val distance: Int?,
    /** Yards from the offense's own goal line, 0..100. */
    val ballOn: Int?,
    /** "3rd & 7 at KC 35", as published. */
    val downDistanceText: String?,
    /** The drive in progress (or the last one when none is). */
    val drive: Drive?,
    /** Earlier drives of the game, oldest first (results only). */
    val drives: List<DriveSummary> = emptyList(),
) {
    val lineToGain: Int? get() = if (ballOn != null && distance != null) (ballOn + distance).coerceAtMost(100) else null
    val redZone: Boolean get() = (ballOn ?: 0) >= 80
}

data class Drive(
    val side: TeamSide,
    /** "8 plays, 57 yards, 2:55". */
    val description: String,
    /** Where the drive began, yards from the offense's goal line. */
    val startOn: Int?,
    val plays: List<DrivePlay>,
    /** "Touchdown", "Punt"… when it has ended. */
    val result: String? = null,
)

/** One snap of a drive: where the ball ended up (offense's frame), the yards gained, and the play as published. */
data class DrivePlay(val text: String, val type: String?, val endOn: Int?, val yards: Int?, val scoring: Boolean = false)

data class DriveSummary(val side: TeamSide, val result: String, val description: String)

// ---------------- Basketball ----------------

/** The shot chart: every field-goal attempt with its spot (half-court feet, see [CourtGeometry]). Free throws have none. */
data class BasketballSituation(
    val period: Int?,
    val clock: String?,
    val shots: List<Shot>,
)

data class Shot(
    val x: Float,
    val y: Float,
    val made: Boolean,
    /** 2 or 3 (what was attempted). */
    val points: Int,
    val side: TeamSide,
    val shooter: String?,
    val description: String,
)

/**
 * ESPN's basketball shot coordinates: a half court in feet, 50 wide (x 0..50), the rim at (25, 0) and the baseline at
 * about y = -5, the half-court line at y = 42 (measured on recorded games: corner threes land 22–24 ft from the rim).
 */
object CourtGeometry {
    const val RIM_X = 25f
    const val RIM_Y = 0f
    const val BASELINE_Y = -5.25f
    const val HALF_COURT_Y = 41.75f
    const val WIDTH = 50f
    fun feet(x: Float, y: Float): Float = kotlin.math.hypot(x - RIM_X, y - RIM_Y)
}

// ---------------- Ice hockey ----------------

enum class HockeyShotKind { GOAL, ON_GOAL, MISSED, BLOCKED }

/** The shot map: every shot attempt with its spot (rink feet, see [RinkGeometry]), turned so the shooter attacks the right-hand goal. */
data class HockeySituation(
    val period: Int?,
    val clock: String?,
    /** "Power Play", "Shorthanded" for the team on the latest play, null at even strength. */
    val strength: String?,
    val shots: List<HockeyShot>,
) {
    fun onGoal(side: TeamSide) = shots.count { it.side == side && (it.kind == HockeyShotKind.ON_GOAL || it.kind == HockeyShotKind.GOAL) }
}

data class HockeyShot(val x: Float, val y: Float, val kind: HockeyShotKind, val side: TeamSide, val shooter: String?, val description: String)

/** The rink in feet: x -100..100 along the length, y -42.5..42.5 across, goal lines at x = ±89, blue lines at ±25. */
object RinkGeometry {
    const val HALF_LENGTH = 100f
    const val HALF_WIDTH = 42.5f
    const val GOAL_LINE = 89f
    const val BLUE_LINE = 25f
}

