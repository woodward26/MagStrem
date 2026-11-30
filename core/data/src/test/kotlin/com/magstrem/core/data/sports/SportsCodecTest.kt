package com.magstrem.core.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamLine
import org.junit.Test

class SportsCodecTest {
    @Test fun `cached fixtures keep their scoreboard lines, state and last play`() {
        val f = Fixture(
            "ESPN:football/college-football:1", Sport.AMERICAN_FOOTBALL, League("ESPN:football/college-football", "NCAAF"),
            Team("h", "Miami Hurricanes"), Team("a", "Boston College Eagles"), 1_000L, MatchStatus.HALFTIME, homeScore = 28, awayScore = 3,
            homeLine = TeamLine(listOf(7, 21), "10-1", 7), awayLine = TeamLine(listOf(3, 0), "5-6", null),
            statusDetail = "Halftime", lastPlay = "End of Half.",
        )
        assertThat(SportsCodec.decodeFixtures(SportsCodec.encodeFixtures(listOf(f)))).containsExactly(f)
        // Fixtures cached before these fields existed still read.
        val old = SportsCodec.decodeFixtures(SportsCodec.encodeFixtures(listOf(f.copy(homeLine = null, awayLine = null, statusDetail = null, lastPlay = null))))
        assertThat(old.single().homeLine).isNull()
    }
}
