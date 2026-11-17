package com.magstrem.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.player.LocalPipHost
import com.magstrem.core.player.PipEligibleEffect
import com.magstrem.core.player.PipHost
import com.magstrem.core.player.inPictureInPicture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How a player screen reports a picture worth keeping, and what it shows inside a picture-in-picture window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PipHostTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `eligible only while playing and while the player screen exists, with controls hidden in the window`() {
        val host = PipHost()
        var playing by mutableStateOf(false)
        var shown by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalPipHost provides host) {
                if (shown) Box {
                    Text("video")
                    PipEligibleEffect(playing)
                    if (inPictureInPicture()) return@Box
                    Text("controls")
                }
            }
        }
        compose.waitForIdle()
        assertThat(host.eligible).isFalse()
        playing = true; compose.waitForIdle()
        assertThat(host.eligible).isTrue()

        host.active = true; compose.waitForIdle()
        compose.onNodeWithText("video").assertExists()
        compose.onNodeWithText("controls").assertDoesNotExist()
        host.active = false; compose.waitForIdle()
        compose.onNodeWithText("controls").assertExists()

        shown = false; compose.waitForIdle()
        assertThat(host.eligible).isFalse() // leaving the player screen
    }

    @Test fun `a screen change does not lose the incoming screen's claim`() {
        val host = PipHost()
        var screen by mutableStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalPipHost provides host) {
                // Both screens are on during the change (as in an animated transition); the old one leaves last.
                if (screen <= 1) Box { PipEligibleEffect(true) } // guide with its preview
                if (screen >= 1) Box { PipEligibleEffect(true) } // full-screen player
            }
        }
        screen = 1; compose.waitForIdle()
        screen = 2; compose.waitForIdle()
        assertThat(host.eligible).isTrue()
    }
}
