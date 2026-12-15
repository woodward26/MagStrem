package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How a focused card shows focus besides its scale and shadow. */
enum class FocusStyle {
    /** The card turns light with dark text, and gets the ring (the app's original look). */
    FILL,

    /** The card keeps its colour and gets a bright, thick ring and a slight lift in brightness. */
    RING,
}

/**
 * Every colour and focus value the interface draws with. A theme is one instance of this class: adding a theme
 * means adding one object (see [ThemePresets]), never editing the engine. No slot has a default, so a preset that
 * forgets one does not compile.
 *
 * Layers, back to front: [background] → [surface] (idle cards, guide cells) → [surfaceElevated] (side panels,
 * top bars) → [surfaceGlass] (translucent panels over video or artwork).
 *
 * Contrast rules, checked for every preset by ThemeContrastTest: [textPrimary] and [textSecondary] at least
 * 4.5:1 on the background and both surfaces; [focusRing] at least 3:1 on the background and surface;
 * [textDisabled] at least 3:1 (it marks inactive content, which WCAG exempts from 4.5:1, but it still has to be
 * readable from the sofa); [onFocusFill] and [onFocusFillMuted] at least 4.5:1 on [focusFill].
 */
@Immutable
data class ThemeTokens(
    val id: String,
    val name: String,
    // Surfaces
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceGlass: Color,
    /** Decorative borders and dividers only: never focus, selection or state. */
    val borderSubtle: Color,
    // Accent
    val primary: Color,
    val onPrimary: Color,
    val secondaryAccent: Color,
    // Focus
    val focusStyle: FocusStyle,
    val focusRing: Color,
    /** At least 2.dp: thinner strokes vanish on TV panels under motion and compression. */
    val focusRingWidth: Dp,
    val focusFill: Color,
    val onFocusFill: Color,
    val onFocusFillMuted: Color,
    // Text
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    /** Text laid over video or artwork, where [textSecondary] would sink. */
    val textOnArt: Color,
    /** Opacity of content that is not focused where the design dims it (0–1). */
    val unfocusedAlpha: Float,
    /** Opacity of programmes that have ended, in the guide (0–1). */
    val pastProgramDim: Float,
    // Status
    val liveBadge: Color,
    val recordingBadge: Color,
    val catchupBadge: Color,
    val success: Color,
    val warning: Color,
    // Overlays
    /** Base of light veils over dark content (used with low alpha). */
    val overlay: Color,
    /** Base of dark scrims over video and artwork (used with alpha). */
    val scrim: Color,
    /** The on-screen display's gradient, top (towards the picture) and bottom (behind the text). */
    val osdScrimTop: Color,
    val osdScrimBottom: Color,
    // Ambient decoration (backgrounds behind rows, glow behind the hero, the profile button)
    val ambientA: Color,
    val ambientB: Color,
    val glow: Color,
    val glowSoft: Color,
    val accentLight: Color,
    val accentDeep: Color,
) {
    init {
        require(focusRingWidth >= 2.dp) { "focusRingWidth must be at least 2.dp" }
        require(unfocusedAlpha in 0f..1f && pastProgramDim in 0f..1f) { "alphas must be within 0..1" }
    }
}

/**
 * The theme in force. Kept as snapshot state, not only as a CompositionLocal, so that colours read while drawing
 * (inside drawBehind or graphicsLayer) follow a theme change by redrawing, without recomposing. Set only from the
 * app root when the viewer confirms a theme.
 */
object ActiveTheme {
    var tokens: ThemeTokens by mutableStateOf(ThemePresets.Lumen)
}

/**
 * The tokens for this part of the screen: the active theme, or the theme being previewed inside a preview card.
 * New code reads colours from here; [MagColors] stays as the app-wide facade over [ActiveTheme].
 */
val LocalThemeTokens = compositionLocalOf { ActiveTheme.tokens }

/** The tokens for this part of the screen (the previewed theme inside a preview card). */
@Composable
@ReadOnlyComposable
fun themeTokens(): ThemeTokens = LocalThemeTokens.current

/** Text and icons on a focused item: on the fill for [FocusStyle.FILL], on the item's own dark background under a ring otherwise. */
val ThemeTokens.focusedContent: Color get() = if (focusStyle == FocusStyle.FILL) onFocusFill else textPrimary

/** Secondary text on a focused item (see [focusedContent]). */
val ThemeTokens.focusedContentMuted: Color get() = if (focusStyle == FocusStyle.FILL) onFocusFillMuted else textSecondary
