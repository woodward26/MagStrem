package com.magstrem.tv

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.sports.MockSportsDataProvider
import com.magstrem.core.designsystem.MagStremTheme
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import com.magstrem.feature.livetv.FanViewContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Fan View's panels with the mock provider's game: what they show, that a stream of pitches never recomposes the
 * picture beside them, and the remote's way between the picture and the panels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class FanViewTest {
    @get:Rule val compose = createComposeRule()

    private val game = Fixture(
        "ESPN:baseball/mlb:1", Sport.BASEBALL, League("MLB", "MLB"),
        Team("h", "New York Yankees", alternates = listOf("NYY")), Team("a", "Boston Red Sox", alternates = listOf("BOS")),
        0L, MatchStatus.LIVE,
    )
    private val mock = MockSportsDataProvider(game)
    private val state = mutableStateOf(mock.state(0))
    private val players = mutableStateOf(mock.players(0))
    private val videoFocus = FocusRequester()
    private val sideFocus = FocusRequester()
    private val playersFocus = FocusRequester()
    private var videoCompositions = 0
    private var videoFocused = false

    /** Stands in for the player's surface: counts every time it is composed. */
    @Composable
    private fun VideoStub(modifier: Modifier) {
        SideEffect { videoCompositions++ }
        Box(modifier.background(Color.DarkGray).focusRequester(videoFocus).onFocusChanged { videoFocused = it.isFocused }.focusable())
    }

    private fun content() = compose.setContent {
        MagStremTheme {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                VideoStub(Modifier.align(Alignment.TopStart).fillMaxWidth(0.65f).aspectRatio(16f / 9f))
                FanViewContent(state, players, 0.65f, sideFocus, playersFocus, videoFocus)
            }
        }
    }

    private fun shown(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun `the panels show the game, and ten pitches redraw them without recomposing the picture`() {
        content()
        compose.waitForIdle()
        listOf("WIN PROBABILITY", "PITCHING", "AT BAT", "M. Fried", "Players", "Jahmai Jones", "Bot 6th", "Hit", "Home run").forEach { assertThat(shown(it)).isTrue() }
        val before = videoCompositions
        for (step in 1..10) {
            state.value = mock.state(step)
            players.value = mock.players(step)
            compose.waitForIdle()
        }
        assertThat(videoCompositions).isEqualTo(before) // the picture was never recomposed by the stats
        // The panels did follow: the count after ten pitches (two at-bats).
        val s = mock.state(10).baseball!!
        assertThat(shown("${s.balls}-${s.strikes} · ${s.outs} out")).isTrue()
        File("build/screenshots").mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots/40-fan-view-split.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test fun `the remote moves between the picture and the panels, and Left or Up come back to the picture`() {
        content()
        compose.waitForIdle()
        compose.runOnIdle { videoFocus.requestFocus() }
        compose.waitForIdle()
        assertThat(videoFocused).isTrue()
        // Into the column beside the picture (the player does this on Right).
        compose.runOnIdle { sideFocus.requestFocus() }
        compose.waitForIdle()
        assertThat(videoFocused).isFalse()
        // Down to the field's chips: focusing one points its part out on the field.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle()
        val focusedText = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }
        assertThat(focusedText.joinToString()).containsMatch("Runners|Bases empty|out")
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots").mkdirs(); File("build/screenshots/41-fan-view-chip-focused.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        // Left out of the column: back on the picture.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; compose.waitForIdle()
        assertThat(videoFocused).isTrue()
        // Left from the lowest chip (level with the players list) still goes to the picture, not into the players.
        compose.runOnIdle { sideFocus.requestFocus() }
        repeat(3) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle() }
        assertThat(videoFocused).isFalse()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; compose.waitForIdle()
        assertThat(videoFocused).isTrue()
        // The players under the picture: Up leaves them for the picture.
        compose.runOnIdle { playersFocus.requestFocus() }
        compose.waitForIdle()
        assertThat(videoFocused).isFalse()
        // Up from the first row of the players (their team tabs) leaves for the picture.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }; compose.waitForIdle()
        assertThat(videoFocused).isTrue()
    }
}
