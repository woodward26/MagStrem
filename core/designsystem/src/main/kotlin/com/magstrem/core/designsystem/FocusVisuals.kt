package com.magstrem.core.designsystem

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What an element looks like with respect to focus: scale, shadow and border, never colour alone; what plays is
 * marked whether or not it has focus.
 */
enum class FocusVisualState { UNFOCUSED, FOCUSED, PRESSED, FOCUSED_SELECTED, PLAYING, RECORDING }

/** The visual channels a state can change. Every state other than UNFOCUSED changes at least two. */
enum class FocusChannel { SCALE, ELEVATION, BORDER, BRIGHTNESS, MARKER }

/** Marks drawn regardless of focus: what is playing, what is recording. */
enum class FocusMarker { PLAYING, RECORDING }

/**
 * The numbers behind focus. Only scale, shadow and ring width animate (120 ms, ease-out); the ring's colour is
 * there on the same frame focus arrives, so the viewer sees where focus went at once.
 */
object FocusSpec {
    /** Posters and cards (Apple TV / Compose TV range 1.05–1.10). */
    const val CARD_SCALE = 1.08f
    const val SELECTED_SCALE = 1.10f
    const val PRESSED_SCALE = 0.98f

    /** List rows, chips and buttons: wider elements, where 1.08× would cover their neighbours. */
    const val ROW_SCALE = 1.04f
    const val ANIM_MS = 120

    /** How much artwork is dimmed while its card has no focus (see [artworkFocusDim]). */
    const val ART_DIM = 0.22f

    val FocusedElevation = 8.dp
    val SelectedElevation = 16.dp

    /** Idle borders are decorative and thin; focus never uses them. */
    val IdleBorder = 1.dp

    fun scale(state: FocusVisualState, focusedScale: Float = CARD_SCALE): Float = when (state) {
        FocusVisualState.FOCUSED -> focusedScale
        FocusVisualState.FOCUSED_SELECTED -> focusedScale * (SELECTED_SCALE / CARD_SCALE)
        FocusVisualState.PRESSED -> PRESSED_SCALE
        else -> 1f
    }

    fun elevation(state: FocusVisualState): Dp = when (state) {
        FocusVisualState.FOCUSED, FocusVisualState.PRESSED -> FocusedElevation
        FocusVisualState.FOCUSED_SELECTED -> SelectedElevation
        else -> 0.dp
    }

    fun borderWidth(state: FocusVisualState, t: ThemeTokens): Dp = when (state) {
        FocusVisualState.FOCUSED, FocusVisualState.PRESSED -> t.focusRingWidth
        FocusVisualState.FOCUSED_SELECTED -> t.focusRingWidth + 1.dp
        FocusVisualState.PLAYING, FocusVisualState.RECORDING -> t.focusRingWidth
        FocusVisualState.UNFOCUSED -> IdleBorder
    }

    fun borderColor(state: FocusVisualState, t: ThemeTokens, idle: Color): Color = when (state) {
        FocusVisualState.FOCUSED, FocusVisualState.FOCUSED_SELECTED -> t.focusRing
        // Brighter while OK is held.
        FocusVisualState.PRESSED -> lerp(t.focusRing, t.overlay, 0.35f)
        FocusVisualState.PLAYING -> t.primary.copy(alpha = 0.7f)
        FocusVisualState.RECORDING -> t.recordingBadge.copy(alpha = 0.8f)
        FocusVisualState.UNFOCUSED -> idle
    }

    /** A light wash over ring-style themes (fill themes change the fill instead). */
    fun brightness(state: FocusVisualState): Float = when (state) {
        FocusVisualState.FOCUSED -> 0.06f
        FocusVisualState.FOCUSED_SELECTED -> 0.10f
        FocusVisualState.PRESSED -> 0.12f
        else -> 0f
    }

    fun marker(state: FocusVisualState): FocusMarker? = when (state) {
        FocusVisualState.PLAYING -> FocusMarker.PLAYING
        FocusVisualState.RECORDING -> FocusMarker.RECORDING
        else -> null
    }

    /** Which channels [state] changes compared with UNFOCUSED, for [t]. */
    fun channels(state: FocusVisualState, t: ThemeTokens): Set<FocusChannel> = buildSet {
        val idle = FocusVisualState.UNFOCUSED
        if (scale(state) != scale(idle)) add(FocusChannel.SCALE)
        if (elevation(state) != elevation(idle)) add(FocusChannel.ELEVATION)
        if (borderWidth(state, t) != borderWidth(idle, t) || borderColor(state, t, t.borderSubtle) != borderColor(idle, t, t.borderSubtle)) add(FocusChannel.BORDER)
        if (brightness(state) > 0f || (t.focusStyle == FocusStyle.FILL && state in FOCUSED_STATES)) add(FocusChannel.BRIGHTNESS)
        if (marker(state) != null) add(FocusChannel.MARKER)
    }

    val FOCUSED_STATES = setOf(FocusVisualState.FOCUSED, FocusVisualState.FOCUSED_SELECTED, FocusVisualState.PRESSED)

    /** The state for an element: pressed beats selected beats focused; markers show when not focused. */
    fun stateOf(focused: Boolean, pressed: Boolean, selected: Boolean = false, marker: FocusMarker? = null): FocusVisualState = when {
        focused && pressed -> FocusVisualState.PRESSED
        focused && selected -> FocusVisualState.FOCUSED_SELECTED
        focused -> FocusVisualState.FOCUSED
        marker == FocusMarker.RECORDING -> FocusVisualState.RECORDING
        marker == FocusMarker.PLAYING -> FocusVisualState.PLAYING
        else -> FocusVisualState.UNFOCUSED
    }
}

/**
 * Focus visuals for any element: scale and shadow in the graphics layer, ring, wash and marker in the draw
 * phase. Animated values are read inside those blocks, so a focus change recomposes nothing per frame.
 */
@Composable
fun Modifier.tvFocus(
    state: FocusVisualState,
    shape: Shape,
    focusedScale: Float = FocusSpec.CARD_SCALE,
    idleBorder: Color = MagColors.Line,
    marker: FocusMarker? = FocusSpec.marker(state),
): Modifier {
    val t = themeTokens()
    val spec = tween<Float>(FocusSpec.ANIM_MS, easing = EaseOut)
    val scale = animateFloatAsState(FocusSpec.scale(state, focusedScale), spec, label = "focus-scale")
    val elevation = animateDpAsState(FocusSpec.elevation(state), tween(FocusSpec.ANIM_MS, easing = EaseOut), label = "focus-shadow")
    val ringWidth = animateDpAsState(FocusSpec.borderWidth(state, t), tween(FocusSpec.ANIM_MS, easing = EaseOut), label = "focus-ring")
    // Not animated: the ring's colour is there on the frame focus arrives.
    val ringColor = FocusSpec.borderColor(state, t, idleBorder)
    val wash = if (t.focusStyle == FocusStyle.RING) FocusSpec.brightness(state) else 0f
    return this
        .graphicsLayer {
            scaleX = scale.value; scaleY = scale.value
            shadowElevation = elevation.value.toPx()
            this.shape = shape
            clip = false
        }
        .focusDecoration(shape, { ringWidth.value }, ringColor, t.overlay.copy(alpha = wash), marker, t)
}

/** Ring, wash and marker, drawn over the content. [width] is read while drawing. */
fun Modifier.focusDecoration(shape: Shape, width: () -> Dp, ring: Color, wash: Color, marker: FocusMarker?, t: ThemeTokens): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawWithContent {
            drawContent()
            if (wash.alpha > 0f) drawOutline(outline, wash)
            val w = width().toPx()
            if (ring.alpha > 0f && w > 0f) {
                val inset = w / 2
                val inner = shape.createOutline(Size((size.width - w).coerceAtLeast(0f), (size.height - w).coerceAtLeast(0f)), layoutDirection, this)
                translate(inset, inset) { drawOutline(inner, ring, style = Stroke(w)) }
            }
            when (marker) {
                FocusMarker.PLAYING -> {
                    // A small play triangle in the top-start corner: playing is never shown by focus alone.
                    val s = 9.dp.toPx(); val x = 7.dp.toPx(); val y = 7.dp.toPx()
                    drawPath(Path().apply { moveTo(x, y); lineTo(x + s * 0.87f, y + s / 2); lineTo(x, y + s); close() }, t.primary)
                }
                FocusMarker.RECORDING -> drawCircle(t.recordingBadge, 4.5.dp.toPx(), Offset(11.dp.toPx(), 11.dp.toPx()))
                null -> Unit
            }
        }
    }

/**
 * Artwork sits a shade dimmer until its card has focus, then brightens to full as the card lifts: with the ivory
 * edge and the scale, the third channel that says "here". Reads [LocalMagHasFocus], so it works inside any
 * [MagFocusSurface]; the alpha is read while drawing, so the fade repaints without recomposing.
 */
@Composable
fun Modifier.artworkFocusDim(dim: Float = FocusSpec.ART_DIM): Modifier {
    val focused = LocalMagHasFocus.current
    val a = animateFloatAsState(if (focused) 0f else dim, tween(FocusSpec.ANIM_MS * 2, easing = EaseOut), label = "art-dim")
    return drawWithCache { onDrawWithContent { drawContent(); if (a.value > 0f) drawRect(Color.Black.copy(alpha = a.value)) } }
}
