package com.magstrem.tv

import android.view.KeyEvent

/**
 * Stops one OK from being acted on twice. A quick second press (a heavy thumb, a bouncing button, a remote that sends
 * the key twice) used to land on the screen being left, still on screen and focused during the change, and open the
 * same title, channel or page a second time, so Back then needed two presses. While the screen is changing (both the
 * old and the new screen exist), a new OK press and its release are dropped. Held OK still works: its repeats belong
 * to a press that started before the change. No clock is involved, so a slow TV and a fast one behave the same.
 */
class DoublePressGuard {
    private var swallowingRelease = false

    /** True when this OK key event should be dropped. [screenChanging]: a screen change is still in progress. */
    fun swallow(keyCode: Int, down: Boolean, repeatCount: Int, screenChanging: Boolean): Boolean {
        if (keyCode !in OK_KEYS) return false
        if (!down) return swallowingRelease.also { swallowingRelease = false }
        if (repeatCount > 0) return swallowingRelease
        swallowingRelease = screenChanging
        return screenChanging
    }

    private companion object {
        val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
    }
}
