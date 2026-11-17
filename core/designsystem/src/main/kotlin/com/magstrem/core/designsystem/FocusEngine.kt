package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Focus engine (Apple TV lineage): focus is never lost, every screen gives focus back to where the viewer left
 * it, rows keep their own place.
 *
 * - Row level: a row inside a lazy list keeps its scroll position by item key (Compose saves the state of every
 *   keyed item while it is scrolled away), and the focused card sits at the row's leading edge (TvScroll.row),
 *   so coming back to a row lands on the card it was left on (tvRow restores the focused child, or enters on the
 *   first visible one, which is that card).
 * - Screen level: [FocusMemory] below, saved with the screen's back-stack entry.
 */

/**
 * Which area of a screen had focus last (a row, the hero, a panel), kept with the screen's saved state. When
 * the screen comes back (Back from a title page or the player), focus goes to that area instead of the screen's
 * default, and the area's own row rules put it on the right item.
 */
@Stable
class FocusMemory internal constructor(lastKey: String?) {
    var lastKey: String? = lastKey
        private set

    /** The screen came back with a remembered area that has not had focus back yet. */
    var restoring: Boolean = lastKey != null
        private set

    fun record(key: String) {
        lastKey = key
        restoring = false
    }

    /** Gives up restoring (the area no longer exists): the screen's default focus applies. */
    fun done() { restoring = false }

    /** Whether the screen's default focus should wait: an area is about to get focus back. */
    fun pending(defaultKey: String? = null): Boolean = restoring && lastKey != defaultKey

    companion object {
        val Saver: Saver<FocusMemory, String> = Saver(save = { it.lastKey.orEmpty() }, restore = { FocusMemory(it.ifEmpty { null }) })
    }
}

/** The screen's focus memory for the rows inside it (null outside a screen that keeps one). */
val LocalFocusMemory = androidx.compose.runtime.staticCompositionLocalOf<FocusMemory?> { null }

@Composable
fun rememberFocusMemory(): FocusMemory = rememberSaveable(saver = FocusMemory.Saver) { FocusMemory(null) }

/**
 * Marks an area of the screen for [memory]: focus inside it is recorded under [key], and when the screen comes
 * back with [key] remembered, the area asks for focus again. Pass the area's own [requester] when it has one.
 */
@Composable
fun Modifier.focusMemory(memory: FocusMemory, key: String, requester: FocusRequester? = null): Modifier {
    val own = requester ?: remember { FocusRequester() }
    LaunchedEffect(key) {
        if (memory.restoring && memory.lastKey == key && !own.requestWhenReady()) memory.done()
    }
    // An area that brings its own requester has it attached already (a row's focus group).
    val base = if (requester == null) focusRequester(own) else this
    return base.onFocusChanged { if (it.hasFocus) memory.record(key) }
}

/**
 * Parallax on layered artwork (an approximation of Apple TV's layered images): on focus the back layer moves a
 * little, the front layer more, so the art seems to have depth. Only for art with at least two real layers:
 * moving a single picture inside its frame just looks like a glitch. Total movement stays within 8 dp.
 */
object Parallax {
    val Back: Dp = 2.dp
    val Middle: Dp = 4.dp
    val Front: Dp = 7.dp

    /**
     * Set once at start on TVs Android reports as low-RAM, or with under 2 GB: parallax stays off there whatever
     * the setting, since a dropped frame is worse than no depth. (No macrobenchmark could be run to measure it.)
     */
    @Volatile var lowMemoryDevice: Boolean = false

    /** True for a low-RAM TV, or one with less than 2 GB in total. */
    fun isLowMemory(isLowRamDevice: Boolean, totalBytes: Long): Boolean = isLowRamDevice || totalBytes in 1 until 2L * 1024 * 1024 * 1024

    /** Whether art with [layers] separate images gets parallax: on by default, layered art only, never on a low-memory TV. */
    fun applies(enabled: Boolean, layers: Int, lowMemory: Boolean = lowMemoryDevice): Boolean = enabled && layers >= 2 && !lowMemory

    /** Layers available from a poster and an optional logo drawn over it. */
    fun layersOf(imageUrl: String?, logoUrl: String?): Int = listOfNotNull(imageUrl, logoUrl).size
}

/** Moves this layer up by [shift] × [progress] (0 = idle, 1 = focused), in the graphics layer: no recomposition. */
fun Modifier.parallaxLayer(progress: State<Float>, shift: Dp, cover: Boolean = false): Modifier = graphicsLayer {
    val p = progress.value
    translationY = -shift.toPx() * p
    // A full-bleed picture is grown just enough that the shift never shows its edge.
    if (cover) { val s = 1f + (shift.toPx() * 2 / size.height.coerceAtLeast(1f)) * p; scaleX = s; scaleY = s }
}
