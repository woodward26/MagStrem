package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import org.junit.Test

class SportsMatcherTest {
    private val now = 1_800_000_000_000L
    private val mlb = League("MLB", "MLB")
    private fun game(id: String, home: String, away: String, status: MatchStatus = MatchStatus.LIVE, start: Long = now - 3_600_000) =
        Fixture(id, Sport.BASEBALL, mlb, Team("h$id", home), Team("a$id", away), start, status)

    private val nyyBos = game("ESPN:baseball/mlb:1", "New York Yankees", "Boston Red Sox")
    private val ladTor = game("ESPN:baseball/mlb:2", "Toronto Blue Jays", "Los Angeles Dodgers")
    private val chw = game("ESPN:baseball/mlb:3", "Chicago White Sox", "Detroit Tigers")
    private val schedule = listOf(nyyBos, ladTor, chw)

    @Test fun `team names are pulled out of common guide titles`() {
        assertThat(SportsMatcher.teamsIn("Yankees vs Red Sox")).isEqualTo("Yankees" to "Red Sox")
        assertThat(SportsMatcher.teamsIn("MLB Baseball: Boston Red Sox at New York Yankees")).isEqualTo("Boston Red Sox" to "New York Yankees")
        assertThat(SportsMatcher.teamsIn("NBA: Lakers @ Pistons (Live)")).isEqualTo("Lakers" to "Pistons")
        assertThat(SportsMatcher.teamsIn("Dodgers v. Blue Jays - World Series, Game 7")).isEqualTo("Dodgers" to "Blue Jays - World Series")
        assertThat(SportsMatcher.teamsIn("Live: Tigers vs White Sox")).isEqualTo("Tigers" to "White Sox")
        // Not a game.
        assertThat(SportsMatcher.teamsIn("Yankees Magazine")).isNull()
        assertThat(SportsMatcher.teamsIn("The Late Show")).isNull()
    }

    @Test fun `a guide title matches its game by full names, nicknames and in either order`() {
        assertThat(SportsMatcher.match("Yankees vs Red Sox", null, schedule, now)).isEqualTo(nyyBos)
        assertThat(SportsMatcher.match("MLB Baseball: Boston Red Sox at New York Yankees", null, schedule, now)).isEqualTo(nyyBos)
        assertThat(SportsMatcher.match("Blue Jays v Dodgers", null, schedule, now)).isEqualTo(ladTor)
        // "White Sox" must not be mistaken for the Red Sox (the nickname is two words).
        assertThat(SportsMatcher.match("Tigers vs White Sox", null, schedule, now)).isEqualTo(chw)
        // The title says nothing; the description names the game.
        assertThat(SportsMatcher.match("MLB Baseball", "Los Angeles Dodgers at Toronto Blue Jays. Game 7 from Rogers Centre.", schedule, now)).isEqualTo(ladTor)
    }

    @Test fun `one team is not enough, and a game not on the schedule gives nothing`() {
        assertThat(SportsMatcher.match("Yankees vs Orioles", null, schedule, now)).isNull()
        assertThat(SportsMatcher.match("Yankees Magazine", "Inside the Yankees clubhouse.", schedule, now)).isNull()
        assertThat(SportsMatcher.match("Red Sox vs Yankees", null, emptyList(), now)).isNull()
    }

    @Test fun `a double-header picks the live game, then the one starting closest`() {
        val first = game("ESPN:baseball/mlb:10", "New York Yankees", "Boston Red Sox", MatchStatus.FINISHED, now - 5 * 3_600_000)
        val second = game("ESPN:baseball/mlb:11", "New York Yankees", "Boston Red Sox", MatchStatus.LIVE, now - 600_000)
        assertThat(SportsMatcher.match("Red Sox at Yankees", null, listOf(first, second), now)).isEqualTo(second)
        val later = second.copy(id = "ESPN:baseball/mlb:12", status = MatchStatus.SCHEDULED, startMillis = now + 6 * 3_600_000)
        assertThat(SportsMatcher.match("Red Sox at Yankees", null, listOf(first.copy(status = MatchStatus.SCHEDULED), later), now)!!.id).isEqualTo("ESPN:baseball/mlb:10")
    }
}
