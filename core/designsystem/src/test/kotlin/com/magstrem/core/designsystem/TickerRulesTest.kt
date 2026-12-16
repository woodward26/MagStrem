package com.magstrem.core.designsystem

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.TickerOpacity
import org.junit.Test

/**
 * The ticker stays readable however see-through it is set: over the app's own screens, and over a channel playing
 * full screen whatever the picture shows, down to a white frame (an ice rink, a snooker table).
 */
class TickerRulesTest {
    private val pictures = listOf("white" to Color.White, "light grey" to Color(0.75f, 0.75f, 0.75f), "mid grey" to Color(0.5f, 0.5f, 0.5f), "black" to Color.Black)

    @Test fun `see-through ticker text reads over any picture in every theme`() {
        ThemePresets.all.forEach { t ->
            TickerOpacity.entries.filter { it != TickerOpacity.SOLID }.forEach { o ->
                for ((pn, picture) in pictures) {
                    val strip = Contrast.over(TickerColors.strip(t, o), picture)
                    val at = "${t.id}, ${o.label} over $pn"
                    assertWithMessage("$at: teams and scores").that(Contrast.ratio(t.textPrimary, strip)).isAtLeast(Contrast.BODY)
                    assertWithMessage("$at: clock, final, kick-off").that(Contrast.ratio(t.textPrimary.copy(alpha = TickerColors.SECONDARY), strip)).isAtLeast(Contrast.BODY)
                    assertWithMessage("$at: the beaten team").that(Contrast.ratio(t.textPrimary.copy(alpha = TickerColors.BEATEN), strip)).isAtLeast(Contrast.LARGE)
                }
            }
            // The LIVE badge is solid: the same on any picture.
            assertWithMessage("${t.id}: LIVE badge").that(Contrast.ratio(t.textPrimary, t.liveBadge)).isAtLeast(Contrast.NON_TEXT)
        }
    }

    @Test fun `the solid ticker keeps the theme's own rules`() {
        ThemePresets.all.forEach { t ->
            val strip = TickerColors.strip(t, TickerOpacity.SOLID)
            assertWithMessage(t.id).that(strip.alpha).isEqualTo(1f)
            assertWithMessage("${t.id}: text").that(Contrast.ratio(t.textPrimary, strip)).isAtLeast(Contrast.BODY)
            assertWithMessage("${t.id}: secondary").that(Contrast.ratio(t.textSecondary, strip)).isAtLeast(Contrast.BODY)
        }
    }

    @Test fun `each step is more see-through than the last, and none is more see-through than 65 percent`() {
        val alphas = TickerOpacity.entries.map { it.alpha }
        assertWithMessage("$alphas").that(alphas).isInStrictOrder(Comparator.reverseOrder<Float>())
        assertWithMessage("$alphas").that(alphas.min()).isAtLeast(0.65f)
    }
}
