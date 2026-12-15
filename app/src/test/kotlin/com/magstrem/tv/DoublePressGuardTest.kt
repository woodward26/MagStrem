package com.magstrem.tv

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DoublePressGuardTest {
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER

    @Test fun `an OK while the screen is changing is dropped with its release`() {
        val g = DoublePressGuard()
        assertThat(g.swallow(ok, down = true, repeatCount = 0, screenChanging = true)).isTrue()
        // The change ends before the button comes up: its release is still dropped, so nothing half-clicks.
        assertThat(g.swallow(ok, down = false, repeatCount = 0, screenChanging = false)).isTrue()
    }

    @Test fun `an OK on a settled screen goes through`() {
        val g = DoublePressGuard()
        assertThat(g.swallow(ok, down = true, repeatCount = 0, screenChanging = false)).isFalse()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, screenChanging = false)).isFalse()
    }

    @Test fun `a press that began before the change keeps its repeats and release, so hold-OK still works`() {
        val g = DoublePressGuard()
        assertThat(g.swallow(ok, down = true, repeatCount = 0, screenChanging = false)).isFalse()
        assertThat(g.swallow(ok, down = true, repeatCount = 1, screenChanging = true)).isFalse()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, screenChanging = true)).isFalse()
    }

    @Test fun `other keys are never touched, Enter is treated as OK`() {
        val g = DoublePressGuard()
        for (k in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            assertThat(g.swallow(k, down = true, repeatCount = 0, screenChanging = true)).isFalse()
        }
        assertThat(g.swallow(KeyEvent.KEYCODE_ENTER, down = true, repeatCount = 0, screenChanging = true)).isTrue()
    }
}
