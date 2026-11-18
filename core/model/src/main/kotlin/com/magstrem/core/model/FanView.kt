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
    val lastPlay: String? = null,
    /** Top performers per category (all sports), for the players list when no box score is published. */
    val leaders: List<GameLeader> = emptyList(),
    val updatedAt: Long = 0L,
)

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
