@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.magstrem.core.player

import androidx.compose.ui.unit.IntRect
import androidx.media3.test.utils.StubPlayer
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.PictureMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which screen's place the app's one picture goes to, as screens come and go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoStageTest {
    private val window = IntRect(40, 60, 680, 420)
    private val screen = IntRect(0, 0, 1920, 1080)
    private val player = object : StubPlayer() {}

    @Test fun `nothing is shown until a claim knows its place`() {
        val stage = VideoStage()
        val guide = Any()
        stage.claim(guide, player)
        assertThat(stage.active).isNull()
        stage.claim(guide, player, bounds = window)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
        assertThat(stage.active?.bounds).isEqualTo(window)
    }

    @Test fun `the newest screen gets the picture and keeps it while the one underneath still moves`() {
        val stage = VideoStage()
        val guide = Any()
        val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player, bounds = screen)
        assertThat(stage.active?.owner).isSameInstanceAs(full)
        // The guide, fading out under the player, is laid out again: it must not take the picture back.
        stage.claim(guide, player, bounds = IntRect(41, 60, 681, 420))
        assertThat(stage.active?.owner).isSameInstanceAs(full)
    }

    @Test fun `a screen that is not laid out yet leaves the picture where it is`() {
        val stage = VideoStage()
        val guide = Any()
        val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
    }

    @Test fun `leaving gives the picture back to the screen underneath`() {
        val stage = VideoStage()
        val guide = Any()
        val full = Any()
        stage.claim(guide, player, bounds = window)
        stage.claim(full, player, bounds = screen)
        stage.release(full)
        assertThat(stage.active?.owner).isSameInstanceAs(guide)
        assertThat(stage.active?.bounds).isEqualTo(window)
        stage.release(guide)
        assertThat(stage.active).isNull()
    }

    @Test fun `a new player or look changes the claim in place, and a place given once is kept`() {
        val stage = VideoStage()
        val guide = Any()
        val other = object : StubPlayer() {}
        stage.claim(guide, player, bounds = window)
        stage.claim(guide, other, VideoLook(pictureMode = PictureMode.ZOOM))
        assertThat(stage.active?.player).isSameInstanceAs(other)
        assertThat(stage.active?.look?.pictureMode).isEqualTo(PictureMode.ZOOM)
        assertThat(stage.active?.bounds).isEqualTo(window)
    }
}
