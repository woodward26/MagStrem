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
import com.magstrem.core.model.BasketballSituation
import com.magstrem.core.model.Drive
import com.magstrem.core.model.DrivePlay
import com.magstrem.core.model.DriveSummary
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FootballSituation
import com.magstrem.core.model.HockeyShot
import com.magstrem.core.model.HockeyShotKind
import com.magstrem.core.model.HockeySituation
import com.magstrem.core.model.LiveGameState
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.Shot
import com.magstrem.core.model.TeamSide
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
    private val state = mutableStateOf<LiveGameState?>(mock.state(0))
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
        listOf("Win probability", "Pitching", "At bat", "M. Fried", "Players", "Jahmai Jones", "Bot 6th", "Hit", "Home run").forEach { assertThat(shown(it)).isTrue() }
        val before = videoCompositions
        for (step in 1..10) {
            state.value = mock.state(step)
            players.value = mock.players(step)
            compose.waitForIdle()
        }
        assertThat(videoCompositions).isEqualTo(before) // the picture was never recomposed by the stats
        // The panels did follow: the count after ten pitches (two at-bats).
        val s = mock.state(10).baseball!!
        assertThat(shown("${s.balls}-${s.strikes}\u2003${s.outs} out")).isTrue()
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

    // ---------------- American football, basketball, hockey (hand-built states in the shapes the ESPN parser makes) ----------------

    private fun fixture(sport: Sport, league: String, home: Team, away: Team, hs: Int, a: Int) =
        Fixture("ESPN:x:${sport.name}", sport, League(league, league), home, away, 0L, MatchStatus.LIVE, homeScore = hs, awayScore = a)
    private val kc = Team("12", "Kansas City Chiefs", alternates = listOf("KC"))
    private val nyj = Team("20", "New York Jets", alternates = listOf("NYJ"))

    private fun football(snaps: Int): LiveGameState {
        // KC from its own 25: 6 yards a snap, the last a loss of 2.
        var on = 25
        val plays = (1..snaps).map { i ->
            val y = if (i == snaps && snaps > 1) -2 else 3
            on += y
            DrivePlay("Snap $i for $y yards", "Rush", on, y)
        }
        val down = 2; val dist = 4
        return LiveGameState(
            fixture(Sport.AMERICAN_FOOTBALL, "NFL", kc, nyj, 14, 10),
            winProbabilityHome = 0.71f,
            football = FootballSituation(
                quarter = 3, clock = "8:12", possession = TeamSide.HOME, down = down, distance = dist, ballOn = on,
                downDistanceText = "2nd & 4 at ${if (on < 50) "KC $on" else "NYJ ${100 - on}"}",
                drive = Drive(TeamSide.HOME, "$snaps plays, ${on - 25} yards", 25, plays),
                drives = listOf(DriveSummary(TeamSide.AWAY, "Field Goal", ""), DriveSummary(TeamSide.HOME, "Touchdown", "")),
            ),
        )
    }

    @Test fun `American football - the drive on the field, its chips and its snaps reachable by remote, video untouched`() {
        state.value = football(5)
        players.value = listOf(PlayerStat("Patrick Mahomes", TeamSide.HOME, "QB", "C/ATT 12/18\u2003140 YDS\u20031 TD"))
        content()
        compose.waitForIdle()
        listOf("Q3 8:12", "2nd & 4 at KC 35", "To gain: KC 39", "KC drive: 5 plays, 10 yards", "Last snap", "This drive", "Snap 5 for -2 yards", "Earlier: NYJ Field Goal, KC Touchdown", "Patrick Mahomes")
            .forEach { assertThat(shown(it)).isTrue() }
        val before = videoCompositions
        for (n in 6..15) { state.value = football(n); compose.waitForIdle() }
        assertThat(videoCompositions).isEqualTo(before)
        assertThat(shown("Snap 15 for -2 yards")).isTrue()
        // Into the column, down through the chips to the snaps.
        compose.runOnIdle { sideFocus.requestFocus() }
        compose.waitForIdle()
        repeat(6) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle() }
        assertThat(focusedText()).contains("Snap")
        File("build/screenshots").mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots/44-fan-view-football.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; compose.waitForIdle()
        assertThat(videoFocused).isTrue()
    }

    @Test fun `basketball - the shot chart with made and missed, field-goal chips and the shots list`() {
        val det = Team("8", "Detroit Pistons", alternates = listOf("DET")); val lal = Team("13", "Los Angeles Lakers", alternates = listOf("LAL"))
        val shots = (0 until 40).map { i ->
            val side = if (i % 2 == 0) TeamSide.HOME else TeamSide.AWAY
            val three = i % 3 == 0
            val r = if (three) 24f else 4f + (i % 5) * 3f
            val a = Math.toRadians((i * 37 % 160 - 80).toDouble())
            Shot(25f + (r * kotlin.math.sin(a)).toFloat(), (r * kotlin.math.cos(a)).toFloat(), i % 4 != 1, if (three) 3 else 2, side, "Player $i", "Player $i ${if (i % 4 != 1) "makes" else "misses"} a shot")
        }
        state.value = LiveGameState(fixture(Sport.BASKETBALL, "NBA", det, lal, 98, 101), basketball = BasketballSituation(4, "4:48", shots))
        players.value = listOf(PlayerStat("Austin Reaves", TeamSide.AWAY, "G", "PTS 34\u2003REB 5\u2003AST 3\u2003FG 13-25"))
        content()
        compose.waitForIdle()
        val made = { side: TeamSide -> shots.filter { it.side == side }.let { "${it.count { s -> s.made }}/${it.size}" } }
        listOf("Q4 4:48", "LAL FG ${made(TeamSide.AWAY)}\u2003DET FG ${made(TeamSide.HOME)}", "3PT", "Last: Player 39", "Shots", "Player 39 makes a shot", "FG LAL", "Austin Reaves")
            .forEach { assertThat(shown(it)).isTrue() }
        compose.runOnIdle { sideFocus.requestFocus() }
        compose.waitForIdle()
        repeat(2) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle() }
        assertThat(focusedText()).containsMatch("FG|3PT|Last")
        File("build/screenshots").mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots/45-fan-view-basketball.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test fun `hockey - the shot map, shots on goal per team, strength and the shots list`() {
        val wpg = Team("28", "Winnipeg Jets", alternates = listOf("WPG")); val tb = Team("20", "Tampa Bay Lightning", alternates = listOf("TB"))
        val kinds = listOf(HockeyShotKind.ON_GOAL, HockeyShotKind.MISSED, HockeyShotKind.BLOCKED, HockeyShotKind.ON_GOAL, HockeyShotKind.GOAL)
        val shots = (0 until 30).map { i ->
            val side = if (i % 3 == 0) TeamSide.AWAY else TeamSide.HOME
            HockeyShot(40f + (i * 7 % 50), (i * 13 % 70) - 35f, kinds[i % kinds.size], side, "Skater $i", "Skater $i ${kinds[i % kinds.size].name.lowercase().replace('_', ' ')}")
        }
        val h = HockeySituation(3, "9:11", "Power Play", shots)
        state.value = LiveGameState(fixture(Sport.ICE_HOCKEY, "NHL", wpg, tb, 3, 0), hockey = h)
        players.value = emptyList()
        content()
        compose.waitForIdle()
        listOf("P3 9:11", "Shots TB ${h.onGoal(TeamSide.AWAY)}\u2003WPG ${h.onGoal(TeamSide.HOME)}", "Goals (6)", "Power Play", "Last: Skater 29", "Skater 29 goal", "Shots on goal")
            .forEach { assertThat(shown(it)).isTrue() }
        File("build/screenshots").mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots/46-fan-view-hockey.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test fun `live stats unavailable - a clean notice replaces the panels, the picture is untouched, and data brings them back`() {
        val unavailable = mutableStateOf(false)
        compose.setContent {
            MagStremTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    VideoStub(Modifier.align(Alignment.TopStart).fillMaxWidth(0.65f).aspectRatio(16f / 9f))
                    FanViewContent(state, players, 0.65f, sideFocus, playersFocus, videoFocus, unavailable = unavailable)
                }
            }
        }
        compose.waitForIdle()
        assertThat(shown("Pitching")).isTrue()
        val before = videoCompositions
        // The source stops answering (or answers in a shape the app cannot read): no half-filled widgets.
        unavailable.value = true
        state.value = null
        players.value = emptyList()
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Live stats temporarily unavailable").fetchSemanticsNodes()).hasSize(2)
        listOf("Pitching", "Players", "Win probability", "Loading").forEach { assertThat(shown(it)).isFalse() }
        // The remote can still go into the panel and back.
        compose.runOnIdle { sideFocus.requestFocus() }
        compose.waitForIdle()
        assertThat(videoFocused).isFalse()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; compose.waitForIdle()
        assertThat(videoFocused).isTrue()
        File("build/screenshots").mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { b -> File("build/screenshots/47-fan-view-unavailable.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        // A good answer again: the panels return.
        state.value = mock.state(3); players.value = mock.players(3); unavailable.value = false
        compose.waitForIdle()
        assertThat(shown("Pitching")).isTrue()
        assertThat(videoCompositions).isEqualTo(before)
    }

    private fun focusedText() = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
        .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }.joinToString()
}
