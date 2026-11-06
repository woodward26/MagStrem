package com.magstrem.core.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import org.junit.Test

class ScoreDiffTest {
    private fun f(id: String, h: Int?, a: Int?, status: MatchStatus, clock: String? = null, home: String = "Arsenal") =
        Fixture(id, Sport.SOCCER, League("l", "PL"), Team("h", home), Team("a", "Chelsea"), 0, status, clock, h, a)

    private val fav: (Fixture) -> Boolean = { it.home.name == "Arsenal" }

    @Test fun `goals, kick-off and full time for favourites only`() {
        val prev = mapOf("1" to f("1", 0, 0, MatchStatus.LIVE), "2" to f("2", null, null, MatchStatus.SCHEDULED), "3" to f("3", 1, 1, MatchStatus.LIVE), "4" to f("4", 0, 0, MatchStatus.LIVE, home = "Spurs"))
        val now = listOf(
            f("1", 1, 0, MatchStatus.LIVE, "63'"),
            f("2", 0, 0, MatchStatus.LIVE),
            f("3", 1, 1, MatchStatus.FINISHED),
            f("4", 1, 0, MatchStatus.LIVE, home = "Spurs"), // not a favourite
            f("5", 2, 0, MatchStatus.LIVE),                 // first sighting: silent
        )
        assertThat(ScoreDiff.alerts(prev, now, fav).map { it.message }).containsExactly(
            "GOAL Arsenal! Arsenal 1–0 Chelsea (63')",
            "Kick-off: Arsenal vs Chelsea",
            "Full time: Arsenal 1–1 Chelsea",
        ).inOrder()
    }

    @Test fun `away goal is attributed to the away side`() {
        val alerts = ScoreDiff.alerts(mapOf("1" to f("1", 1, 0, MatchStatus.LIVE)), listOf(f("1", 1, 1, MatchStatus.LIVE)), fav)
        assertThat(alerts.single().message).startsWith("GOAL Chelsea!")
    }
}
