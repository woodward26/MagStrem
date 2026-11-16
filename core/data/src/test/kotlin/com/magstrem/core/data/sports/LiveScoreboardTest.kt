package com.magstrem.core.data.sports

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.FavoriteTeam
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.Team
import org.junit.Test

class LiveScoreboardTest {
    private val league = League("l", "NBA")
    private fun fx(id: String, home: String, away: String, status: MatchStatus = MatchStatus.LIVE) =
        Fixture(id, Sport.BASKETBALL, league, Team("t:$home", home), Team("t:$away", away), 0L, status, homeScore = 90, awayScore = 88)
    private fun ch(id: Long, conf: Double, ev: MatchEvidence = MatchEvidence.STRONG) = ChannelSuggestion(id, "C$id", id.toInt(), null, conf, ev, "guide")
    private val byId: (Team, List<FavoriteTeam>) -> Boolean = { t, favs -> favs.any { it.teamId == t.id } }

    @Test fun `each channel shows its most confident live game, guesses and finished games are ignored`() {
        val a = fx("a", "Lakers", "Pistons")
        val b = fx("b", "Jazz", "Wolves")
        val done = fx("c", "Nets", "Mavs", MatchStatus.FINISHED)
        val board = LiveScoreboard.index(
            listOf(a, b, done),
            mapOf("a" to listOf(ch(1, 0.9), ch(2, 0.5, MatchEvidence.POSSIBLE)), "b" to listOf(ch(1, 0.7), ch(3, 0.8, MatchEvidence.LIKELY)), "c" to listOf(ch(4, 0.9))),
            emptyList(), byId,
        )
        assertThat(board.byChannel.mapValues { it.value.id }).containsExactly(1L, "a", 3L, "b")
        assertThat(board.myTeams).isEmpty()
    }

    @Test fun `channels showing a favourite team's game are the viewer's teams`() {
        val a = fx("a", "Lakers", "Pistons")
        val board = LiveScoreboard.index(listOf(a), mapOf("a" to listOf(ch(5, 0.9))), listOf(FavoriteTeam(SportsProviderId.entries.first(), "t:Pistons", "Pistons", null)), byId)
        assertThat(board.myTeams).containsExactly(5L)
    }
}
