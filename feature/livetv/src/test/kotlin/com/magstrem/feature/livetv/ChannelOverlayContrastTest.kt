package com.magstrem.feature.livetv

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.designsystem.Contrast
import com.magstrem.core.designsystem.ThemePresets
import org.junit.Test

/**
 * The channel list's text stays readable over the brightest possible picture: a pure white frame under the scrim, in
 * every theme. Primary and secondary text must reach 4.5:1 on the groups (95 %) and channels (85 %) panes, on a row
 * card (elevated surface at 40 % on top), and in the glass info card over the picture side (20 % scrim).
 */
class ChannelOverlayContrastTest {
    private val brightest = Color.White

    @Test fun `text over the scrim reaches 4_5 to 1 over a white frame in every theme`() {
        for (t in ThemePresets.all) {
            val groups = Contrast.over(t.background.copy(alpha = OverlayScrim.GROUPS), brightest)
            val channels = Contrast.over(t.background.copy(alpha = OverlayScrim.CHANNELS), brightest)
            val row = Contrast.over(t.surfaceElevated.copy(alpha = 0.4f), channels)
            val picture = Contrast.over(t.background.copy(alpha = OverlayScrim.PICTURE), brightest)
            val card = Contrast.over(t.surfaceGlass, picture)
            for ((where, bg) in listOf("groups" to groups, "channels" to channels, "row" to row, "info card" to card)) {
                for ((what, fg) in listOf("primary" to t.textPrimary, "secondary" to t.textSecondary)) {
                    val r = Contrast.ratio(fg, bg)
                    assertWithMessage("${t.name}: $what text on the $where is %.2f:1".format(r)).that(r).isAtLeast(Contrast.BODY)
                }
            }
        }
    }
}
