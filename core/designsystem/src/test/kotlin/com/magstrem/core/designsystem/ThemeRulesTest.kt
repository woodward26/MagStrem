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

    @Test fun `programme colours in the guide keep its text, badges and live scores readable in every theme`() {
        ThemePresets.all.forEach { t ->
            // A guide cell: the theme's light wash over whatever is behind the grid, then the faint kind colour.
            for ((bn, behind) in listOf("background" to t.background, "surface" to t.surface, "surfaceElevated" to t.surfaceElevated)) {
                val cell = Contrast.over(t.overlay.copy(alpha = 0.06f), behind)
                com.magstrem.core.model.ProgrammeType.entries.forEach { type ->
                    val hue = ProgrammeTypePalette.of(type)
                    val tinted = Contrast.over(hue.copy(alpha = ProgrammeTypePalette.TINT), cell)
                    val at = "${t.id}, ${type.name} on $bn"
                    assertWithMessage("$at: title").that(Contrast.ratio(t.textPrimary, tinted)).isAtLeast(7.0)
                    assertWithMessage("$at: times").that(Contrast.ratio(t.textPrimary.copy(alpha = ProgrammeTypePalette.SECONDARY_TEXT_ALPHA), tinted)).isAtLeast(Contrast.BODY)
                    // Badges and marks sit on a dark backing in a coloured programme: at least as readable as with the
                    // colours off, or 4.5:1 where they were already better than that (pure black leaves little to gain).
                    val backed = Contrast.over(t.scrim.copy(alpha = ProgrammeTypePalette.BADGE_BACKING), tinted)
                    for ((n, c) in listOf("LIVE" to t.liveBadge, "NEW" to t.primary, "REC" to t.recordingBadge, "sport dot" to t.liveBadge)) {
                        val today = Contrast.ratio(c, cell)
                        assertWithMessage("$at: $n badge").that(Contrast.ratio(c, backed)).isAtLeast(maxOf(Contrast.NON_TEXT, minOf(today, Contrast.BODY)))
                    }
                    // The score pill (white on a dark pill) and its red live dot.
                    val pill = Contrast.over(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f), tinted)
                    assertWithMessage("$at: score").that(Contrast.ratio(androidx.compose.ui.graphics.Color.White, pill)).isAtLeast(7.0)
                    assertWithMessage("$at: score dot").that(Contrast.ratio(t.liveBadge, pill)).isAtLeast(Contrast.NON_TEXT)
                    // Ended programmes fade as a whole: their title stays readable at a distance.
                    val faded = Contrast.over(tinted.copy(alpha = t.pastProgramDim), behind)
                    assertWithMessage("$at: ended title").that(Contrast.ratio(t.textPrimary.copy(alpha = t.pastProgramDim), faded)).isAtLeast(Contrast.LARGE)
                    // The edge stands out from the cell, so the kind reads even where the tint is faint.
                    assertWithMessage("$at: edge").that(Contrast.ratio(hue.copy(alpha = ProgrammeTypePalette.EDGE), cell)).isAtLeast(Contrast.NON_TEXT)
                }
            }
        }
    }

    @Test fun `no programme colour is close to the red of LIVE, so a score or live mark never blends in`() {
        fun hue(c: androidx.compose.ui.graphics.Color): Float {
            val max = maxOf(c.red, c.green, c.blue); val min = minOf(c.red, c.green, c.blue); val d = max - min
            if (d == 0f) return 0f
            val h = when (max) { c.red -> ((c.green - c.blue) / d) % 6f; c.green -> (c.blue - c.red) / d + 2f; else -> (c.red - c.green) / d + 4f } * 60f
            return if (h < 0) h + 360f else h
        }
        fun apart(a: Float, b: Float) = minOf(kotlin.math.abs(a - b), 360f - kotlin.math.abs(a - b))
        ThemePresets.all.forEach { t ->
            com.magstrem.core.model.ProgrammeType.entries.forEach { type ->
                assertWithMessage("${t.id}: ${type.name} vs live").that(apart(hue(ProgrammeTypePalette.of(type)), hue(t.liveBadge))).isAtLeast(25f)
            }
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
