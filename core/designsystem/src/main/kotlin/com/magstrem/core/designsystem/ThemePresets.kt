package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The built-in themes. Each is a complete [ThemeTokens]; [all] lists them in the order the settings show them.
 */
object ThemePresets {
    /**
     * Noir, the app's own look: warm graphite black (never pure black, so no OLED smearing), ivory text, and one
     * ember accent kept for what matters (live progress, the now line, the selected tab). Focus is an ivory fill
     * with dark text on rows and buttons, and a thin ivory edge on artwork. The id stays "lumen" so a viewer's
     * saved choice carries over.
     */
    val Lumen = ThemeTokens(
        id = "lumen", name = "Noir",
        background = Color(0xFF0E0C0B), surface = Color(0xFF191614), surfaceElevated = Color(0xFF231F1C), surfaceGlass = Color(0xEB161311),
        borderSubtle = Color(0xFF2F2A26),
        primary = Color(0xFFFF6A3D), onPrimary = Color(0xFF1A0A04), secondaryAccent = Color(0xFFE2B27C),
        focusStyle = FocusStyle.FILL, focusRing = Color(0xFFF3EDE4), focusRingWidth = 2.dp,
        focusFill = Color(0xFFF3EDE4), onFocusFill = Color(0xFF0E0C0B), onFocusFillMuted = Color(0xFF5C534B),
        textPrimary = Color(0xFFF3EDE4), textSecondary = Color(0xFFABA196), textDisabled = Color(0xFF7A7067), textOnArt = Color(0xFFDDD5CA),
        unfocusedAlpha = 0.62f, pastProgramDim = 0.42f,
        liveBadge = Color(0xFFF04438), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFB9A3E8),
        success = Color(0xFF6CC596), warning = Color(0xFFF2B84B),
        overlay = Color(0xFFFFF8F0), scrim = Color(0xFF000000), osdScrimTop = Color(0xE0000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF1C1411), ambientB = Color(0xFF120F0D), glow = Color(0xFFFF6A3D), glowSoft = Color(0xFF4A2014),
        accentLight = Color(0xFFFFC2A8), accentDeep = Color(0xFFB8401C),
    )

    /** Teal on cool graphite, ring focus (thick ring, the card keeps its colour). */
    val ClassicTeal = ThemeTokens(
        id = "classic_teal", name = "Classic Teal",
        background = Color(0xFF0A0D0E), surface = Color(0xFF141A1C), surfaceElevated = Color(0xFF1C2427), surfaceGlass = Color(0xEB141A1C),
        borderSubtle = Color(0xFF263033),
        primary = Color(0xFF00B4D8), onPrimary = Color(0xFF00222A), secondaryAccent = Color(0xFF5EA8FF),
        focusStyle = FocusStyle.RING, focusRing = Color(0xFF00B4D8), focusRingWidth = 3.dp,
        focusFill = Color(0xFFE6FAFF), onFocusFill = Color(0xFF00222A), onFocusFillMuted = Color(0xFF2F4A55),
        textPrimary = Color(0xFFF1F5F9), textSecondary = Color(0xFF9AA8BC), textDisabled = Color(0xFF66758B), textOnArt = Color(0xFFCBD5E1),
        unfocusedAlpha = 0.65f, pastProgramDim = 0.4f,
        liveBadge = Color(0xFFEF4444), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFA78BFA),
        success = Color(0xFF34D399), warning = Color(0xFFFBBF24),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xDD000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF0C1A1C), ambientB = Color(0xFF101618), glow = Color(0xFF00B4D8), glowSoft = Color(0xFF0E3A4A),
        accentLight = Color(0xFFB3F0FF), accentDeep = Color(0xFF00708A),
    )

    /**
     * Pure black for OLED panels: white, high-contrast rings, muted accents and no large bright areas, so nothing
     * bright stays in one place long enough to mark the panel.
     */
    val OledBlack = ThemeTokens(
        id = "oled_black", name = "OLED Black",
        background = Color(0xFF000000), surface = Color(0xFF0A0A0A), surfaceElevated = Color(0xFF141414), surfaceGlass = Color(0xEB0A0A0A),
        borderSubtle = Color(0xFF1F1F1F),
        primary = Color(0xFF7AA7D9), onPrimary = Color(0xFF061626), secondaryAccent = Color(0xFF8FA8C8),
        focusStyle = FocusStyle.RING, focusRing = Color(0xFFFFFFFF), focusRingWidth = 3.dp,
        focusFill = Color(0xFFF2F2F2), onFocusFill = Color(0xFF000000), onFocusFillMuted = Color(0xFF3D3D3D),
        textPrimary = Color(0xFFE6E6E6), textSecondary = Color(0xFFA3A3A3), textDisabled = Color(0xFF737373), textOnArt = Color(0xFFD4D4D4),
        unfocusedAlpha = 0.6f, pastProgramDim = 0.4f,
        liveBadge = Color(0xFFE5484D), recordingBadge = Color(0xFFE5484D), catchupBadge = Color(0xFF9D8FD6),
        success = Color(0xFF4CAF7D), warning = Color(0xFFD9A93A),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xE6000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF000000), ambientB = Color(0xFF050505), glow = Color(0xFF3A4A5E), glowSoft = Color(0xFF101418),
        accentLight = Color(0xFFC9DCF2), accentDeep = Color(0xFF2D4A6B),
    )

    /** Navy surfaces and a cool blue accent, light focused fill. */
    val MidnightBlue = ThemeTokens(
        id = "midnight_blue", name = "Midnight Blue",
        background = Color(0xFF0A1128), surface = Color(0xFF111C3D), surfaceElevated = Color(0xFF18264F), surfaceGlass = Color(0xEB111C3D),
        borderSubtle = Color(0xFF23345F),
        primary = Color(0xFF4F8DFF), onPrimary = Color(0xFF061433), secondaryAccent = Color(0xFF8DB4FF),
        focusStyle = FocusStyle.FILL, focusRing = Color(0xFF7FB2FF), focusRingWidth = 2.dp,
        focusFill = Color(0xFFEAF1FF), onFocusFill = Color(0xFF0A1128), onFocusFillMuted = Color(0xFF34477A),
        textPrimary = Color(0xFFEEF3FF), textSecondary = Color(0xFFA5B6DB), textDisabled = Color(0xFF7183AD), textOnArt = Color(0xFFD3DDF5),
        unfocusedAlpha = 0.65f, pastProgramDim = 0.42f,
        liveBadge = Color(0xFFF05252), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFB59CFF),
        success = Color(0xFF3DD6A3), warning = Color(0xFFFACC6B),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xDD000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF101C46), ambientB = Color(0xFF1A1A44), glow = Color(0xFF4F8DFF), glowSoft = Color(0xFF233C80),
        accentLight = Color(0xFFC7DBFF), accentDeep = Color(0xFF1E4FB8),
    )

    /** Warm dark browns with an amber accent: easier on the eyes at night. */
    val AmberWarmth = ThemeTokens(
        id = "amber_warmth", name = "Amber Warmth",
        background = Color(0xFF14100A), surface = Color(0xFF201A12), surfaceElevated = Color(0xFF2A2218), surfaceGlass = Color(0xEB201A12),
        borderSubtle = Color(0xFF3A2F20),
        primary = Color(0xFFFFB703), onPrimary = Color(0xFF1F1600), secondaryAccent = Color(0xFFF4A261),
        focusStyle = FocusStyle.RING, focusRing = Color(0xFFFFB703), focusRingWidth = 3.dp,
        focusFill = Color(0xFFFFF4D6), onFocusFill = Color(0xFF1F1600), onFocusFillMuted = Color(0xFF5C4A1F),
        textPrimary = Color(0xFFFAF3E8), textSecondary = Color(0xFFCDBDA3), textDisabled = Color(0xFF907E63), textOnArt = Color(0xFFEDE2D0),
        unfocusedAlpha = 0.65f, pastProgramDim = 0.42f,
        liveBadge = Color(0xFFF2545B), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFC4A1FF),
        success = Color(0xFF6CCB8A), warning = Color(0xFFFFB703),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xDD000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF241A0C), ambientB = Color(0xFF2A160E), glow = Color(0xFFFFB703), glowSoft = Color(0xFF5A3F08),
        accentLight = Color(0xFFFFE3A1), accentDeep = Color(0xFFB37F00),
    )

    /** Near-black with a phosphor-green accent. */
    val MatrixGreen = ThemeTokens(
        id = "matrix_green", name = "Matrix Green",
        background = Color(0xFF050A06), surface = Color(0xFF0C140E), surfaceElevated = Color(0xFF132017), surfaceGlass = Color(0xEB0C140E),
        borderSubtle = Color(0xFF1C2E21),
        primary = Color(0xFF22C55E), onPrimary = Color(0xFF03140A), secondaryAccent = Color(0xFF5EEAD4),
        focusStyle = FocusStyle.RING, focusRing = Color(0xFF4ADE80), focusRingWidth = 3.dp,
        focusFill = Color(0xFFE8FBEE), onFocusFill = Color(0xFF03140A), onFocusFillMuted = Color(0xFF2E5238),
        textPrimary = Color(0xFFE6F5EA), textSecondary = Color(0xFFA0C4A9), textDisabled = Color(0xFF668A70), textOnArt = Color(0xFFD2EAD9),
        unfocusedAlpha = 0.65f, pastProgramDim = 0.42f,
        liveBadge = Color(0xFFF05252), recordingBadge = Color(0xFFF43F5E), catchupBadge = Color(0xFFA78BFA),
        success = Color(0xFF4ADE80), warning = Color(0xFFFACC15),
        overlay = Color(0xFFFFFFFF), scrim = Color(0xFF000000), osdScrimTop = Color(0xDD000000), osdScrimBottom = Color(0xFF000000),
        ambientA = Color(0xFF07160C), ambientB = Color(0xFF0B1A14), glow = Color(0xFF22C55E), glowSoft = Color(0xFF0E3A1E),
        accentLight = Color(0xFFBBF7D0), accentDeep = Color(0xFF15803D),
    )

    val all: List<ThemeTokens> get() = listOf(Lumen, ClassicTeal, OledBlack, MidnightBlue, AmberWarmth, MatrixGreen)

    fun byId(id: String?): ThemeTokens = all.firstOrNull { it.id == id } ?: Lumen
}
