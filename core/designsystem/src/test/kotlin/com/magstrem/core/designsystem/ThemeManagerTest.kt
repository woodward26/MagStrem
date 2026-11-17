package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.AccentSource
import com.magstrem.core.model.AppearanceSettings
import com.magstrem.core.model.ChannelRowDensity
import com.magstrem.core.model.HomeRowDensity
import com.magstrem.core.model.NightMode
import com.magstrem.core.model.OsdBackdrop
import com.magstrem.core.model.OsdInfo
import com.magstrem.core.model.OsdPosition
import org.junit.Test

class ThemeManagerTest {
    private val tricky = listOf(0x101830L, 0x000000L, 0xFFFFFFL, 0xFFFF00L, 0x3B0A45L, 0x0B0F19L, 0x808080L)

    @Test fun `every custom accent on every preset stays readable`() {
        ThemePresets.all.forEach { base ->
            (AccentSwatches + tricky).forEach { hex ->
                val r = ThemeManager.withAccent(base, Color(0xFF000000L or hex))
                val t = r.tokens
                val what = "${base.id} #%06X".format(hex)
                assertWithMessage("$what accent on background").that(Contrast.ratio(t.primary, t.background)).isAtLeast(Contrast.BODY)
                assertWithMessage("$what ring on surface").that(Contrast.ratio(t.focusRing, t.surface)).isAtLeast(Contrast.NON_TEXT)
                assertWithMessage("$what text on accent").that(Contrast.ratio(t.onPrimary, t.primary)).isAtLeast(Contrast.BODY)
                // Only the accent changes: surfaces and text are the theme's.
                assertThat(t.background).isEqualTo(base.background)
                assertThat(t.textPrimary).isEqualTo(base.textPrimary)
            }
        }
    }

    @Test fun `an unreadable accent is replaced by the nearest readable shade, and says so`() {
        val navy = ThemeManager.withAccent(ThemePresets.Lumen, Color(0xFF101830))
        assertThat(navy.adjusted).isTrue()
        assertThat(Contrast.ratio(navy.applied, ThemePresets.Lumen.background)).isAtLeast(Contrast.BODY)
        val sky = ThemeManager.withAccent(ThemePresets.Lumen, ThemePresets.Lumen.primary)
        assertThat(sky.adjusted).isFalse()
        assertThat(sky.applied.toArgb()).isEqualTo(ThemePresets.Lumen.primary.toArgb())
    }

    @Test fun `resolve applies preset, custom accent and extra contrast`() {
        assertThat(ThemeManager.resolve(AppearanceSettings.Default)).isEqualTo(ThemePresets.Lumen)
        assertThat(ThemeManager.resolve(AppearanceSettings(themeId = "oled_black")).background).isEqualTo(Color(0xFF000000))
        assertThat(ThemeManager.resolve(AppearanceSettings(themeId = "nope"))).isEqualTo(ThemePresets.Lumen)
        val custom = ThemeManager.resolve(AppearanceSettings(themeId = "matrix_green", accent = AccentSource.Custom(0xFF4D5E)))
        assertThat(custom.background).isEqualTo(ThemePresets.MatrixGreen.background)
        assertThat(custom.primary).isNotEqualTo(ThemePresets.MatrixGreen.primary)
        val extra = ThemeManager.resolve(AppearanceSettings(nightMode = NightMode.FORCE_ON))
        assertThat(extra.focusRingWidth).isGreaterThan(ThemePresets.Lumen.focusRingWidth)
        assertThat(Contrast.ratio(extra.textSecondary, extra.surface)).isGreaterThan(Contrast.ratio(ThemePresets.Lumen.textSecondary, ThemePresets.Lumen.surface))
        assertThat(ThemeManager.resolve(AppearanceSettings(nightMode = NightMode.FOLLOW_SYSTEM), systemNight = true).id).endsWith("+contrast")
        assertThat(ThemeManager.resolve(AppearanceSettings(nightMode = NightMode.FOLLOW_SYSTEM), systemNight = false)).isEqualTo(ThemePresets.Lumen)
        // The extra-contrast variants keep every rule too.
        ThemePresets.all.map(ThemeManager::extraContrast).forEach { t ->
            assertWithMessage(t.id).that(Contrast.ratio(t.textSecondary, t.surfaceElevated)).isAtLeast(Contrast.BODY)
        }
    }

    @Test fun `artwork accents are gated - grey or surface-coloured art keeps the theme accent`() {
        val surface = ThemePresets.Lumen.surface.toArgb()
        assertThat(AccentColor.gated(0xFF808080.toInt(), surface)).isNull()            // grey
        assertThat(AccentColor.gated(0xFF151C2D.toInt(), surface)).isNull()            // about the surface itself
        assertThat(AccentColor.gated(0xFFE0402A.toInt(), surface)).isNotNull()         // vivid red
    }

    @Test fun `previewing a theme is scoped and confirm or cancel ends it at once`() {
        val s = ThemePreviewSession()
        assertThat(s.previewing).isNull()
        s.hover(ThemePresets.AmberWarmth)
        assertThat(s.previewing).isEqualTo(ThemePresets.AmberWarmth)
        assertThat(ActiveTheme.tokens).isEqualTo(ThemePresets.Lumen) // the app's theme is untouched while previewing
        s.cancel()
        assertThat(s.previewing).isNull()
        s.hover(ThemePresets.OledBlack)
        assertThat(s.confirm()).isEqualTo(ThemePresets.OledBlack)
        assertThat(s.previewing).isNull()
    }

    @Test fun `appearance settings survive a round trip, and damage falls back to the defaults`() {
        val a = AppearanceSettings(
            themeId = "amber_warmth", accent = AccentSource.Custom(0x12ABEF), nightMode = NightMode.FOLLOW_SYSTEM,
            channelRows = ChannelRowDensity.POSTER, homeRows = HomeRowDensity.SIX_UP, osdPosition = OsdPosition.TOP,
            osdBackdrop = OsdBackdrop.STRONG, osdInfo = OsdInfo(audioCodec = false, resolution = true, bitrate = true, clock = false, catchupTag = true),
            fontScale = 1.1f, parallax = false,
        )
        assertThat(AppearanceSettings.decode(a.encode())).isEqualTo(a)
        assertThat(AppearanceSettings.decode(AppearanceSettings(accent = AccentSource.FromArtwork).encode()).accent).isEqualTo(AccentSource.FromArtwork)
        assertThat(AppearanceSettings.decode(null)).isEqualTo(AppearanceSettings.Default)
        assertThat(AppearanceSettings.decode("theme=;rows=HUGE;font=9;osdinfo=12")).isEqualTo(AppearanceSettings.Default.copy(fontScale = 1.25f))
    }
}

class ParallaxGateTest {
    @Test fun `parallax is on by default, only for layered art, and never on a low-memory TV`() {
        com.google.common.truth.Truth.assertThat(com.magstrem.core.model.AppearanceSettings.Default.parallax).isTrue()
        com.google.common.truth.Truth.assertThat(Parallax.applies(enabled = true, layers = 2, lowMemory = false)).isTrue()
        com.google.common.truth.Truth.assertThat(Parallax.applies(enabled = true, layers = 1, lowMemory = false)).isFalse() // a single picture never shifts
        com.google.common.truth.Truth.assertThat(Parallax.applies(enabled = true, layers = 2, lowMemory = true)).isFalse()
        com.google.common.truth.Truth.assertThat(Parallax.applies(enabled = false, layers = 2, lowMemory = false)).isFalse()
        com.google.common.truth.Truth.assertThat(Parallax.isLowMemory(isLowRamDevice = false, totalBytes = 1_536L * 1024 * 1024)).isTrue() // 1.5 GB
        com.google.common.truth.Truth.assertThat(Parallax.isLowMemory(isLowRamDevice = false, totalBytes = 4L * 1024 * 1024 * 1024)).isFalse()
        com.google.common.truth.Truth.assertThat(Parallax.isLowMemory(isLowRamDevice = true, totalBytes = 4L * 1024 * 1024 * 1024)).isTrue()
        com.google.common.truth.Truth.assertThat(Parallax.layersOf("poster", null)).isEqualTo(1)
        com.google.common.truth.Truth.assertThat(Parallax.layersOf("poster", "logo")).isEqualTo(2)
    }
}
