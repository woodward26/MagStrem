package com.magstrem.tv

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DoublePressGuardTest {
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER

    @Test fun `an OK right after the screen changed is dropped with its release`() {
        val g = DoublePressGuard()
        g.screenChanged(1_000)
        assertThat(g.swallow(ok, down = true, repeatCount = 0, eventTimeMs = 1_120)).isTrue()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, eventTimeMs = 1_170)).isTrue()
    }

    @Test fun `an OK after the window, or with no screen change, goes through`() {
        val g = DoublePressGuard()
        assertThat(g.swallow(ok, down = true, repeatCount = 0, eventTimeMs = 50)).isFalse()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, eventTimeMs = 90)).isFalse()
        g.screenChanged(1_000)
        assertThat(g.swallow(ok, down = true, repeatCount = 0, eventTimeMs = 1_000 + DoublePressGuard.WINDOW_MS)).isFalse()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, eventTimeMs = 1_400)).isFalse()
    }

    @Test fun `a press that began before the change keeps its repeats and release, so hold-OK still works`() {
        val g = DoublePressGuard()
        assertThat(g.swallow(ok, down = true, repeatCount = 0, eventTimeMs = 900)).isFalse()
        g.screenChanged(1_000)
        assertThat(g.swallow(ok, down = true, repeatCount = 1, eventTimeMs = 1_050)).isFalse()
        assertThat(g.swallow(ok, down = false, repeatCount = 0, eventTimeMs = 1_100)).isFalse()
    }

    @Test fun `other keys are never touched`() {
        val g = DoublePressGuard()
        g.screenChanged(1_000)
        for (k in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            assertThat(g.swallow(k, down = true, repeatCount = 0, eventTimeMs = 1_010)).isFalse()
        }
        assertThat(g.swallow(KeyEvent.KEYCODE_ENTER, down = true, repeatCount = 0, eventTimeMs = 1_010)).isTrue()
    }
}
