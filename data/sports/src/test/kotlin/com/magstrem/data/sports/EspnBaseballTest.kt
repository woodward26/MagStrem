package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.BattedResult
import com.magstrem.core.model.FieldGeometry
import com.magstrem.core.model.PitchResult
import com.magstrem.core.model.TeamSide
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.util.zip.GZIPInputStream

/**
 * Baseball from a recorded ESPN summary: 2025 World Series game 7 (event 401809302, LAD at TOR), fetched 2026-11-18
 * and stored with news and articles removed. Expected values were read from the JSON independently.
 */
class EspnBaseballTest {
    private val root: JsonObject = Json.parseToJsonElement(
        GZIPInputStream(javaClass.getResourceAsStream("/espn/mlb/summary-401809302.json.gz")!!).bufferedReader().use { it.readText() },
    ).jsonObject
    private val side: (String?) -> TeamSide? = { id -> when (id) { "14" -> TeamSide.HOME; "19" -> TeamSide.AWAY; else -> null } }

    /** The game as it stood after play [last] (the feed up to that moment). */
    private fun upTo(last: Int): JsonObject {
        val plays = root["plays"] as JsonArray
        return JsonObject(root + ("plays" to JsonArray(plays.take(last + 1))))
    }

    @Test fun `the last at-bat - count, outs, runners and the matchup by name`() {
        val s = EspnBaseball.situation(upTo(552), side)!!
        assertThat(s.inning).isEqualTo(9)
        assertThat(s.top).isFalse()
        assertThat(s.inningLabel).isEqualTo("Bot 9th")
        assertThat(s.battingSide).isEqualTo(TeamSide.HOME)
        assertThat(listOf(s.balls, s.strikes, s.outs)).containsExactly(1, 0, 3).inOrder()
        assertThat(s.onFirst).isNull()
        assertThat(s.onSecond).isEqualTo("Addison Barger")
        assertThat(s.onThird).isEqualTo("Myles Straw")
        assertThat(s.runnersLabel).isEqualTo("Runners: 2nd, 3rd")
        assertThat(s.pitcher!!.name).isEqualTo("Tyler Glasnow")
        assertThat(s.pitcher!!.side).isEqualTo(TeamSide.AWAY)
        assertThat(s.pitcher!!.line).contains("IP")
        assertThat(s.batter!!.name).isEqualTo("Andres Gimenez")
        assertThat(s.batter!!.line).startsWith("H-AB ")
        // The at-bat's pitches: a curve for a ball, then the sinker he lined out on.
        assertThat(s.atBatPitches.map { Triple(it.result, it.mph, it.type) })
            .containsExactly(Triple(PitchResult.BALL, 80, "Curve"), Triple(PitchResult.IN_PLAY, 95, "Sinker")).inOrder()
        assertThat(s.lastPitch!!.label).isEqualTo("95 mph Sinker")
    }

    @Test fun `spray chart - one ball in play per at-bat, results from the play type, sides from the half inning`() {
        val s = EspnBaseball.situation(root, side)!!
        val balls = s.battedBalls
        assertThat(balls).hasSize(44)
        assertThat(balls.count { it.result == BattedResult.HIT }).isEqualTo(12) // 6 doubles, 5 singles, 1 ground-rule double
        assertThat(balls.count { it.result == BattedResult.OUT }).isEqualTo(31)
        assertThat(balls.count { it.result == BattedResult.OTHER }).isEqualTo(1) // reached on error
        assertThat(balls.count { it.side == TeamSide.AWAY }).isEqualTo(19)
        assertThat(balls.first { it.result == BattedResult.OTHER }.description).contains("safe at first on fielding error")
        // Every ball lands in fair or foul territory in front of the plate, within a ballpark's reach.
        balls.forEach { b ->
            assertThat(FieldGeometry.feet(b.x, b.y)).isLessThan(460f)
            assertThat(b.y).isLessThan(FieldGeometry.HOME_Y + 5)
        }
    }

    @Test fun `box score lines for both teams`() {
        val players = EspnBaseball.players(root, side)
        val ohtani = players.first { it.name == "Shohei Ohtani" && !it.pitcher }
        assertThat(ohtani.side).isEqualTo(TeamSide.AWAY)
        assertThat(ohtani.position).isEqualTo("DH")
        assertThat(ohtani.line).startsWith("H-AB ")
        assertThat(ohtani.initials).isEqualTo("SO")
        assertThat(players.filter { it.pitcher }.map { it.side }.toSet()).containsExactly(TeamSide.HOME, TeamSide.AWAY)
        assertThat(players.first { it.pitcher }.line).matches("""[\d.]+ IP\u2003\d+ ER\u2003\d+ H\u2003\d+ K\u2003\d+ BB""")
    }

    @Test fun `no plays, no situation`() {
        assertThat(EspnBaseball.situation(JsonObject(mapOf("plays" to JsonArray(emptyList()))), side)).isNull()
    }
}
