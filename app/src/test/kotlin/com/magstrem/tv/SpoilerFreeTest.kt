package com.magstrem.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.designsystem.LocalHideScores
import com.magstrem.core.designsystem.ScoreCard
import com.magstrem.core.designsystem.ScoreTicker
import com.magstrem.core.designsystem.visibleScoreLine
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import com.magstrem.core.model.TickerFeed
import com.magstrem.core.model.TickerItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Spoiler-free mode: the same components with and without scores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpoilerFreeTest {
    @get:Rule val compose = createComposeRule()

    private val fixture = Fixture(
        "ESPN:1", Sport.AMERICAN_FOOTBALL, League("nfl", "NFL"), Team("1", "Kansas City Chiefs", "Chiefs"), Team("2", "Denver Broncos", "Broncos"),
        startMillis = 0, status = MatchStatus.FINISHED, homeScore = 27, awayScore = 13,
    )
    private val tickerItem = TickerItem.Score(TickerFeed.NFL, null, "DEN", "13", "KC", "27", TickerItem.State.FINAL, "F/OT", 0)

    @Test fun `scores, overtime marks and score lines disappear, teams and status stay`() {
        var hide by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalHideScores provides hide) {
                Column {
                    ScoreCard(fixture, onClick = {})
                    ScoreTicker(listOf(tickerItem))
                    Text("line=" + (fixture.visibleScoreLine() ?: "none"))
                }
            }
        }
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("27").fetchSemanticsNodes()).isNotEmpty()
        compose.onNodeWithText("line=27 – 13").assertExists()
        assertThat(compose.onAllNodesWithText("F/OT").fetchSemanticsNodes()).isNotEmpty()

        hide = true
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("27").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("13").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("F/OT").fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithText("line=none").assertExists()
        assertThat(compose.onAllNodesWithText("Chiefs").fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("KC").fetchSemanticsNodes()).isNotEmpty()
        assertThat(compose.onAllNodesWithText("FINAL").fetchSemanticsNodes()).isNotEmpty()
    }
}
