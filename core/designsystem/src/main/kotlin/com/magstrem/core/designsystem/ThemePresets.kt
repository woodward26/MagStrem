package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The built-in themes. Each is a complete [ThemeTokens]; [all] lists them in the order the settings show them.
 */
object ThemePresets {
    /**
     * The app's original look: deep slate rather than pure black (no OLED smearing, less eye strain), slate
     * surfaces, a light focused fill with dark text, sky blue for rings and progress, red for live.
     */
    val Lumen = ThemeTokens(
        id = "lumen", name = "Lumen",
        background = Color(0xFF0B0F19), surface = Color(0xFF151C2C), surfaceElevated = Color(0xFF1E293B), surfaceGlass = Color(0xEB151C2C),
        borderSubtle = Color(0xFF283548),
        primary = Color(0xFF38BDF8), onPrimary = Color(0xFF082F49), secondaryAccent = Color(0xFF60A5FA),
        focusStyle = FocusStyle.FILL, focusRing = Color(0xFF38BDF8), focusRingWidth = 2.dp,
        focusFill = Color(0xFFF8FAFC), onFocusFill = Color(0xFF0B0F19), onFocusFillMuted = Color(0xFF475569),
        textPrimary = Color(0xFFF1F5F9), textSecondary = Color(0xFF94A3B8), textDisabled = Color(0xFF64748B), textOnArt = Color(0xFFCBD5E1),
        unfocusedAlpha = 0.65f, pastProgramDim = 0.4f,
        liveBadge = Color(0xFFEF4444), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFA78BFA),
        success = Color(0xFF34D399), warning = Color(0xFFFBBF24),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xDD000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF141A33), ambientB = Color(0xFF241A2A), glow = Color(0xFF5B8CFF), glowSoft = Color(0xFF2A3A7A),
        accentLight = Color(0xFFBAE6FD), accentDeep = Color(0xFF0369A1),
    )

    val all: List<ThemeTokens> get() = listOf(Lumen)

    fun byId(id: String?): ThemeTokens = all.firstOrNull { it.id == id } ?: Lumen
}
