package com.magstrem.tv

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.input.key.Key
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * App-level smoke + remote-control test: the real MainActivity with the real Hilt graph (database, settings,
 * repositories) on Robolectric, driven only with TV remote keys (D-pad, OK, Back). Proves the app starts,
 * composes, moves focus with the D-pad and navigates between screens. Rendering speed and real focus visuals
 * still need a TV.
 */
@OptIn(ExperimentalTestApi::class)
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = HiltTestApplication::class, qualifiers = "w960dp-h540dp-land-television")
class RemoteNavigationTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createAndroidComposeRule<MainActivity>()
    /** The app initialises WorkManager itself (Configuration.Provider); the test application does not. */
    private val workManager = object : org.junit.rules.ExternalResource() {
        override fun before() = WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext<Context>())
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(hilt).around(workManager).around(OnboardingRule()).around(compose)

    @javax.inject.Inject lateinit var settings: com.magstrem.core.datastore.SettingsRepository
    @javax.inject.Inject lateinit var profiles: com.magstrem.core.data.ProfileRepository

    private fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    /** Screens load asynchronously (database, settings): wait for the text instead of racing it. */
    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `first launch opens the setup wizard - Skip lands on Home, whose Add playlist reopens it`() {
        waitFor("IPTV playlist")
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("IPTV playlist").assertIsFocused(); true }.getOrDefault(false) }
        // The start list, then Skip: Down from the last line.
        repeat(4) { press(Key.DirectionDown); compose.waitForIdle() }
        compose.onNodeWithText("Skip for now").assertIsFocused()
        press(Key.DirectionCenter)
        waitFor("Add playlist") // Home's welcome
        compose.onNodeWithText("Add playlist").requestFocus().assertIsFocused()
        press(Key.DirectionCenter)
        waitFor("IPTV playlist") // the wizard again, on request
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Add playlist")
        // Skipped once: a restart does not open it on its own.
        hilt.inject()
        assertThat(kotlinx.coroutines.runBlocking { settings.onboardingDone.first() }).isTrue()
    }

    @Test fun `welcome offers TV setup - Right, OK opens it, Apply changes settings and Undo restores them`() {
        waitFor("Welcome to MagStrem AI")
        compose.onNodeWithText("Add playlist").requestFocus().assertIsFocused()
        press(Key.DirectionRight)
        compose.waitForIdle()
        compose.onNodeWithText("Set up for this TV").assertIsFocused()
        press(Key.DirectionCenter)
        waitFor("What this TV reports")
        compose.onNodeWithText("Memory").assertExists() // further findings are below the fold of a lazy list
        // The test display offers a single refresh rate, so matching the frame rate has nothing to switch to
        // (the test device also reports no free storage, which adds its own suggestion).
        fun has(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(10_000) { has("Apply ") }
        compose.onNodeWithText("Match frame rate").assertExists()
        hilt.inject()
        assertThat(kotlinx.coroutines.runBlocking { settings.current().frameRateMode }).isEqualTo(com.magstrem.core.model.FrameRateMode.SEAMLESS)
        compose.onNodeWithText("Apply ", substring = true).assertIsFocused()
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { has("Nothing to change") }
        assertThat(kotlinx.coroutines.runBlocking { settings.current().frameRateMode }).isEqualTo(com.magstrem.core.model.FrameRateMode.OFF)
        compose.onNodeWithText("Undo").requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(10_000) { has("Apply ") }
        assertThat(kotlinx.coroutines.runBlocking { settings.current().frameRateMode }).isEqualTo(com.magstrem.core.model.FrameRateMode.SEAMLESS)
    }

    private fun pressAll(keys: List<Key>) = keys.forEach { press(it); compose.waitForIdle() }

    /** Down the side menu until [label] has the cursor, pressing no further (Exit is the row below the last section). */
    private fun railDownTo(label: String) {
        val target = androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription(label)
        repeat(12) {
            if (compose.onAllNodes(target).fetchSemanticsNodes().isNotEmpty()) return
            press(Key.DirectionDown)
            compose.waitForIdle()
        }
    }

    @Test fun `profile pin - wrong presses refused, right ones switch, settings locked to the main profile, live tv off`() {
        waitFor("Welcome to MagStrem AI")
        hilt.inject()
        val kid = kotlinx.coroutines.runBlocking {
            // A fresh install has its default profile (this once failed silently when a new column lacked a default).
            assertThat(profiles.profiles.first().map { it.name }).containsExactly("Main")
            val main = profiles.mainProfile()!!.id
            profiles.switchTo(main)
            profiles.setPin(main, "UUDD")
            val kid = profiles.create("Kids", 2)
            profiles.setPin(kid, "LRLR")
            profiles.setLiveTvOff(kid, true)
            profiles.switchTo(main) // leaves the freshly locked kids' profile locked for this session
            kid
        }
        fun has(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        // The kids' profile becomes the active one (as if the app had closed on it): it is locked and was not
        // opened with its PIN in this session, so the picker takes over.
        kotlinx.coroutines.runBlocking { profiles.switchTo(kid) }
        compose.waitUntil(10_000) { has("Who's watching?") }
        compose.waitUntil(10_000) { has("Kids") }
        // Entering the row lands on its first card (Main); Right walks to Kids.
        compose.onNode(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("Main", substring = true)).requestFocus()
        pressAll(listOf(Key.DirectionRight))
        compose.onNode(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("Kids", substring = true)).assertIsFocused()
        pressAll(listOf(Key.DirectionCenter))
        compose.waitUntil(10_000) { has("Enter the PIN") }
        assertThat(has("Main")).isTrue() // the card behind the pad
        compose.onNodeWithContentDescription("PIN entry, 0 presses").assertIsFocused()
        pressAll(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
        compose.waitUntil(10_000) { has("Wrong PIN") }
        pressAll(listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter))
        compose.waitUntil(10_000) { !has("Who's watching?") }
        assertThat(kotlinx.coroutines.runBlocking { profiles.activeId() }).isEqualTo(kid)
        // Live TV is off for this profile: no guide in the rail.
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Home")).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Live guide")).fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Live TV")).fetchSemanticsNodes()).isEmpty()
        // Settings belong to the locked main profile.
        compose.onNodeWithContentDescription("Home").requestFocus()
        railDownTo("Sources & settings")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sources & settings").assertIsFocused()
        pressAll(listOf(Key.DirectionCenter))
        compose.waitUntil(10_000) { has("Settings are locked") }
        pressAll(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
        compose.waitUntil(10_000) { has("Wrong PIN") }
        pressAll(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        compose.waitUntil(10_000) { !has("Settings are locked") }
        compose.waitUntil(10_000) { has("Playlists & sources") }
    }

    @Test fun `remote buttons - learn the red button, give it a job, and it does it from anywhere`() {
        val red = androidx.compose.ui.input.key.Key(android.view.KeyEvent.KEYCODE_PROG_RED)
        waitFor("Add playlist")
        compose.onNodeWithText("Add playlist").requestFocus()
        press(Key.DirectionLeft)
        compose.waitForIdle()
        railDownTo("Sources & settings")
        compose.waitForIdle()
        press(Key.DirectionCenter) // Sources & settings
        // Remote buttons live in the "UI & on-screen display" area of the settings rail.
        waitFor("UI & on-screen display")
        compose.onNodeWithText("UI & on-screen display").requestFocus()
        compose.waitForIdle()
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).let { lists ->
            lists.fetchSemanticsNodes().indices.forEach { i -> runCatching { lists[i].performScrollToNode(androidx.compose.ui.test.hasText("Remote buttons")) } }
        }
        waitFor("Remote buttons")
        compose.onNodeWithText("Remote buttons").requestFocus()
        press(Key.DirectionCenter)
        waitFor("Press a button to set it")
        compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor("Press the button you want to set")
        // An arrow is refused: the app must stay usable.
        press(Key.DirectionUp)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("keeps its normal use", substring = true).fetchSemanticsNodes().isNotEmpty() }
        press(red)
        waitFor("Normal use")
        compose.onNodeWithText("Open Recordings").requestFocus()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open Recordings").fetchSemanticsNodes().size == 1 } // picker closed, row shows the job
        compose.onNodeWithText("Red button").assertExists()
        // Back to Home, then the red button opens Recordings.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Home").requestFocus()
        press(Key.DirectionCenter)
        waitFor("Add playlist")
        press(red)
        waitFor("Save recordings to")
    }

    @Test fun `rail navigation with the D-pad reaches settings and its rows take focus`() {
        waitFor("Add playlist")
        compose.onNodeWithText("Add playlist").requestFocus()
        press(Key.DirectionLeft) // into the navigation rail (the focused item shows its name beside it)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Home").assertIsFocused() // entering the rail lands on the current section
        // Walk down the rail to the last section (Home, Live guide, Catch-up, Sports, Movies, TV Shows, Recordings, Search,
        // Sources & settings); Exit is the row below it.
        railDownTo("Sources & settings")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sources & settings").assertIsFocused()
        press(Key.DirectionCenter)
        compose.waitForIdle()
        // Two panes: the cursor lands on the settings rail, on the first area, whose settings show beside it.
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasText("Playlists & sources")).fetchSemanticsNodes()).isNotEmpty()
        compose.onNodeWithText("Add M3U playlist").assertExists()
        press(Key.DirectionRight) // from the rail into the area's settings
        compose.waitForIdle()
        // Something in the pane has the cursor now, not the rail.
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()).hasSize(1)
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasText("Playlists & sources")).fetchSemanticsNodes()).isEmpty()
        press(Key.DirectionLeft) // and back to the rail, on the same area
        compose.waitForIdle()
        assertThat(compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasText("Playlists & sources")).fetchSemanticsNodes()).isNotEmpty()
    }


    @Test fun `D-pad reaches Recordings from the rail and the screen explains itself`() {
        waitFor("Add playlist")
        compose.onNodeWithText("Add playlist").requestFocus()
        press(Key.DirectionLeft)
        compose.waitForIdle()
        repeat(10) { press(Key.DirectionUp) } // top of the rail: Home
        compose.onNodeWithContentDescription("Home").assertIsFocused()
        repeat(6) { press(Key.DirectionDown) } // Home, Live guide, Catch-up, Sports, Movies, TV Shows, Recordings
        compose.onNodeWithContentDescription("Recordings").assertIsFocused()
        press(Key.DirectionCenter)
        waitFor("Save recordings to") // first rows of the screen (the empty-state line is below the fold of a lazy list)
        compose.onNodeWithText("Start early").assertExists()
    }
}
