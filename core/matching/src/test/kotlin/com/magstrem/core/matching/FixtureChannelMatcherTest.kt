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

    @Test fun `a game in progress is found on what the guide has on now`() {
        val now = ko + 50 * m
        val live = fixture.copy(status = MatchStatus.LIVE)
        // The guide's block started an hour before the provider's kick-off (pre-game show running into the game).
        val guide = listOf(g(1, "Super Sunday", start = ko - 60 * m, stop = ko - 20 * m), g(1, "Live: Man Utd v Arsenal", start = ko - 20 * m, stop = ko + 150 * m))
        val noEvent = channels.filter { it.channelId != 3L } // without the event channel named after the game
        val r = FixtureChannelMatcher().match(live, noEvent, guide, now)
        assertThat(r.single().channelId).isEqualTo(1L)
        assertThat(r.single().fromGuide).isTrue()
        // The same programme starting long before kick-off is not used for a game that has not started.
        val early = listOf(g(1, "Live: Man Utd v Arsenal", start = ko - 90 * m, stop = ko - 5 * m))
        assertThat(FixtureChannelMatcher().match(fixture, noEvent, early, ko - 100 * m)).isEmpty()
    }

    @Test fun `a listed broadcaster whose guide shows something else is not suggested`() {
        val withTv = fixture.copy(broadcasts = listOf(com.magstrem.core.model.Broadcast("Sports Network 2", "uk")))
        val channels = channels.filter { it.channelId != 3L } // without the event channel named after the game
        // Its guide says something else at kick-off: not this game.
        val contradicted = FixtureChannelMatcher().match(withTv, channels, listOf(g(5, "Darts: World Championship")))
        assertThat(contradicted).isEmpty()
        // No guide data for that channel at that time: the listing still counts, below the guide's own matches.
        val unknown = FixtureChannelMatcher().match(withTv, channels, listOf(g(1, "Live: Man Utd v Arsenal", cats = listOf("Sport"))))
        assertThat(unknown.map { it.channelId to it.fromGuide }).containsExactly(1L to true, 5L to false).inOrder()
    }

    @Test fun `a radio station is never where a game is shown`() {
        val chans = listOf(
            SportsChannel(20, "Radio 5 Live", 700, null),
            SportsChannel(21, "Man Utd v Arsenal commentary", 701, null, group = "Radio"),
            SportsChannel(22, "UK: Sports Network 1 HD", 101, null, group = "Sports"),
        )
        val guide = listOf(g(20, "Live: Man Utd v Arsenal", cats = listOf("Sport")), g(22, "Live: Man Utd v Arsenal", cats = listOf("Sport")))
        assertThat(FixtureChannelMatcher().match(fixture, chans, guide).map { it.channelId }).containsExactly(22L)
    }

    @Test fun `initials with dots and without are the same name`() {
        fun game(home: String, away: String) = fixture.copy(home = Team("h", home), away = Team("a", away))
        fun found(f: Fixture, channel: String) = FixtureChannelMatcher().match(f, listOf(SportsChannel(9, channel, 9, null)), emptyList()).map { it.channelId }
        // The data writes the dots, the channel does not, and the other way round.
        assertThat(found(game("N.E.C.", "Ajax"), "NED 04: NEC vs Ajax")).containsExactly(9L)
        assertThat(found(game("NEC Nijmegen", "Ajax"), "NED 04: N.E.C. Nijmegen vs Ajax")).containsExactly(9L)
        assertThat(found(game("A.C. Milan", "S.S. Lazio"), "ITA 02: AC Milan - Lazio")).containsExactly(9L)
        assertThat(found(game("AC Milan", "SS Lazio"), "ITA 02: A.C.Milan - S.S. Lazio")).containsExactly(9L)
        // Written alike they still match, and a different club does not.
        assertThat(found(game("N.E.C.", "Ajax"), "NED 04: N.E.C. vs Ajax")).containsExactly(9L)
        assertThat(found(game("N.E.C.", "Ajax"), "NED 05: PEC vs Ajax")).isEmpty()
    }

    @Test fun `only single letters with dots are joined`() {
        assertThat(TeamForms.tokens("N.E.C. v St. Pauli")).containsExactly("nec", "v", "st", "pauli").inOrder()
        assertThat(TeamForms.tokens("U.S. Open")).containsExactly("us", "open").inOrder()
        assertThat(TeamForms.tokens("Match 1.2 on ch.4")).containsExactly("match", "1", "2", "on", "ch", "4").inOrder()
    }
}
