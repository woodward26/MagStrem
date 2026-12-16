package com.magstrem.core.designsystem

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.ModifierNodeElement

/*
 * Back, deterministically.
 *
 * Compose's BackHandler goes through the activity's back dispatcher, where the most recently *registered*
 * callback wins. Navigation registers its own callback there, and registration order changes when screens
 * stop and start again (returning from the home screen, picture-in-picture, a screensaver), so a screen's
 * "close the overlay first" handler can end up behind navigation's "pop the screen". On a TV that shows as
 * Back leaving the player, or the guide, while an overlay was open.
 *
 * The remote's Back key is a key event before it is a back press. Handling it on the key path, in the
 * focused screen's own modifier chain, runs before the dispatcher is ever asked, in a fixed order: the
 * newest open layer, then the screen's own rule, and only when the screen says so does Back fall through to
 * navigation. BackHandler stays as the fallback for devices that deliver Back only through the dispatcher.
 */

/** True for the remote's Back key (and Escape on a keyboard). */
fun isBackKey(event: KeyEvent): Boolean =
    event.key == Key.Back || event.key == Key.Escape || event.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_BACK

/**
 * Handles Back on the key path, ahead of navigation. [onBack] runs on key-down and returns whether it dealt
 * with Back; the matching key-up (and key repeats) are consumed too, so nothing else reacts to the same press.
 * When it returns false, Back carries on to the usual handling (BackHandler, then navigation).
 */
fun Modifier.onBackKey(onBack: () -> Boolean): Modifier = this then BackKeyElement(onBack)

private data class BackKeyElement(val onBack: () -> Boolean) : ModifierNodeElement<BackKeyNode>() {
    override fun create() = BackKeyNode(onBack)
    override fun update(node: BackKeyNode) { node.onBack = onBack }
}

private class BackKeyNode(var onBack: () -> Boolean) : Modifier.Node(), KeyInputModifierNode {
    /** Whether this press was handled here (decided on key-down, applied to its key-up). */
    private var handled = false

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (!isBackKey(event)) return false
        return when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount == 0) handled = onBack()
                handled
            }
            KeyEventType.KeyUp -> handled.also { handled = false }
            else -> false
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false
}

/**
 * The overlays open on one screen, newest on top. Back dismisses the top one; the screen only gets Back
 * itself when none is open. Not snapshot state: it is read only when Back is pressed.
 */
@Stable
class BackLayers {
    private class Entry(val order: Long, val dismiss: () -> Unit)
    private val entries = ArrayList<Entry>()
    private var next = 0L

    internal fun add(dismiss: () -> Unit): Any = Entry(next++, dismiss).also { entries += it }
    internal fun remove(token: Any) { entries.remove(token) }

    /** Number of overlays open. */
    val size: Int get() = entries.size

    /** Closes the newest overlay; false when there is none. */
    /** Some overlay is open (Back would close it, not leave). */
    val hasOpen: Boolean get() = entries.isNotEmpty()

    fun dismissTop(): Boolean {
        val top = entries.maxByOrNull { it.order } ?: return false
        top.dismiss()
        return true
    }
}

/** The layer stack of the screen being composed, when it keeps one. */
val LocalBackLayers = staticCompositionLocalOf<BackLayers?> { null }

@Composable
fun rememberBackLayers(): BackLayers = remember { BackLayers() }

/**
 * Declares an overlay that Back closes. Inside a screen with a [LocalBackLayers] stack, it joins the stack
 * while [enabled] (newest on top). It also registers a BackHandler, for devices where Back reaches the app
 * only through the back dispatcher.
 */
@Composable
fun BackLayer(enabled: Boolean = true, onBack: () -> Unit) {
    val layers = LocalBackLayers.current
    val current by rememberUpdatedState(onBack)
    if (layers != null) {
        DisposableEffect(layers, enabled) {
            if (!enabled) return@DisposableEffect onDispose { }
            val token = layers.add { current() }
            onDispose { layers.remove(token) }
        }
    }
    BackHandler(enabled) { current() }
}

/**
 * A press or a hold of Back, told apart by how long the key stays down (the key's own timestamps, so a remote that
 * sends no repeats is read the same). A hold acts once, as soon as it is long enough; a press acts on release.
 */
class BackHold(private val holdMs: Long = HOLD_MS) {
    enum class Release { TAP, HOLD, NONE }

    private var downAt: Long? = null
    private var acted = false

    /** Back is down and was taken here (its repeats and release belong to this press). */
    val pressed: Boolean get() = downAt != null

    fun down(at: Long) { downAt = at; acted = false }

    /** A repeat while held: true once, when it has been held long enough. */
    fun held(at: Long): Boolean {
        val d = downAt ?: return false
        if (acted || at - d < holdMs) return false
        acted = true
        return true
    }

    /** The release: a press, a hold not yet acted on, or nothing (the hold already acted). */
    fun up(at: Long): Release {
        val d = downAt ?: return Release.NONE
        downAt = null
        return when {
            acted -> Release.NONE
            at - d >= holdMs -> Release.HOLD
            else -> Release.TAP
        }
    }

    companion object { const val HOLD_MS = 700L }
}
