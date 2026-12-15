package com.magstrem.tv

import android.view.KeyEvent

/**
 * Stops one OK from being acted on twice. A quick second press (a heavy thumb, a bouncing button, a remote that sends
 * the key twice) used to land on the screen being left, still focused for a frame, and open the same title, channel or
 * page a second time, so Back then needed two presses. For a short moment after the screen changes, OK presses (and
 * their release) are dropped. Held OK still works: its repeats belong to a press that started before the change.
 */
class DoublePressGuard(private val windowMs: Long = WINDOW_MS) {
    private var changedAt = Long.MIN_VALUE / 2
    private var swallowingRelease = false

    /** The screen changed at [uptimeMs] (SystemClock.uptimeMillis). */
    fun screenChanged(uptimeMs: Long) { changedAt = uptimeMs }

    /** True when this OK key event should be dropped. [eventTimeMs] is when it is handled (uptime). */
    fun swallow(keyCode: Int, down: Boolean, repeatCount: Int, eventTimeMs: Long): Boolean {
        if (keyCode !in OK_KEYS) return false
        if (!down) return swallowingRelease.also { swallowingRelease = false }
        if (repeatCount > 0) return swallowingRelease
        val tooSoon = eventTimeMs - changedAt in 0 until windowMs
        swallowingRelease = tooSoon
        return tooSoon
    }

    companion object {
        /** Long enough to catch a double press, short enough that a deliberate press on the new screen is not lost. */
        const val WINDOW_MS = 350L
        private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
    }
}
