package com.magstrem.core.designsystem

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The design system's hard rules, for every preset: contrast, focus channels, ring width, type minimums. */
class ThemeRulesTest {
    @Test fun `every preset meets the contrast rules`() {
        ThemePresets.all.forEach { t ->
            val surfaces = listOf("background" to t.background, "surface" to t.surface, "surfaceElevated" to t.surfaceElevated)
            for ((sn, s) in surfaces) {
                for ((tn, c) in listOf("textPrimary" to t.textPrimary, "textSecondary" to t.textSecondary)) {
                    assertWithMessage("${t.id}: $tn on $sn").that(Contrast.ratio(c, s)).isAtLeast(Contrast.BODY)
                }
                assertWithMessage("${t.id}: textDisabled on $sn").that(Contrast.ratio(t.textDisabled, s)).isAtLeast(Contrast.LARGE)
            }
            for ((sn, s) in surfaces.take(2)) assertWithMessage("${t.id}: focusRing on $sn").that(Contrast.ratio(t.focusRing, s)).isAtLeast(Contrast.NON_TEXT)
            assertWithMessage("${t.id}: onFocusFill").that(Contrast.ratio(t.onFocusFill, t.focusFill)).isAtLeast(Contrast.BODY)
            assertWithMessage("${t.id}: onFocusFillMuted").that(Contrast.ratio(t.onFocusFillMuted, t.focusFill)).isAtLeast(Contrast.BODY)
            assertWithMessage("${t.id}: onPrimary on primary").that(Contrast.ratio(t.onPrimary, t.primary)).isAtLeast(Contrast.BODY)
            assertWithMessage("${t.id}: textPrimary on glass over black").that(Contrast.ratio(t.textPrimary, Contrast.over(t.surfaceGlass, t.scrim))).isAtLeast(Contrast.BODY)
            for ((bn, b) in listOf("live" to t.liveBadge, "recording" to t.recordingBadge, "catchup" to t.catchupBadge)) {
                assertWithMessage("${t.id}: $bn badge on background").that(Contrast.ratio(b, t.background)).isAtLeast(Contrast.NON_TEXT)
            }
            // Ended programmes are dimmed with alpha: still readable at a distance.
            assertWithMessage("${t.id}: dimmed past text").that(Contrast.ratio(t.textPrimary.copy(alpha = t.pastProgramDim), t.surface)).isAtLeast(Contrast.LARGE)
        }
    }

    @Test fun `focused text and icons are readable on what a focused item actually shows`() {
        // Ring themes keep the item's own dark background (plus a light wash); fill themes paint the focus fill. The
        // sidebar's icons went black on black on OLED Black when the fill colour's text was used on a ring theme.
        ThemePresets.all.forEach { t ->
            val wash = t.overlay.copy(alpha = FocusSpec.brightness(FocusVisualState.FOCUSED))
            val behind = if (t.focusStyle == FocusStyle.FILL) listOf("focusFill" to t.focusFill)
            else listOf("background" to t.background, "surface" to t.surface, "glass" to Contrast.over(t.surfaceGlass, t.background))
                .map { (n, c) -> n to Contrast.over(wash, c) }
            for ((n, c) in behind) {
                assertWithMessage("${t.id}: focused text on $n").that(Contrast.ratio(t.focusedContent, c)).isAtLeast(Contrast.BODY)
                assertWithMessage("${t.id}: focused secondary text on $n").that(Contrast.ratio(t.focusedContentMuted, c)).isAtLeast(Contrast.LARGE)
            }
        }
    }

    @Test fun `every focus state changes at least two visual channels, never colour alone`() {
        ThemePresets.all.forEach { t ->
            FocusVisualState.entries.filter { it != FocusVisualState.UNFOCUSED }.forEach { state ->
                val ch = FocusSpec.channels(state, t)
                assertWithMessage("${t.id} $state: $ch").that(ch.size).isAtLeast(2)
            }
        }
    }

    @Test fun `focus rings are at least two dp and idle borders never stand in for focus`() {
        ThemePresets.all.forEach { t ->
            assertWithMessage(t.id).that(t.focusRingWidth.value).isAtLeast(2f)
            for (s in listOf(FocusVisualState.FOCUSED, FocusVisualState.FOCUSED_SELECTED, FocusVisualState.PRESSED, FocusVisualState.PLAYING, FocusVisualState.RECORDING)) {
                assertWithMessage("${t.id} $s").that(FocusSpec.borderWidth(s, t).value).isAtLeast(2f)
            }
        }
        assertWithMessage("idle border").that(FocusSpec.IdleBorder).isLessThan(2.dp)
    }

    @Test fun `focus scales stay in the Apple TV range and press sinks`() {
        assertWithMessage("card").that(FocusSpec.scale(FocusVisualState.FOCUSED)).isIn(com.google.common.collect.Range.closed(1.05f, 1.10f))
        assertWithMessage("selected").that(FocusSpec.scale(FocusVisualState.FOCUSED_SELECTED)).isWithin(0.001f).of(1.10f)
        assertWithMessage("pressed").that(FocusSpec.scale(FocusVisualState.PRESSED)).isWithin(0.001f).of(0.98f)
        assertWithMessage("animation").that(FocusSpec.ANIM_MS).isAtMost(120)
    }

    @Test fun `type scale minimums`() {
        val ty = MagTypography
        val all = mapOf(
            "displayLarge" to ty.displayLarge, "displayMedium" to ty.displayMedium, "displaySmall" to ty.displaySmall,
            "headlineLarge" to ty.headlineLarge, "headlineMedium" to ty.headlineMedium, "headlineSmall" to ty.headlineSmall,
            "titleLarge" to ty.titleLarge, "titleMedium" to ty.titleMedium, "titleSmall" to ty.titleSmall,
            "bodyLarge" to ty.bodyLarge, "bodyMedium" to ty.bodyMedium, "bodySmall" to ty.bodySmall,
            "labelLarge" to ty.labelLarge, "labelMedium" to ty.labelMedium, "labelSmall" to ty.labelSmall,
            "Tag" to MagType.Tag, "Badge" to MagType.Badge, "Section" to MagType.Section,
        )
        all.forEach { (name, st) ->
            assertWithMessage("$name size").that(st.fontSize.value).isAtLeast(12f)
            assertWithMessage("$name weight").that(st.fontWeight!!.weight).isAtLeast(FontWeight.Medium.weight)
        }
        listOf("titleLarge", "titleMedium", "titleSmall").forEach { assertWithMessage("$it is a title").that(all.getValue(it).fontSize.value).isAtLeast(16f) }
        // Primary labels: channel names (bodyMedium) and guide programme titles (labelMedium).
        listOf("bodyMedium", "labelMedium", "labelLarge").forEach { assertWithMessage("$it is a primary label").that(all.getValue(it).fontSize.value).isAtLeast(14f) }
        assertWithMessage("scaled sizes are floored").that(MagType.atLeast(androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)).value).isEqualTo(12f)
    }
}
