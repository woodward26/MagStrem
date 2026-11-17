package com.magstrem.core.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.magstrem.core.model.AccentSource
import com.magstrem.core.model.AppearanceSettings
import com.magstrem.core.model.NightMode

/** The viewer's appearance settings, collected once at the root and handed down. */
val LocalAppearance = staticCompositionLocalOf { AppearanceSettings.Default }

/** Turns appearance settings into the tokens the interface draws with. Pure: unit-tested. */
object ThemeManager {
    /** The theme in force for [a]; [systemNight] is the TV's own dark/high-contrast hint (Follow the TV). */
    fun resolve(a: AppearanceSettings, systemNight: Boolean = false): ThemeTokens {
        var t = ThemePresets.byId(a.themeId)
        (a.accent as? AccentSource.Custom)?.let { t = withAccent(t, Color(0xFF000000L or (it.hex and 0xFFFFFF))).tokens }
        val extra = when (a.nightMode) { NightMode.FORCE_ON -> true; NightMode.FORCE_OFF -> false; NightMode.FOLLOW_SYSTEM -> systemNight }
        return if (extra) extraContrast(t) else t
    }

    /** A custom accent applied to [base]: [applied] is what was used, [adjusted] when it had to change to stay readable. */
    data class AccentResult(val tokens: ThemeTokens, val applied: Color, val adjusted: Boolean)

    /**
     * [base] with [wanted] as accent and focus ring; surfaces and text stay as they are. The accent is also used
     * as text on the background, so it must reach 4.5:1 there (and 3:1 on cards); when it does not, the nearest
     * lighter or darker shade of the same hue that does is used instead, and [AccentResult.adjusted] says so.
     */
    fun withAccent(base: ThemeTokens, wanted: Color): AccentResult {
        val accent = safeVariant(wanted, listOf(base.background to Contrast.BODY, base.surface to Contrast.NON_TEXT))
        // Text on the accent (buttons, chips): whichever of the background or white reads better.
        val on = listOf(base.background, Color.White).maxBy { Contrast.ratio(it, accent) }
        val tokens = base.copy(
            id = base.id + "+custom", primary = accent, onPrimary = on, focusRing = accent,
            glow = accent, accentLight = lerp(accent, Color.White, 0.6f), accentDeep = lerp(accent, Color.Black, 0.45f),
        )
        return AccentResult(tokens, accent, accent.toArgb() != wanted.copy(alpha = 1f).toArgb())
    }

    /**
     * The colour nearest to [c] in lightness (same hue and saturation) that meets every minimum in [against].
     * [c] itself when it already does.
     */
    fun safeVariant(c: Color, against: List<Pair<Color, Double>>): Color {
        fun ok(x: Color) = against.all { (bg, min) -> Contrast.ratio(x, bg) >= min }
        val opaque = c.copy(alpha = 1f)
        if (ok(opaque)) return opaque
        val (h, s, l) = AccentColor.toHsl(opaque.toArgb())
        for (step in 1..100) {
            val d = step / 100f
            // Dark themes: lighter first; darker only if lighter never gets there.
            val up = (l + d).takeIf { it <= 1f }?.let { Color(AccentColor.fromHsl(h, s, it)) }
            if (up != null && ok(up)) return up
            val down = (l - d).takeIf { it >= 0f }?.let { Color(AccentColor.fromHsl(h, s, it)) }
            if (down != null && ok(down)) return down
        }
        return Color.White
    }

    /** The extra-contrast variant: brighter secondary text and borders, a thicker ring. Same colours otherwise. */
    fun extraContrast(t: ThemeTokens): ThemeTokens = t.copy(
        id = t.id + "+contrast",
        textSecondary = lerp(t.textSecondary, t.textPrimary, 0.45f),
        textDisabled = lerp(t.textDisabled, t.textSecondary, 0.5f),
        textOnArt = lerp(t.textOnArt, t.textPrimary, 0.5f),
        borderSubtle = lerp(t.borderSubtle, t.textDisabled, 0.35f),
        focusRingWidth = t.focusRingWidth + 1.dp,
        pastProgramDim = (t.pastProgramDim + 0.12f).coerceAtMost(0.7f),
    )
}

/**
 * A theme being tried in the settings before it is applied. Previewing touches only the preview card (through
 * [LocalThemeTokens]); [confirm] hands back the tokens to apply app-wide, [cancel] drops the preview at once.
 */
class ThemePreviewSession {
    var previewing: ThemeTokens? by mutableStateOf(null)
        private set

    fun hover(t: ThemeTokens) { previewing = t }

    fun cancel() { previewing = null }

    /** The previewed theme (null when nothing was previewed); the preview ends either way. */
    fun confirm(): ThemeTokens? = previewing.also { previewing = null }
}
