package com.magstrem.core.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * One motion language for the app. Things that move (focus lift, panels, sliding labels) use springs, so a
 * new key press can redirect them mid-flight without a visible restart; things that only change appearance
 * (colour, opacity) use short eased fades. Everything animates scale, offset or alpha only, which the GPU
 * composites without re-laying out the screen, so it stays smooth on TV sticks.
 */
object MagMotion {
    /** Fast out, long soft landing. */
    val Ease = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** Movement: settles in about a third of a second with a trace of overshoot. */
    fun <T> spring(): SpringSpec<T> = androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = 380f)

    /** Focus lift and press: quicker, and settles without visible overshoot (no bounce on every move). */
    fun <T> lift(): SpringSpec<T> = androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 520f)

    /**
     * A big move without overshoot that can change its aim on the way (the channel's picture growing from the guide's
     * window to full screen while the player screen settles in).
     */
    fun <T> glide(): SpringSpec<T> = androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 380f)

    fun <T> quick(): TweenSpec<T> = tween(durationMillis = 140, easing = Ease)
    fun <T> standard(): TweenSpec<T> = tween(durationMillis = 260, easing = Ease)
    fun <T> slow(): TweenSpec<T> = tween(durationMillis = 420, easing = Ease)

    /** How far a pressed item sinks, relative to its focused size. */
    const val Press = 0.965f
}
