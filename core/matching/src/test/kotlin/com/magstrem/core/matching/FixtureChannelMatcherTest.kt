package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import org.junit.Test

class FixtureChannelMatcherTest {
    private val ko = 1_800_000_000_000L
    private val m = 60_000L
    private val fixture = Fixture(
        id = "X:1", sport = Sport.SOCCER, league = League("L", "English Premier League"),
        home = Team("h", "Manchester United FC", alternates = listOf("Man Utd", "MUN")),
        away = Team("a", "Arsenal FC", alternates = listOf("ARS")),
        startMillis = ko, status = MatchStatus.SCHEDULED,
    )
    private val channels = listOf(
        SportsChannel(1, "UK: Sports Network 1 HD", 101, null),
        SportsChannel(2, "US: Sports Network 1", 201, null),
        SportsChannel(3, "EPL 03: Man Utd vs Arsenal 17:30", 903, null),
        SportsChannel(4, "UK: Lifestyle", 300, null),
        SportsChannel(5, "UK: Sports Network 2", 102, null),
        SportsChannel(6, "UK: Sports Network 3", 103, null),
        SportsChannel(7, "UK: Documentary", 400, null),
    )

    private fun g(ch: Long, title: String, start: Long = ko - 30 * m, stop: Long = ko + 120 * m, desc: String? = null, cats: List<String> = emptyList()) =
        SportsGuideEntry(ch, title, null, desc, cats, start, stop)

    @Test fun `ranks evidence and never guesses from channel brand`() {
        val guide = listOf(
            g(1, "Premier League Live", desc = "Manchester United v Arsenal from Old Trafford.", cats = listOf("Sports")),
            g(2, "Premier League", desc = "Man Utd host Arsenal"),
            g(5, "Premier League Matchday", desc = "Arsenal travel north", cats = listOf("Football")),
            g(6, "Premier League Review", cats = listOf("Sport")),
            g(4, "Chelsea Flower Show"), // unrelated
            g(7, "Arsenal: The Untold Story", start = ko + 200 * m, stop = ko + 260 * m), // a team, but not at kick-off
        )
        val result = FixtureChannelMatcher(setOf("uk")).match(fixture, channels, guide)
        assertThat(result.map { it.channelId to it.evidence }).containsExactly(
            1L to MatchEvidence.STRONG,   // both teams in the guide, preferred UK feed (+0.03)
            2L to MatchEvidence.STRONG,   // both teams via alias "Man Utd"
            3L to MatchEvidence.STRONG,   // event channel name
            5L to MatchEvidence.LIKELY,   // one team + competition
            6L to MatchEvidence.POSSIBLE, // competition only
        ).inOrder()
        assertThat(result.first().reason).contains("Premier League Live")
    }

    @Test fun `ambiguous short codes alone are not evidence`() {
        // "ARS" and "MUN" are 3-letter codes: too ambiguous without the full names.
        val result = FixtureChannelMatcher().match(fixture, emptyList(), listOf(g(1, "MUN ARS highlights")))
        assertThat(result).isEmpty()
    }

    @Test fun `programme must cover kick-off`() {
        val result = FixtureChannelMatcher().match(fixture, emptyList(), listOf(g(1, "Manchester United v Arsenal", start = ko - 180 * m, stop = ko - 60 * m)))
        assertThat(result).isEmpty()
    }

    @Test fun `phrase matching works on whole tokens with accents removed`() {
        val f = fixture.copy(home = Team("h", "Atlético Madrid"), away = Team("a", "Real Sociedad"), league = League("l", "Spanish La Liga"))
        val r = FixtureChannelMatcher().match(f, emptyList(), listOf(g(9, "LaLiga: Atletico Madrid - Real Sociedad")))
        assertThat(r.single().evidence).isEqualTo(MatchEvidence.STRONG)
        // "Real" alone must not match "Real Madrid".
        val none = FixtureChannelMatcher().match(f.copy(away = Team("a", "Real Betis")), emptyList(), listOf(g(9, "Real Madrid highlights")))
        assertThat(none).isEmpty()
    }

    @Test fun `listed broadcasters are likely evidence, respecting region`() {
        val f = fixture.copy(broadcasts = listOf(com.magstrem.core.model.Broadcast("NFL Net", "us"), com.magstrem.core.model.Broadcast("Prime Video")))
        val chans = listOf(
            SportsChannel(10, "US: NFL Net HD", 500, null),
            SportsChannel(11, "UK: NFL Net", 501, null),     // wrong region
            SportsChannel(12, "Prime Video FHD", 502, null),
            SportsChannel(13, "US: NFL Network Classics", 503, null), // different channel
        )
        val r = FixtureChannelMatcher().match(f, chans, emptyList())
        assertThat(r.map { it.channelId to it.evidence }).containsExactly(10L to MatchEvidence.LIKELY, 12L to MatchEvidence.LIKELY)
        assertThat(r.first().reason).isEqualTo("Listed broadcaster: NFL Net (US)")
    }
}
