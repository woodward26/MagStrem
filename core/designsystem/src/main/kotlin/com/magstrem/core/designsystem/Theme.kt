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
 * The app-wide colour facade. Every value comes from the theme in force ([ActiveTheme]); the names are the
 * original ones so existing screens need no change. Getters, not stored values: they can be read anywhere
 * (in composition, or while drawing), and follow a theme change. Sizes in this design system are dp for a
 * 960×540 dp TV screen (1920×1080 px).
 */
object MagColors {
    private val t: ThemeTokens get() = ActiveTheme.tokens

    // Base surfaces
    val Night: Color get() = t.background          // canvas
    val S1: Color get() = t.surface                // idle cards and guide cells
    val S2: Color get() = t.surfaceElevated        // side panels, top bar, secondary surfaces
    val Line: Color get() = t.borderSubtle         // guide dividers, subtle borders

    // Text
    val Text: Color get() = t.textPrimary          // titles, channel names
    val Mute: Color get() = t.textSecondary        // times, synopses, metadata
    val Dim: Color get() = t.textDisabled          // least important text
    val TextOnArt: Color get() = t.textOnArt       // plot and metadata laid over artwork or video

    // Focus and accent
    val Sky: Color get() = t.primary               // progress, selection, accents
    val OnSky: Color get() = t.onPrimary
    val Ring: Color get() = t.focusRing            // focus rings
    val FocusFill: Color get() = t.focusFill       // focused card fill (FILL themes)
    /**
     * Text and icons on a focused item. Dark on themes that fill the focused item; the normal text colour on ring
     * themes (OLED Black, Classic Teal, Amber, Matrix), where the item keeps its dark background under the ring.
     */
    val FocusText: Color get() = t.focusedContent
    val FocusMute: Color get() = t.focusedContentMuted
    /** Dark text on bright colours (profile avatars), the same in every theme style. */
    val Ink: Color get() = t.onFocusFill

    // Status
    val Live: Color get() = t.liveBadge
    val Recording: Color get() = t.recordingBadge
    val Catchup: Color get() = t.catchupBadge
    val Ok: Color get() = t.success
    val Amber: Color get() = t.warning             // ratings, warnings, the home side of comparisons
    val Blue: Color get() = t.secondaryAccent      // the away side of comparisons

    val Veil: Color get() = t.overlay.copy(alpha = 0.08f)      // translucent fill for idle pills and cells over artwork
    val VeilLine: Color get() = t.overlay.copy(alpha = 0.12f)

    val Background: Color get() = Night
    val Surface: Color get() = S1
    val SurfaceRaised: Color get() = S2
    val Glass: Color get() = t.surfaceGlass
    val GlassBorder: Color get() = Line
    val Accent: Color get() = Sky
    val AccentSecondary: Color get() = Blue
    val Success: Color get() = Ok
    val Warning: Color get() = Amber

    /** The background at [alpha]: panels laid over video or artwork. */
    fun panel(alpha: Float): Color = t.background.copy(alpha = alpha)

    /** A light veil at [alpha] (idle fills, track backgrounds). */
    fun overlay(alpha: Float): Color = t.overlay.copy(alpha = alpha)

    /** A dark scrim at [alpha] (over video and artwork). */
    fun scrim(alpha: Float): Color = t.scrim.copy(alpha = alpha)

    // Ambient decoration
    val AmbientA: Color get() = t.ambientA
    val AmbientB: Color get() = t.ambientB
    val Glow: Color get() = t.glow
    val GlowSoft: Color get() = t.glowSoft
    val AccentLight: Color get() = t.accentLight
    val AccentDeep: Color get() = t.accentDeep
    val OsdScrimTop: Color get() = t.osdScrimTop
    val OsdScrimBottom: Color get() = t.osdScrimBottom

    /** Primary text; dark on a focused surface. */
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = if (LocalMagFocused.current) FocusText else Text

    /** Secondary text; darker grey on a focused surface so it stays readable on the light fill. */
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = if (LocalMagFocused.current) FocusMute else Mute

    /** Gradient pairs for artwork placeholders and tiles (deterministic per title). */
    private val art = listOf(
        Color(0xFFE8794A) to Color(0xFF5A1A22), Color(0xFF6E8FA8) to Color(0xFF1A2230), Color(0xFFD9A55A) to Color(0xFF4A2A12),
        Color(0xFF7FA88A) to Color(0xFF16302A), Color(0xFF9A7AB8) to Color(0xFF2A1A3A), Color(0xFFD9545E) to Color(0xFF3A0F1A),
        Color(0xFF7AA0B8) to Color(0xFF14283A),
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

/** Accent that can be swapped at runtime (sampled from artwork). The root provides the theme's own. */
@Immutable
data class MagAccent(val color: Color)

val LocalMagAccent = staticCompositionLocalOf { MagAccent(ActiveTheme.tokens.primary) }

object MagFonts {
    /**
     * Titles, headings, scores: a tall condensed face (bundled, SIL OFL), the film-poster voice of the app. Narrow
     * letters let a long title stay on one line at a size that reads from across the room.
     */
    val Display = FontFamily(
        Font(R.font.barlow_condensed_medium, FontWeight.Medium),
        Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_condensed_bold, FontWeight.Bold),
    )

    /** Body text, metadata, labels (bundled, SIL OFL). Medium and up only: thinner strokes break up at TV distance. */
    val Body = FontFamily(
        Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
        Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
        Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
    )
}

/** Tabular figures: digits all the same width, so channel numbers, times, clocks and scores line up and do not jitter. */
private const val TNUM = "tnum"

/**
 * The viewer's text size (0.85–1.25×). Snapshot state: text that reads a style follows a change; layouts that do
 * not read text are not touched (a LocalDensity override would re-measure every layout in the app).
 */
object TypeScale {
    private val state = androidx.compose.runtime.mutableFloatStateOf(1f)
    var scale: Float
        get() = state.floatValue
        set(value) { state.floatValue = value }

    fun apply(style: TextStyle, s: Float = scale): TextStyle {
        if (s == 1f) return style
        val size = style.fontSize.takeIf { it.isSp }?.let { MagType.atLeast((it.value * s).sp) } ?: style.fontSize
        val line = style.lineHeight.takeIf { it.isSp }?.let { (it.value * s).sp } ?: style.lineHeight
        return style.copy(fontSize = size, lineHeight = line)
    }

    fun apply(t: Typography, s: Float): Typography = if (s == 1f) t else Typography(
        displayLarge = apply(t.displayLarge, s), displayMedium = apply(t.displayMedium, s), displaySmall = apply(t.displaySmall, s),
        headlineLarge = apply(t.headlineLarge, s), headlineMedium = apply(t.headlineMedium, s), headlineSmall = apply(t.headlineSmall, s),
        titleLarge = apply(t.titleLarge, s), titleMedium = apply(t.titleMedium, s), titleSmall = apply(t.titleSmall, s),
        bodyLarge = apply(t.bodyLarge, s), bodyMedium = apply(t.bodyMedium, s), bodySmall = apply(t.bodySmall, s),
        labelLarge = apply(t.labelLarge, s), labelMedium = apply(t.labelMedium, s), labelSmall = apply(t.labelSmall, s),
    )
}

/** Extra text styles the Material type scale has no slot for. */
object MagType {
    /**
     * Small label ("Premier League", "Sources"): the body face a step smaller, in sentence case and untracked.
     * Capitals with wide letter spacing are kept for the wordmark and the condensed display face only.
     */
    private val baseTag = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp, fontFeatureSettings = TNUM)
    private val baseHero = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 58.sp, lineHeight = 60.sp, letterSpacing = 0.005.em)
    private val baseScreenTitle = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 46.sp, letterSpacing = 0.01.em)
    private val baseSection = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = 0.03.em)
    private val baseScore = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 26.sp, fontFeatureSettings = TNUM)
    /** Never below 12 sp, whatever a size setting multiplies it by. */
    fun atLeast(size: androidx.compose.ui.unit.TextUnit, min: androidx.compose.ui.unit.TextUnit = MIN_TEXT): androidx.compose.ui.unit.TextUnit =
        if (size.value < min.value) min else size

    /** The smallest text anywhere (badges, tags, metadata). */
    val MIN_TEXT = 12.sp

    private val baseBadge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, fontFeatureSettings = TNUM)

    // Scaled by the viewer's text size (Settings → Appearance & themes); never below the 12 sp floor.
    val Tag: TextStyle get() = TypeScale.apply(baseTag)
    val Hero: TextStyle get() = TypeScale.apply(baseHero)
    val ScreenTitle: TextStyle get() = TypeScale.apply(baseScreenTitle)
    val Section: TextStyle get() = TypeScale.apply(baseSection)
    val Score: TextStyle get() = TypeScale.apply(baseScore)
    val Badge: TextStyle get() = TypeScale.apply(baseBadge)
}

private fun schemeOf(t: ThemeTokens) = darkColorScheme(
    primary = t.primary,
    onPrimary = t.onPrimary,
    primaryContainer = t.focusFill,
    onPrimaryContainer = t.onFocusFill,
    secondary = t.secondaryAccent,
    background = t.background,
    onBackground = t.textPrimary,
    surface = t.surface,
    onSurface = t.textPrimary,
    surfaceVariant = t.surfaceElevated,
    onSurfaceVariant = t.textSecondary,
    border = t.borderSubtle,
    error = t.liveBadge,
)

/** Badges (HD, 4K, LIVE) small; guide cells and list rows medium; hero banners and dialogs large. */
private val shapes = androidx.tv.material3.Shapes(
    small = androidx.compose.foundation.shape.RoundedCornerShape(3.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(5.dp),
)

// The condensed display face for anything that names something (titles, headings); Jakarta Sans for everything read.
internal val MagTypography = Typography(
    displayLarge = MagType.Hero,
    displayMedium = MagType.ScreenTitle,
    displaySmall = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 38.sp),
    headlineLarge = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 42.sp),
    headlineMedium = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 27.sp, lineHeight = 28.sp),
    headlineSmall = MagType.Section,
    titleLarge = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = 0.01.em),
    // Card titles: two lines reserved under every poster (YouTube TV-style strong titles).
    titleMedium = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 20.sp, letterSpacing = 0.01.em),
    titleSmall = TextStyle(fontFamily = MagFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 21.sp, letterSpacing = 0.01.em),
    bodyLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM),
    labelMedium = TextStyle(fontFamily = MagFonts.Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM),
    labelSmall = MagType.Tag,
)

@Composable
fun MagStremTheme(content: @Composable () -> Unit) {
    val tokens = ActiveTheme.tokens
    val scheme = androidx.compose.runtime.remember(tokens) { schemeOf(tokens) }
    val scale = TypeScale.scale
    val typography = androidx.compose.runtime.remember(scale) { TypeScale.apply(MagTypography, scale) }
    MaterialTheme(colorScheme = scheme, shapes = shapes, typography = typography) {
        // LocalContentColor is set here on purpose: the TV library's default is black, which would make every
        // Text without its own colour invisible on the dark background.
        CompositionLocalProvider(
            LocalContentColor provides tokens.textPrimary,
            LocalThemeTokens provides tokens,
            LocalMagAccent provides MagAccent(tokens.primary),
        ) {
            // One scrolling rule on every device (see TvFocus.kt): Compose would otherwise pick a different one on TV hardware.
            ProvideTvScroll(TvScroll.Column, content)
        }
    }
}

/**
 * Fixed colours of the sports pictures (Fan View): the surfaces they depict (grass, hardwood, ice) and the marks drawn
 * on them. These do not follow the theme: a rink is white in every theme. Team colours come from the data (see
 * Fan View's TeamColors), not from here.
 */
object SportsPalette {
    val Backdrop = Color(0xFF0B1A12)
    val Outfield = Color(0xFF2E7D32)
    val Infield = Color(0xFF8D5A34)
    val InfieldGrass = Color(0xFF3E8E41)
    val Turf = Color(0xFF1E5B2A)
    val Scrimmage = Color(0xFF3D8BFF)
    val Football = Color(0xFF8B4A1C)
    val Hardwood = Color(0xFF6B4A2B)
    val Rim = Color(0xFFFF7A1A)
    val Ice = Color(0xFFE8EEF4)
    val Boards = Color(0xFF52606D)
    val BlueLine = Color(0xFF2F6FDB)
    val Crease = Color(0xFF8FB8F0)
    val Miss = Color(0xFF9AA4B2)
    val Out = Color(0xFFE5484D)
    val Gold = Color(0xFFF5C542)
    val Ball = Color(0xFF4CAF50)
}

/**
 * The guide's optional colours for kinds of programme (Customise guide). Fixed hues, the same in every theme, none of
 * them red, so nothing reads as the red of LIVE, recording or the live-score dot. Drawn faint behind the text
 * ([TINT]) with a thin stronger edge ([EDGE]) on the left of each programme; ThemeRulesTest holds every theme's text,
 * badges and the score pill readable on them.
 */
object ProgrammeTypePalette {
    const val TINT = 0.14f
    const val EDGE = 0.9f

    /**
     * Secondary text (times) in a coloured programme: the title colour at this alpha. The theme's grey secondary
     * text falls under 4.5:1 on the lighter colours (kids' yellow on Lumen).
     */
    const val SECONDARY_TEXT_ALPHA = 0.8f

    /** Badges and marks in a coloured programme (LIVE, NEW, REC, the live-sport dot) sit on the theme's scrim at this alpha. */
    const val BADGE_BACKING = 0.55f

    fun of(type: com.magstrem.core.model.ProgrammeType): Color = when (type) {
        com.magstrem.core.model.ProgrammeType.SPORT -> Color(0xFF3CCB7F)
        com.magstrem.core.model.ProgrammeType.NEWS -> Color(0xFF4F8EF7)
        com.magstrem.core.model.ProgrammeType.FILM -> Color(0xFFA77BF3)
        com.magstrem.core.model.ProgrammeType.KIDS -> Color(0xFFF2C14E)
        com.magstrem.core.model.ProgrammeType.FACTUAL -> Color(0xFF2FC6C6)
        com.magstrem.core.model.ProgrammeType.SHOWS -> Color(0xFFEC6FA9)
    }
}
