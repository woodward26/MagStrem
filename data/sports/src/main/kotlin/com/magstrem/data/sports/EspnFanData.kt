package com.magstrem.data.sports

import com.magstrem.core.model.BasketballSituation
import com.magstrem.core.model.Drive
import com.magstrem.core.model.DrivePlay
import com.magstrem.core.model.DriveSummary
import com.magstrem.core.model.FootballSituation
import com.magstrem.core.model.HockeyShot
import com.magstrem.core.model.HockeyShotKind
import com.magstrem.core.model.HockeySituation
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.Shot
import com.magstrem.core.model.Sport
import com.magstrem.core.model.TeamSide
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Fan View data for American football, basketball and ice hockey from ESPN's game summary (shapes taken from games
 * recorded live on 2026-11-08, see test resources). Values the feed does not carry stay null or empty.
 */
internal object EspnFanData {
    // ---------------- American football ----------------

    /**
     * Down, distance and ball position, and the drive chart. The live `situation` block gives the down and distance
     * while a game is on; the drive chart (`drives.current`, else the last of `drives.previous`) gives the ball's spot
     * from the end of its latest snap. Positions are in the offense's frame (0 own goal line, 100 the opponent's).
     */
    fun football(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): FootballSituation? {
        val drives = root.obj("drives") ?: return null
        val current = drives.obj("current")
        val previous = drives.arr("previous")
        val driveJson = current ?: previous.lastOrNull() ?: return null
        val side = sideOfTeam(driveJson.obj("team")?.str("id")) ?: return null
        val plays = driveJson.arr("plays").filter { it.obj("type")?.str("abbreviation") !in NOT_SNAPS }
        fun on(o: JsonObject?): Int? = o?.int("yardsToEndzone")?.takeIf { it in 1..99 }?.let { 100 - it }
        val drive = Drive(
            side = side,
            description = driveJson.str("description").orEmpty(),
            startOn = on(plays.firstOrNull()?.obj("start")),
            plays = plays.map { p ->
                DrivePlay(
                    text = p.str("text").orEmpty(), type = p.obj("type")?.str("text"),
                    endOn = on(p.obj("end")) ?: if (p.bool("scoringPlay") == true) 100 else null,
                    yards = p.int("statYardage"), scoring = p.bool("scoringPlay") == true,
                )
            },
            result = driveJson.str("displayResult").takeIf { current == null },
        )
        val live = root.obj("situation") ?: root.obj("header")?.arr("competitions")?.firstOrNull()?.obj("situation")
        val last = plays.lastOrNull()?.obj("end")
        val comp = root.obj("header")?.arr("competitions")?.firstOrNull()
        val status = comp?.obj("status")
        return FootballSituation(
            quarter = status?.int("period") ?: plays.lastOrNull()?.obj("period")?.int("number"),
            clock = status?.str("displayClock"),
            possession = live?.str("possession")?.let { sideOfTeam(it) } ?: side.takeIf { current != null },
            down = live?.int("down")?.takeIf { it in 1..4 } ?: last?.int("down")?.takeIf { it in 1..4 && current != null },
            distance = live?.int("distance") ?: last?.int("distance")?.takeIf { current != null },
            ballOn = live?.int("yardsToEndzone")?.takeIf { it in 1..99 }?.let { 100 - it } ?: on(last),
            downDistanceText = live?.str("downDistanceText") ?: last?.str("downDistanceText")?.takeIf { current != null },
            drive = drive,
            drives = previous.mapNotNull { d ->
                val s = sideOfTeam(d.obj("team")?.str("id")) ?: return@mapNotNull null
                DriveSummary(s, d.str("displayResult") ?: d.str("result") ?: return@mapNotNull null, d.str("description").orEmpty())
            },
        )
    }

    /**
     * Timeouts, warnings and ends of periods do not move the ball, and a kickoff starts in the kicking team's frame:
     * none of them is drawn as a hop of the drive (the kickoff's return is where the first snap starts).
     */
    private val NOT_SNAPS = setOf("TO", "Off TO", "2Min Warn", "EG", "EH", "EP", "END", "K")

    // ---------------- Basketball ----------------

    /** The shot chart: field-goal attempts with a real spot (free throws carry a placeholder spot and are left out). */
    fun basketball(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): BasketballSituation? {
        val plays = root.arr("plays").ifEmpty { return null }
        val names = athleteNames(root)
        val shots = plays.mapNotNull { p ->
            if (p.bool("shootingPlay") != true) return@mapNotNull null
            val attempted = p.int("pointsAttempted") ?: return@mapNotNull null
            if (attempted !in 2..3) return@mapNotNull null
            val c = p.obj("coordinate") ?: return@mapNotNull null
            val x = c.int("x") ?: return@mapNotNull null
            val y = c.int("y") ?: return@mapNotNull null
            if (x !in -2..52 || y !in -6..48) return@mapNotNull null
            val side = sideOfTeam(p.obj("team")?.str("id")) ?: return@mapNotNull null
            val shooter = p.arr("participants").firstOrNull()?.obj("athlete")?.let { a -> a.str("displayName") ?: a.str("id")?.let { names[it] } }
            Shot(x.toFloat(), y.toFloat(), p.bool("scoringPlay") == true, attempted, side, shooter, p.str("text").orEmpty())
        }
        val last = plays.last()
        return BasketballSituation(last.obj("period")?.int("number"), last.obj("clock")?.str("displayValue"), shots)
    }

    // ---------------- Ice hockey ----------------

    /**
     * The shot map: goals, shots on goal, missed and blocked shots with their spots, each turned (x and y mirrored when
     * needed) so the shooter attacks the right-hand goal; teams change ends every period, the map does not.
     */
    fun hockey(root: JsonObject, sideOfTeam: (String?) -> TeamSide?): HockeySituation? {
        val plays = root.arr("plays").ifEmpty { return null }
        val shots = plays.mapNotNull { p ->
            val kind = when (p.obj("type")?.str("abbreviation")) {
                "goal" -> HockeyShotKind.GOAL
                "shot-on-goal" -> HockeyShotKind.ON_GOAL
                "shot-missed" -> HockeyShotKind.MISSED
                "shot-blocked" -> HockeyShotKind.BLOCKED
                else -> return@mapNotNull null
            }
            val c = p.obj("coordinate") ?: return@mapNotNull null
            var x = c.int("x")?.toFloat() ?: return@mapNotNull null
            var y = c.int("y")?.toFloat() ?: return@mapNotNull null
            if (x < 0) { x = -x; y = -y }
            val side = sideOfTeam(p.obj("team")?.str("id")) ?: return@mapNotNull null
            val shooter = p.arr("participants").firstOrNull { it.str("type") == "shooter" || it.str("type") == "scorer" }?.obj("athlete")?.str("displayName")
                ?: p.arr("participants").firstOrNull()?.obj("athlete")?.str("displayName")
            HockeyShot(x, y, kind, side, shooter, p.str("text").orEmpty())
        }
        val last = plays.last()
        val strength = last.obj("strength")?.str("text")?.takeUnless { it.equals("Even Strength", ignoreCase = true) }
        return HockeySituation(last.obj("period")?.int("number"), last.obj("clock")?.str("displayValue"), strength, shots)
    }

    // ---------------- Box scores ----------------

    /**
     * One line per player for the players list. Basketball: points, rebounds, assists, field goals (most points
     * first). Hockey: goals, assists, shots, ice time for skaters, saves for goalies. American football: passing,
     * rushing and receiving, merged per player.
     */
    fun players(root: JsonObject, sport: Sport, sideOfTeam: (String?) -> TeamSide?): List<PlayerStat> {
        data class Row(val id: String, val stat: PlayerStat, val rank: Double)
        val rows = ArrayList<Row>()
        root.obj("boxscore")?.arr("players").orEmpty().forEach { team ->
            val side = sideOfTeam(team.obj("team")?.str("id")) ?: return@forEach
            team.arr("statistics").forEach { group ->
                val labels = group.strings("labels").ifEmpty { group.strings("names") }
                val name = group.str("name")
                group.arr("athletes").forEach a@{ a ->
                    val athlete = a.obj("athlete") ?: return@a
                    val id = athlete.str("id") ?: return@a
                    val display = athlete.str("displayName") ?: return@a
                    val stats = a.strings("stats").takeIf { it.isNotEmpty() } ?: return@a
                    val v = labels.zip(stats).toMap()
                    val pos = athlete.obj("position")?.str("abbreviation") ?: a.obj("position")?.str("abbreviation")
                    val (line, rank) = when (sport) {
                        Sport.BASKETBALL -> {
                            if (v["MIN"].isNullOrBlank() || v["MIN"] == "0") return@a
                            listOfNotNull(v["PTS"]?.let { "PTS $it" }, v["REB"]?.let { "REB $it" }, v["AST"]?.let { "AST $it" }, v["FG"]?.let { "FG $it" }).joinToString(" · ") to (v["PTS"]?.toDoubleOrNull() ?: 0.0)
                        }
                        Sport.ICE_HOCKEY -> if (name == "goalies") {
                            listOfNotNull(v["SV"]?.let { sv -> "SV $sv/${v["SA"] ?: "?"}" }, v["SV%"]?.let { "SV% $it" }, v["TOI"]?.let { "TOI $it" }).joinToString(" · ") to -1.0
                        } else {
                            val g = v["G"]?.toIntOrNull() ?: 0; val asst = v["A"]?.toIntOrNull() ?: 0
                            listOfNotNull("G $g", "A $asst", v["SOG"]?.let { "SOG $it" }, v["TOI"]?.let { "TOI $it" }).joinToString(" · ") to (g * 2.0 + asst + (v["SOG"]?.toDoubleOrNull() ?: 0.0) / 10)
                        }
                        Sport.AMERICAN_FOOTBALL -> when (name) {
                            "passing" -> listOfNotNull(v["C/ATT"]?.let { "C/ATT $it" }, v["YDS"]?.let { "$it YDS" }, v["TD"]?.let { "$it TD" }, v["INT"]?.takeIf { it != "0" }?.let { "$it INT" }).joinToString(" · ") to 300 + (v["YDS"]?.toDoubleOrNull() ?: 0.0)
                            "rushing" -> listOfNotNull(v["CAR"]?.let { "CAR $it" }, v["YDS"]?.let { "$it YDS" }, v["TD"]?.takeIf { it != "0" }?.let { "$it TD" }).joinToString(" · ") to (v["YDS"]?.toDoubleOrNull() ?: 0.0)
                            "receiving" -> listOfNotNull(v["REC"]?.let { "REC $it" }, v["YDS"]?.let { "$it YDS" }, v["TD"]?.takeIf { it != "0" }?.let { "$it TD" }).joinToString(" · ") to (v["YDS"]?.toDoubleOrNull() ?: 0.0)
                            else -> return@a
                        }
                        else -> return@a
                    }
                    if (line.isBlank()) return@a
                    val existing = rows.indexOfFirst { it.id == id }
                    if (existing >= 0) {
                        // A player in two groups (a quarterback who also ran): one row, both lines.
                        if (sport == Sport.AMERICAN_FOOTBALL) {
                            val r = rows[existing]
                            rows[existing] = r.copy(stat = r.stat.copy(line = r.stat.line + " | " + line), rank = maxOf(r.rank, rank))
                        }
                        return@a
                    }
                    rows += Row(id, PlayerStat(display, side, pos, line, pitcher = sport == Sport.ICE_HOCKEY && name == "goalies"), rank)
                }
            }
        }
        return rows.sortedByDescending { it.rank }.map { it.stat }
    }

    private fun athleteNames(root: JsonObject): Map<String, String> {
        val out = HashMap<String, String>()
        root.obj("boxscore")?.arr("players").orEmpty().forEach { t ->
            t.arr("statistics").forEach { g -> g.arr("athletes").forEach { a -> a.obj("athlete")?.let { at -> at.str("id")?.let { id -> at.str("displayName")?.let { out[id] = it } } } } }
        }
        return out
    }

    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
    private fun JsonObject.strings(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()
}
