package com.magstrem.data.sports

import com.magstrem.core.model.BaseballSituation
import com.magstrem.core.model.BattedBall
import com.magstrem.core.model.BattedResult
import com.magstrem.core.model.Pitch
import com.magstrem.core.model.PitchResult
import com.magstrem.core.model.PlayerLine
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.TeamSide
import kotlinx.serialization.json.JsonObject
import com.magstrem.core.model.metaLine

/**
 * Baseball from ESPN's game summary: the live situation and the box score, read from the play-by-play (`plays`), the
 * live `situation` block when the game is in progress, and `boxscore.players`. Shapes taken from a recorded game
 * (test resources). Nothing is invented: a value the feed does not carry stays null or empty.
 */
internal object EspnBaseball {
    /** [sideOfTeam]: the game's side for an ESPN team id. */
    fun situation(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): BaseballSituation? {
        val plays = root.arr("plays").ifEmpty { return null }
        val names = athleteNames(root)
        val box = boxLines(root, sideOfTeam)
        val last = plays.last()
        val period = last.obj("period")
        val inning = period?.int("number") ?: return null
        val top = period.str("type")?.equals("Top", ignoreCase = true) ?: true
        val live = root.obj("situation") ?: root.obj("header")?.arr("competitions")?.firstOrNull()?.obj("situation")

        fun participant(p: JsonObject, type: String) = p.arr("participants").firstOrNull { it.str("type") == type }?.obj("athlete")?.str("id")
        fun liveId(key: String) = live?.obj(key)?.obj("athlete")?.str("id") ?: live?.obj(key)?.str("playerId")
        val pitcherId = liveId("pitcher") ?: participant(last, "pitcher")
        val batterId = liveId("batter") ?: participant(last, "batter")
        // Runners: the live block when there is one, else the bases as they stood at the last play.
        fun runner(base: String): String? {
            if (live != null) {
                val v = live[base] ?: return null
                val id = (v as? JsonObject)?.obj("athlete")?.str("id") ?: (v as? JsonObject)?.str("playerId")
                if (id != null) return names[id] ?: "Runner"
                return if (live.str(base) == "true") "Runner" else null
            }
            return participant(last, base)?.let { names[it] ?: "Runner" }
        }
        val count = last.obj("resultCount")
        val atBat = last.str("atBatId")
        val pitches = plays.filter { it.str("atBatId") == atBat && it.obj("pitchCoordinate") != null }.map(::pitch)
        val lastPitch = plays.lastOrNull { it.obj("pitchCoordinate") != null || it.obj("pitchType") != null }?.let(::pitch)
        return BaseballSituation(
            inning = inning,
            top = top,
            balls = live?.int("balls") ?: count?.int("balls") ?: 0,
            strikes = live?.int("strikes") ?: count?.int("strikes") ?: 0,
            outs = live?.int("outs") ?: last.int("outs") ?: 0,
            onFirst = runner("onFirst"),
            onSecond = runner("onSecond"),
            onThird = runner("onThird"),
            pitcher = pitcherId?.let { id -> names[id]?.let { PlayerLine(it, box[id]?.side, box[id]?.pitching ?: "") } },
            batter = batterId?.let { id -> names[id]?.let { PlayerLine(it, box[id]?.side, box[id]?.batting ?: "") } },
            battedBalls = battedBalls(plays, names, sideOfTeam),
            atBatPitches = pitches,
            lastPitch = lastPitch,
        )
    }

    /** Box-score lines: batters (H-AB, K, HR, RBI) and pitchers (IP, ER, H, K, BB), both teams, batting order first. */
    fun players(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): List<PlayerStat> =
        root.obj("boxscore")?.arr("players").orEmpty().flatMap { team ->
            val side = sideOfTeam(team.obj("team")?.str("id")) ?: return@flatMap emptyList()
            team.arr("statistics").flatMap { group ->
                val labels = group.strings("labels").ifEmpty { group.strings("names") }
                val pitching = group.str("type") == "pitching"
                group.arr("athletes").mapNotNull { a ->
                    val name = a.obj("athlete")?.str("displayName") ?: return@mapNotNull null
                    val stats = a.strings("stats")
                    if (stats.isEmpty()) return@mapNotNull null
                    val v = labels.zip(stats).toMap()
                    PlayerStat(
                        name, side, a.obj("position")?.str("abbreviation") ?: a.obj("athlete")?.obj("position")?.str("abbreviation"),
                        if (pitching) pitchingLine(v) else battingLine(v), pitcher = pitching,
                    )
                }
            }
        }

    private fun battingLine(v: Map<String, String>) = listOfNotNull(
        v["H-AB"]?.let { "H-AB $it" }, v["HR"]?.takeIf { it != "0" }?.let { "HR $it" }, v["RBI"]?.takeIf { it != "0" }?.let { "RBI $it" },
        v["BB"]?.takeIf { it != "0" }?.let { "BB $it" }, v["K"]?.let { "K $it" },
    ).metaLine()

    private fun pitchingLine(v: Map<String, String>) = listOfNotNull(
        v["IP"]?.let { "$it IP" }, v["ER"]?.let { "$it ER" }, v["H"]?.let { "$it H" }, v["K"]?.let { "$it K" }, v["BB"]?.let { "$it BB" },
    ).metaLine()

    private class Box(val side: TeamSide, var batting: String? = null, var pitching: String? = null)

    private fun boxLines(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): Map<String, Box> {
        val out = HashMap<String, Box>()
        root.obj("boxscore")?.arr("players").orEmpty().forEach { team ->
            val side = sideOfTeam(team.obj("team")?.str("id")) ?: return@forEach
            team.arr("statistics").forEach { group ->
                val labels = group.strings("labels").ifEmpty { group.strings("names") }
                val pitching = group.str("type") == "pitching"
                group.arr("athletes").forEach { a ->
                    val id = a.obj("athlete")?.str("id") ?: return@forEach
                    val stats = a.strings("stats").takeIf { it.isNotEmpty() } ?: return@forEach
                    val v = labels.zip(stats).toMap()
                    val b = out.getOrPut(id) { Box(side) }
                    if (pitching) b.pitching = pitchingLine(v) else b.batting = battingLine(v)
                }
            }
        }
        return out
    }

    /** Every athlete id the summary names (box score and rosters), to their display name. */
    private fun athleteNames(root: JsonObject): Map<String, String> {
        val out = HashMap<String, String>()
        fun add(a: JsonObject?) {
            val id = a?.str("id") ?: return
            (a.str("displayName") ?: a.str("fullName") ?: a.str("shortName"))?.let { out.putIfAbsent(id, it) }
        }
        root.obj("boxscore")?.arr("players").orEmpty().forEach { t -> t.arr("statistics").forEach { g -> g.arr("athletes").forEach { add(it.obj("athlete")) } } }
        root.arr("rosters").forEach { t -> t.arr("roster").forEach { add(it.obj("athlete")) } }
        return out
    }

    private fun pitch(p: JsonObject): Pitch {
        val t = p.obj("type")?.str("type").orEmpty()
        val result = when {
            p.obj("hitCoordinate") != null && t != "foul-ball" -> PitchResult.IN_PLAY
            t.startsWith("ball") || t == "intentional-ball" || t == "hit-by-pitch" || t == "pitchout" -> PitchResult.BALL
            t == "foul-ball" -> PitchResult.FOUL
            else -> PitchResult.STRIKE
        }
        val c = p.obj("pitchCoordinate")
        return Pitch(
            number = p.int("atBatPitchNumber") ?: 0, x = c?.int("x")?.toFloat(), y = c?.int("y")?.toFloat(),
            type = p.obj("pitchType")?.str("text"), mph = p.int("pitchVelocity")?.takeIf { it > 0 }, result = result,
        )
    }

    private val HITS = setOf("single", "double", "triple", "ground-rule-double", "inside-the-park-home-run")

    /**
     * One ball in play per at-bat: the pitch that was put in play (not fouls), its result taken from the play type.
     * The published text of the at-bat's result describes it.
     */
    private fun battedBalls(plays: List<JsonObject>, names: Map<String, String>, sideOfTeam: (String?) -> TeamSide?): List<BattedBall> {
        val results = plays.filter { it.obj("type")?.str("type") == "play-result" }.associateBy { it.str("atBatId") }
        return plays.asSequence()
            .filter { p ->
                val t = p.obj("type")?.str("type").orEmpty()
                p.obj("hitCoordinate") != null && t != "foul-ball" && t != "play-result" && t != "end-batterpitcher" && !t.startsWith("strike") && !t.startsWith("ball")
            }
            .distinctBy { it.str("atBatId") }
            .mapNotNull { p ->
                val c = p.obj("hitCoordinate") ?: return@mapNotNull null
                val t = p.obj("type")?.str("type").orEmpty()
                val result = when {
                    t == "home-run" -> BattedResult.HOME_RUN
                    t in HITS -> BattedResult.HIT
                    "out" in t || "double-play" in t || "triple-play" in t || "sacrifice" in t -> BattedResult.OUT
                    else -> BattedResult.OTHER
                }
                val half = p.obj("period")?.str("type")
                val side = if (half.equals("Top", ignoreCase = true)) TeamSide.AWAY else if (half != null) TeamSide.HOME else sideOfTeam(p.obj("team")?.str("id")) ?: return@mapNotNull null
                val batterId = p.arr("participants").firstOrNull { it.str("type") == "batter" }?.obj("athlete")?.str("id")
                val text = results[p.str("atBatId")]?.str("text") ?: p.obj("type")?.str("text") ?: ""
                BattedBall(c.int("x")?.toFloat() ?: return@mapNotNull null, c.int("y")?.toFloat() ?: return@mapNotNull null, result, side, batterId?.let { names[it] }, text, p.str("trajectory"))
            }.toList()
    }

    private fun JsonObject.strings(k: String): List<String> =
        (this[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: emptyList()
}
