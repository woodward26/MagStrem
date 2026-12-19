package com.magstrem.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.HockeyShotKind
import com.magstrem.core.model.Sport
import com.magstrem.core.model.TeamSide
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.util.zip.GZIPInputStream

/**
 * American football, basketball and ice hockey from ESPN game summaries recorded on 2026-11-08: NYJ at KC (final),
 * LAL at DET (4th quarter, in progress) and TB at WPG (3rd period, in progress). Expected values were read from the
 * JSON independently (Python), not from the parser.
 */
class EspnFanDataTest {
    private fun load(name: String): JsonObject = Json.parseToJsonElement(
        GZIPInputStream(javaClass.getResourceAsStream("/espn/live-2026-11-08/$name")!!).bufferedReader().use { it.readText() },
    ).jsonObject

    private fun sides(home: String, away: String): (String?) -> TeamSide? = { id -> when (id) { home -> TeamSide.HOME; away -> TeamSide.AWAY; else -> null } }

    @Test fun `basketball - field-goal attempts with spots, free throws left out, shooters by name`() {
        val root = load("sum_basketball_nba.json.gz")
        val side = sides("8", "13")
        val b = EspnFanData.basketball(root, side)!!
        assertThat(b.period).isEqualTo(4)
        assertThat(b.clock).isEqualTo("4:48")
        assertThat(b.shots).hasSize(159) // 33 free throws in the feed are not on the chart
        assertThat(b.shots.count { it.made }).isEqualTo(72)
        assertThat(b.shots.count { it.points == 3 }).isEqualTo(65)
        assertThat(b.shots.count { it.side == TeamSide.HOME }).isEqualTo(81)
        assertThat(b.shots.count { it.side == TeamSide.HOME && it.made }).isEqualTo(34)
        assertThat(b.shots.count { it.side == TeamSide.AWAY && it.made }).isEqualTo(38)
        val first = b.shots.first()
        assertThat(listOf(first.x, first.y)).containsExactly(21f, 10f).inOrder()
        assertThat(first.made).isFalse()
        assertThat(first.shooter).isEqualTo("Cade Cunningham") // the play names only an id; the box score names him
        assertThat(b.shots.all { it.x in -2f..52f && it.y in -6f..48f }).isTrue()

        val players = EspnFanData.players(root, Sport.BASKETBALL, side)
        assertThat(players).hasSize(19) // everyone who played
        assertThat(players.first().name).isEqualTo("Austin Reaves")
        assertThat(players.first().side).isEqualTo(TeamSide.AWAY)
        assertThat(players.first().line).isEqualTo("PTS 34\u2003REB 5\u2003AST 3\u2003FG 13-25")
    }

    @Test fun `hockey - every shot attempt turned toward the right-hand goal, strength and goalies`() {
        val root = load("sum_hockey_nhl.json.gz")
        val side = sides("28", "20")
        val h = EspnFanData.hockey(root, side)!!
        assertThat(h.period).isEqualTo(3)
        assertThat(h.clock).isEqualTo("9:11")
        assertThat(h.strength).isEqualTo("Power Play")
        assertThat(h.shots).hasSize(81)
        assertThat(h.shots.count { it.kind == HockeyShotKind.GOAL }).isEqualTo(3)
        assertThat(h.shots.count { it.side == TeamSide.HOME }).isEqualTo(51)
        assertThat(h.shots.count { it.side == TeamSide.AWAY && it.kind == HockeyShotKind.BLOCKED }).isEqualTo(4)
        assertThat(h.onGoal(TeamSide.HOME)).isEqualTo(22)
        assertThat(h.onGoal(TeamSide.AWAY)).isEqualTo(15) // the home goalie's 15 shots against
        assertThat(h.shots.all { it.x >= 0f }).isTrue()
        assertThat(h.shots.first { it.kind == HockeyShotKind.GOAL }.shooter).isEqualTo("Cole Perfetti")

        val players = EspnFanData.players(root, Sport.ICE_HOCKEY, side)
        val vasilevskiy = players.first { it.name == "Andrei Vasilevskiy" }
        assertThat(vasilevskiy.pitcher).isTrue() // the goalie flag
        assertThat(vasilevskiy.line).isEqualTo("SV 18/21\u2003SV% .857\u2003TOI 48:10")
        assertThat(players.first().line).startsWith("G ")
    }

    @Test fun `football - the last drive from its snaps, earlier drives' results, passers first`() {
        val root = load("sum_football_nfl.json.gz")
        val side = sides("12", "20")
        val f = EspnFanData.football(root, side)!!
        assertThat(f.quarter).isEqualTo(4)
        val d = f.drive!!
        assertThat(d.side).isEqualTo(TeamSide.HOME)
        assertThat(d.result).isEqualTo("End of Game")
        assertThat(d.description).isEqualTo("4 plays, 18 yards, 2:03")
        assertThat(d.plays).hasSize(4) // the two-minute warning and the end of the game are not snaps
        assertThat(d.startOn).isEqualTo(37) // KC 37
        assertThat(d.plays.map { it.endOn }).containsExactly(43, 43, 56, 55).inOrder()
        assertThat(f.ballOn).isEqualTo(55)
        // The game is over: no down to show, nobody has the ball.
        assertThat(f.down).isNull()
        assertThat(f.possession).isNull()
        assertThat(f.drives).hasSize(23)
        assertThat(f.drives.first().side).isEqualTo(TeamSide.AWAY)
        assertThat(f.drives.first().result).isEqualTo("Field Goal")
        assertThat(f.drives.count { it.result == "Touchdown" }).isEqualTo(5)

        val players = EspnFanData.players(root, Sport.AMERICAN_FOOTBALL, side)
        assertThat(players.first().name).isEqualTo("Patrick Mahomes")
        assertThat(players.first().line).startsWith("C/ATT 23/31\u2003242 YDS\u20032 TD")
        assertThat(players.first { it.name == "Kenneth Walker III" }.line).contains("CAR 18\u2003102 YDS\u20031 TD")
    }

    @Test fun `a drive in progress - a kickoff's return is where it starts, not where the kick was taken`() {
        val root = load("sum_football_nfl.json.gz")
        val drives = root["drives"]!!.jsonObject
        val first = (drives["previous"] as kotlinx.serialization.json.JsonArray).first()
        // Make the opening drive the current one, the way a live game reports it.
        val live = JsonObject(root + ("drives" to JsonObject(mapOf("current" to first))))
        val f = EspnFanData.football(live, sides("12", "20"))!!
        assertThat(f.drive!!.side).isEqualTo(TeamSide.AWAY)
        assertThat(f.drive!!.startOn).isEqualTo(31) // NYJ 31 after the return
        assertThat(f.drive!!.result).isNull()
        assertThat(f.possession).isEqualTo(TeamSide.AWAY)
        assertThat(f.drive!!.plays.last().scoring).isTrue() // the field goal
    }
}
