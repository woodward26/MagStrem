package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** WCAG 2.x contrast between colours, for the theme rules and the custom accent picker. */
object Contrast {
    /** Relative luminance of an opaque sRGB colour. */
    fun luminance(c: Color): Double {
        fun ch(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    /** [fg] laid over [bg] (translucent foregrounds are composited first). */
    fun over(fg: Color, bg: Color): Color {
        val a = fg.alpha
        return Color(fg.red * a + bg.red * (1 - a), fg.green * a + bg.green * (1 - a), fg.blue * a + bg.blue * (1 - a))
    }

    fun ratio(fg: Color, bg: Color): Double {
        val a = luminance(over(fg, bg)) + 0.05
        val b = luminance(bg.copy(alpha = 1f)) + 0.05
        return maxOf(a, b) / minOf(a, b)
    }

    const val BODY = 4.5
    const val LARGE = 3.0
    const val NON_TEXT = 3.0
}
