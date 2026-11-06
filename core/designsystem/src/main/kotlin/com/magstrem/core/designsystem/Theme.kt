package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** Brand palette: deep cinematic navy with a warm amber accent. */
object MagColors {
    val Background = Color(0xFF07090F)
    val Surface = Color(0xFF111522)
    val SurfaceRaised = Color(0xFF1A2032)
    val Glass = Color(0x99161B2B)
    val GlassBorder = Color(0x33FFFFFF)
    val Accent = Color(0xFFFFB547)
    val AccentSecondary = Color(0xFF5EC8FF)
    val TextPrimary = Color(0xFFF2F4F8)
    val TextSecondary = Color(0xFFA4ACBF)
    val Live = Color(0xFFFF4D5E)
    val Success = Color(0xFF4CD18C)
    val Warning = Color(0xFFFFC857)

    /** Profile avatar colours, indexed by Profile.colorIndex. */
    val Profiles = listOf(
        Color(0xFFFFB547), Color(0xFF5EC8FF), Color(0xFFFF6B8B), Color(0xFF7CE38B),
        Color(0xFFB18CFF), Color(0xFFFF8A4C), Color(0xFF4DD9C4), Color(0xFFE0E0E0),
    )

    fun profile(index: Int): Color = Profiles[Math.floorMod(index, Profiles.size)]
}

/** Accent that can be swapped at runtime (e.g. sampled from artwork in later phases). */
@Immutable
data class MagAccent(val color: Color = MagColors.Accent)

val LocalMagAccent = staticCompositionLocalOf { MagAccent() }

private val scheme = darkColorScheme(
    primary = MagColors.Accent,
    onPrimary = Color(0xFF1B1200),
    secondary = MagColors.AccentSecondary,
    background = MagColors.Background,
    onBackground = MagColors.TextPrimary,
    surface = MagColors.Surface,
    onSurface = MagColors.TextPrimary,
    surfaceVariant = MagColors.SurfaceRaised,
    onSurfaceVariant = MagColors.TextSecondary,
    error = MagColors.Live,
    border = MagColors.GlassBorder,
)

// 10-foot UI: sizes are tuned for 1080p TV viewed from ~3m.
private val typography = Typography(
    displaySmall = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 18.sp),
    bodyMedium = TextStyle(fontSize = 16.sp),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun MagStremTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
