package com.magstrem.core.designsystem

import android.view.Choreographer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/**
 * Counts how the app's interface keeps up with the screen, from the times at which frames start. A frame that
 * starts later than one refresh interval after the previous one means the main thread was busy and the screen
 * repeated a picture: [missed] counts those repeats, [pauses] the times three or more were lost in a row (a
 * visible hitch), [worstMs] the longest gap. Plain arithmetic, no Android types.
 *
 * What it does not see: work on the render thread or in the GPU after the frame was handed over.
 */
class FrameDropCounter(private val refreshPeriodNanos: Long) {
    var frames = 0; private set
    var missed = 0; private set
    var pauses = 0; private set
    var worstNanos = 0L; private set
    private var last = 0L

    val worstMs: Long get() = worstNanos / 1_000_000

    fun onFrame(frameTimeNanos: Long) {
        val previous = last
        last = frameTimeNanos
        if (previous == 0L || refreshPeriodNanos <= 0) return
        val gap = frameTimeNanos - previous
        frames++
        if (gap > worstNanos) worstNanos = gap
        // Intervals this gap spans, rounded: 1 is on time, 2 means one repeat, and so on.
        val lost = ((gap + refreshPeriodNanos / 2) / refreshPeriodNanos - 1).coerceAtLeast(0).toInt()
        missed += lost
        if (lost >= PAUSE_FRAMES) pauses++
    }

    fun reset() { frames = 0; missed = 0; pauses = 0; worstNanos = 0; last = 0 }

    fun summary(): String =
        if (frames == 0) "UI frames: waiting"
        else "UI frames $frames\u2003missed $missed (%.1f%%)\u2003hitches $pauses\u2003worst $worstMs ms".format(missed * 100.0 / (frames + missed))

    private companion object { const val PAUSE_FRAMES = 3 }
}

/**
 * A small readout of [FrameDropCounter] for checking smoothness on a real TV (off unless switched on in Settings).
 * Counting starts again whenever [resetKey] changes (a new screen). The text updates once a second so the readout
 * itself does not disturb what it measures; while it is on, the app asks for every frame.
 */
@Composable
fun FrameCounterOverlay(resetKey: Any?, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val counter = remember {
        val hz = view.display?.refreshRate?.takeIf { it > 1f } ?: 60f
        FrameDropCounter((1_000_000_000.0 / hz).toLong())
    }
    var text by remember { mutableStateOf(counter.summary()) }
    DisposableEffect(counter) {
        val choreographer = Choreographer.getInstance()
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                counter.onFrame(frameTimeNanos)
                choreographer.postFrameCallback(this)
            }
        }
        choreographer.postFrameCallback(callback)
        onDispose { choreographer.removeFrameCallback(callback) }
    }
    LaunchedEffect(resetKey) {
        counter.reset()
        while (true) { text = counter.summary(); delay(1_000) }
    }
    Text(
        text, modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.scrim(0.7f)).padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium, color = Color.White,
    )
}
