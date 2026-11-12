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
import androidx.compose.ui.unit.dp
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
 * Palette: deep slate rather than pure black (no OLED smearing, less eye strain), slate surfaces, an off-white
 * focused fill with dark text (no glow or bloom on large screens), sky blue for focus rings and progress,
 * red for live. Text whites are softened to avoid halation. Sizes in this design system are dp for a
 * 960×540 dp TV screen (1920×1080 px).
 */
object MagColors {
    // Base surfaces
    val Night = Color(0xFF0B0F19)          // canvas
    val S1 = Color(0xFF151C2C)             // idle cards and guide cells
    val S2 = Color(0xFF1E293B)             // side panels, top bar, secondary surfaces
    val Line = Color(0xFF283548)           // guide dividers, subtle borders

    // Text
    val Text = Color(0xFFF1F5F9)           // titles, channel names
    val Mute = Color(0xFF94A3B8)           // times, synopses, metadata
    val Dim = Color(0xFF64748B)            // past programmes, least important text
    val TextOnArt = Color(0xFFCBD5E1)      // plot and metadata laid over artwork or video, where Mute would sink

    // Focus and accent
    val Sky = Color(0xFF38BDF8)            // focus rings, progress, selection
    val OnSky = Color(0xFF082F49)
    val FocusFill = Color(0xFFF8FAFC)      // focused card fill
    val FocusText = Color(0xFF0B0F19)      // text on a focused card
    val FocusMute = Color(0xFF475569)      // secondary text on a focused card

    // Status
    val Live = Color(0xFFEF4444)
    val Ok = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)          // ratings, warnings, the home side of comparisons
    val Blue = Color(0xFF60A5FA)           // the away side of comparisons

    val Veil = Color(0x14FFFFFF)           // translucent fill for idle pills and cells over artwork
    val VeilLine = Color(0x1FFFFFFF)

    val Background = Night
    val Surface = S1
    val SurfaceRaised = S2
    val Glass = Color(0xEB151C2C)
    val GlassBorder = Line
    val Accent = Sky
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
        Color(0xFF38BDF8), Color(0xFFFBBF24), Color(0xFFF472B6), Color(0xFF34D399),
        Color(0xFFA78BFA), Color(0xFFFB923C), Color(0xFF2DD4BF), Color(0xFFE2E8F0),
    )

    fun profile(index: Int): Color = Profiles[Math.floorMod(index, Profiles.size)]
}

/** Accent that can be swapped at runtime (sampled from artwork). */
@Immutable
data class MagAccent(val color: Color = MagColors.Accent)

val LocalMagAccent = staticCompositionLocalOf { MagAccent() }

object MagFonts {
    /** Titles, headings, scores (bundled, SIL OFL). */
    val Display = FontFamily(
        Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
        Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
        Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
    )

    /** Body text, metadata, labels (bundled, SIL OFL). */
    val Body = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
    )
}

/** Tabular figures: digits all the same width, so channel numbers, times, clocks and scores line up and do not jitter. */
private const val TNUM = "tnum"

/** Extra text styles the Material type scale has no slot for. */
object MagType {
    /** Small uppercase kicker ("PREMIER LEAGUE · 74'"). */
    val Tag = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, letterSpacing = 0.09.em, fontFeatureSettings = TNUM)
    val Hero = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 50.sp, letterSpacing = (-0.01).em)
    val ScreenTitle = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp)
    val Section = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp)
    val Score = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 23.sp, fontFeatureSettings = TNUM)
    val Badge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, letterSpacing = 0.05.em, fontFeatureSettings = TNUM)
}

private val scheme = darkColorScheme(
    primary = MagColors.Sky,
    onPrimary = MagColors.OnSky,
    primaryContainer = MagColors.FocusFill,
    onPrimaryContainer = MagColors.FocusText,
    secondary = MagColors.Blue,
    background = MagColors.Night,
    onBackground = MagColors.Text,
    surface = MagColors.S1,
    onSurface = MagColors.Text,
    surfaceVariant = MagColors.S2,
    onSurfaceVariant = MagColors.Mute,
    border = MagColors.Line,
    error = MagColors.Live,
)

/** Badges (HD, 4K, LIVE) small; guide cells and list rows medium; hero banners and dialogs large. */
private val shapes = androidx.tv.material3.Shapes(
    small = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
)

// Jakarta Sans for anything that names something (titles, channels, headings); Inter for everything read.
private val typography = Typography(
    displayLarge = MagType.Hero,
    displayMedium = MagType.ScreenTitle,
    displaySmall = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineLarge = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    headlineSmall = MagType.Section,
    titleLarge = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Normal, fontSize = 11.5.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM),
    labelMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM),
    labelSmall = MagType.Tag,
)

@Composable
fun MagStremTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, shapes = shapes, typography = typography) {
        // One scrolling rule on every device (see TvFocus.kt): Compose would otherwise pick a different one on TV hardware.
        CompositionLocalProvider(LocalContentColor provides MagColors.Text) { ProvideTvScroll(TvScroll.Column, content) }
    }
}
