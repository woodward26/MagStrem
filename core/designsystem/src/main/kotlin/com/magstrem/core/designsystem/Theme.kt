package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/**
 * True inside a focused [MagFocusSurface]. Focus turns a surface into a bright pill (light background, dark
 * text), so text colours read this to stay legible.
 */
val LocalMagFocused = compositionLocalOf { false }

/**
 * Palette: night background, cool slate surfaces, warm amber accent, red for live, blue for the away side of
 * comparisons. Sizes in this design system are dp for a 960×540 dp TV screen (1920×1080 px).
 */
object MagColors {
    val Night = Color(0xFF080A12)
    val S1 = Color(0xFF121623)
    val S2 = Color(0xFF1B2030)
    val Line = Color(0xFF2A3047)
    val Text = Color(0xFFF4F1EA)
    val Mute = Color(0xFF8E94AA)
    val Amber = Color(0xFFFFB547)
    val Blue = Color(0xFF5B8CFF)
    val Ok = Color(0xFF3DDC97)
    val Live = Color(0xFFFF4D5E)
    val FocusFill = Color(0xFFECECEC)
    val FocusText = Color(0xFF111111)
    val FocusMute = Color(0xFF555555)
    val Veil = Color(0x14FFFFFF)   // translucent fill for idle pills and cells
    val VeilLine = Color(0x1EFFFFFF)

    val Background = Night
    val Surface = S1
    val SurfaceRaised = S2
    val Glass = Color(0xE80B0D14)
    val GlassBorder = Color(0x22FFFFFF)
    val Accent = Amber
    val AccentSecondary = Blue
    val Success = Ok
    val Warning = Amber

    /** Primary text; dark on a focused surface. */
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = if (LocalMagFocused.current) FocusText else Text

    /** Secondary text; darker grey on a focused surface so it stays readable on the light fill. */
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = if (LocalMagFocused.current) FocusMute else Mute

    /** Gradient pairs for artwork placeholders and tiles (deterministic per title). */
    private val art = listOf(
        Color(0xFFFF7A45) to Color(0xFF7A1F3D), Color(0xFF4AA3FF) to Color(0xFF1B2A6B), Color(0xFFFFB547) to Color(0xFF7A3A12),
        Color(0xFF3DDC97) to Color(0xFF0F4A45), Color(0xFFB06BFF) to Color(0xFF2D1A63), Color(0xFFFF4D5E) to Color(0xFF4A0F23),
        Color(0xFF6BD3FF) to Color(0xFF103A5C),
    )

    fun artBrush(seed: String): Brush {
        val (a, b) = art[Math.floorMod(seed.hashCode(), art.size)]
        return Brush.linearGradient(listOf(a.copy(alpha = 0.8f), b))
    }

    fun artColor(seed: String): Color = art[Math.floorMod(seed.hashCode(), art.size)].first

    /** Profile avatar colours, indexed by Profile.colorIndex. */
    val Profiles = listOf(
        Color(0xFFFFB547), Color(0xFF5EC8FF), Color(0xFFFF6B8B), Color(0xFF7CE38B),
        Color(0xFFB18CFF), Color(0xFFFF8A4C), Color(0xFF4DD9C4), Color(0xFFE0E0E0),
    )

    fun profile(index: Int): Color = Profiles[Math.floorMod(index, Profiles.size)]
}

/** Accent that can be swapped at runtime (sampled from artwork). */
@Immutable
data class MagAccent(val color: Color = MagColors.Accent)

val LocalMagAccent = staticCompositionLocalOf { MagAccent() }

object MagFonts {
    /** Condensed display face for titles, scores and section headers (bundled, SIL OFL). */
    val Display = FontFamily(
        Font(R.font.barlow_condensed_medium, FontWeight.Medium),
        Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_condensed_bold, FontWeight.Bold),
    )
    val Body = FontFamily.SansSerif
    val Mono = FontFamily.Monospace
}

/** Extra text styles the Material type scale has no slot for. */
object MagType {
    /** Small uppercase monospace label ("PREMIER LEAGUE · 74'"). */
    val Tag = TextStyle(fontFamily = MagFonts.Mono, fontSize = 9.sp, letterSpacing = 0.14.em)
    val Hero = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 52.sp, lineHeight = 48.sp)
    val ScreenTitle = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 42.sp)
    val Section = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = 0.04.em)
    val Score = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 23.sp)
    val Badge = TextStyle(fontFamily = MagFonts.Mono, fontSize = 8.5.sp)
}

private val scheme = darkColorScheme(
    primary = MagColors.Amber,
    onPrimary = Color(0xFF1B1200),
    secondary = MagColors.Blue,
    background = MagColors.Night,
    onBackground = MagColors.Text,
    surface = MagColors.S1,
    onSurface = MagColors.Text,
    surfaceVariant = MagColors.S2,
    onSurfaceVariant = MagColors.Mute,
    error = MagColors.Live,
    border = MagColors.GlassBorder,
)

// Sizes follow the reference layout at 1920×1080 px = 960×540 dp (px / 2).
private val typography = Typography(
    displayLarge = MagType.Hero,
    displayMedium = MagType.ScreenTitle,
    displaySmall = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 32.sp),
    headlineLarge = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 31.sp),
    headlineMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 21.sp),
    headlineSmall = MagType.Section,
    titleLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    titleMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 13.sp),
    titleSmall = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    bodyLarge = TextStyle(fontFamily = MagFonts.Body, fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontFamily = MagFonts.Body, fontSize = 12.sp, lineHeight = 17.sp),
    bodySmall = TextStyle(fontFamily = MagFonts.Body, fontSize = 10.5.sp),
    labelLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 10.sp),
    labelSmall = MagType.Tag,
)

@Composable
fun MagStremTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography) {
        // One scrolling rule on every device (see TvFocus.kt): Compose would otherwise pick a different one on TV hardware.
        CompositionLocalProvider(LocalContentColor provides MagColors.Text) { ProvideTvScroll(TvScroll.Column, content) }
    }
}
