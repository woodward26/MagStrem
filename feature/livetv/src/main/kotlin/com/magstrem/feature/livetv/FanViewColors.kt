package com.magstrem.feature.livetv

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.magstrem.core.designsystem.Contrast
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.model.LiveGameState
import com.magstrem.core.model.TeamSide
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * How one team is painted: [fill] for its badge, bar and marks; [ring], when set, a thin outline that keeps a dark
 * colour visible on the dark panel (or a light one on the ice); [onFill] for text on the fill.
 */
@Immutable
internal data class TeamPaint(val fill: Color, val ring: Color?, val onFill: Color)

@Immutable
internal data class TeamPaints(val home: TeamPaint, val away: TeamPaint) {
    fun of(side: TeamSide) = if (side == TeamSide.HOME) home else away
}

/**
 * Team colours as the source publishes them, made safe for a 10-foot screen:
 * - an absent or invalid colour falls back to the theme's home/away accents (never a crash);
 * - when the two teams' colours are too close to tell apart, the away team wears its second colour (as on a real
 *   field, the home side keeps its own);
 * - a colour too dark (or too light) for the surface it sits on keeps its hue and gets a thin outline;
 * - text on a team colour is white or black, whichever reads better.
 */
internal object TeamColors {
    /** Colours closer than this (CIE76 ΔE) read as the same colour across a room. */
    const val CLASH_DELTA_E = 15.0

    /** Below this contrast with the surface, a colour gets an outline. */
    const val MIN_SURFACE_RATIO = 1.6

    /** "#rrggbb" or "rrggbb" to an opaque colour; null for anything else. */
    fun parse(hex: String?): Color? {
        val h = hex?.trim()?.removePrefix("#") ?: return null
        if (h.length != 6) return null
        val v = h.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or v)
    }

    fun paints(
        homeHex: String?, awayHex: String?, homeAltHex: String?, awayAltHex: String?,
        surface: Color, homeFallback: Color, awayFallback: Color,
    ): TeamPaints {
        val home = parse(homeHex) ?: homeFallback
        var away = parse(awayHex) ?: awayFallback
        if (deltaE(home, away) < CLASH_DELTA_E) {
            away = parse(awayAltHex)?.takeIf { deltaE(it, home) >= CLASH_DELTA_E }
                ?: awayFallback.takeIf { deltaE(it, home) >= CLASH_DELTA_E }
                ?: away
        }
        return TeamPaints(paint(home, surface), paint(away, surface))
    }

    fun paint(fill: Color, surface: Color): TeamPaint {
        val ring = if (Contrast.ratio(fill, surface) < MIN_SURFACE_RATIO) {
            if (Contrast.luminance(surface) < 0.5) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
        } else {
            null
        }
        val onFill = if (Contrast.ratio(Color.White, fill) >= Contrast.ratio(Color.Black, fill)) Color.White else Color.Black
        return TeamPaint(fill, ring, onFill)
    }

    /** CIE76 colour difference (sRGB, D65). */
    fun deltaE(a: Color, b: Color): Double {
        val (l1, a1, b1) = lab(a)
        val (l2, a2, b2) = lab(b)
        return sqrt((l1 - l2).pow(2) + (a1 - a2).pow(2) + (b1 - b2).pow(2))
    }

    private fun lab(c: Color): Triple<Double, Double, Double> {
        fun lin(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        val fx = f(x); val fy = f(y); val fz = f(z)
        return Triple(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
    }
}

/** The game's team paints on [surface] (the panel by default), with the theme's accents as fallbacks. */
internal fun teamPaints(g: LiveGameState?, surface: Color = MagColors.Night): TeamPaints =
    TeamColors.paints(g?.homeColorHex, g?.awayColorHex, g?.homeAltColorHex, g?.awayAltColorHex, surface, MagColors.Amber, MagColors.Blue)
