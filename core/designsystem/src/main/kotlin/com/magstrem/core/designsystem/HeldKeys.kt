package com.magstrem.core.designsystem

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type

/*
 * A held arrow stays where it is.
 *
 * Holding an arrow key walks through a list quickly, and is meant to: the remote repeats the press until it is
 * let go. Without a rule, the walk carries on past the end of the list into whatever lies next to it: the guide's
 * groups into the channels or the menu, a Settings page into the list of pages and on into the menu, which
 * then opens. One rule for all of them: a held key moves focus within a panel but never out of it. Leaving a
 * panel takes a fresh press.
 *
 * The app's outermost key handler feeds every key to [HeldKeys.track] before anything else sees it, so the
 * focus rules further in can ask [HeldKeys.repeating] while the move is decided.
 */

/** Tracks whether the key now being handled is a held key repeating. Pure state; fed by [HeldKeys]. */
class KeyRepeatTracker {
    private var downCode = NONE

    /** True while the press being handled is a repeat of a key still held. */
    var repeating = false
        private set

    /**
     * One key event. A repeat is a press the system marks as repeated, or a second press of the same key with no
     * release in between (some remotes send held keys that way).
     */
    fun on(down: Boolean, keyCode: Int, repeatCount: Int) {
        if (down) {
            repeating = repeatCount > 0 || downCode == keyCode
            downCode = keyCode
        } else {
            if (keyCode == downCode) downCode = NONE
            repeating = false
        }
    }

    private companion object { const val NONE = Int.MIN_VALUE }
}

/** The app-wide [KeyRepeatTracker]: fed by the app's outermost key handler, read by focus rules. */
object HeldKeys {
    private val tracker = KeyRepeatTracker()

    /** True while the key being handled is a held key repeating. Read from focus callbacks (onExit). */
    val repeating: Boolean get() = tracker.repeating

    /** Feed one key event; never consumes it. Call first thing in the outermost onPreviewKeyEvent. */
    fun track(event: KeyEvent): Boolean {
        when (event.type) {
            KeyEventType.KeyDown -> tracker.on(true, event.key.nativeKeyCode, event.nativeKeyEvent.repeatCount)
            KeyEventType.KeyUp -> tracker.on(false, event.key.nativeKeyCode, 0)
        }
        return false
    }

    /** For a panel's onExit: a held Left or Right is leaving it, and should stay. */
    fun holdsSideways(direction: FocusDirection?): Boolean =
        repeating && (direction == FocusDirection.Left || direction == FocusDirection.Right)
}
