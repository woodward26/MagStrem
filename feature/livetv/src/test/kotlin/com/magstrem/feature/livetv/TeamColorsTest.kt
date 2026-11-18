package com.magstrem.feature.livetv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.designsystem.Contrast
import org.junit.Test

/** Team colours for Fan View: real colours from the data, safe fallbacks, clash and contrast handling. */
class TeamColorsTest {
    private val panel = Color.Black // darker than any theme's panel: the strictest case for dark colours
    private val homeFallback = Color.Yellow
    private val awayFallback = Color.Cyan

    private fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)

    @Test fun `Lakers at Pistons - purple and blue, as published, told apart`() {
        // Colours from the recorded ESPN summary (see EspnDetailTest).
        val p = TeamColors.paints("#1d428a", "#552583", "#c8102e", "#fdb927", panel, homeFallback, awayFallback)
        assertThat(hex(p.home.fill)).isEqualTo("#1d428a")
        assertThat(hex(p.away.fill)).isEqualTo("#552583")
        assertThat(TeamColors.deltaE(p.home.fill, p.away.fill)).isAtLeast(TeamColors.CLASH_DELTA_E)
        assertThat(p.home.onFill).isEqualTo(Color.White)
        assertThat(p.away.onFill).isEqualTo(Color.White)
    }

    @Test fun `missing or invalid colours fall back to the theme accents`() {
        val p = TeamColors.paints(null, "not-a-colour", null, "#12", panel, homeFallback, awayFallback)
        assertThat(p.home.fill).isEqualTo(homeFallback)
        assertThat(p.away.fill).isEqualTo(awayFallback)
        assertThat(TeamColors.parse("#zzzzzz")).isNull()
        assertThat(TeamColors.parse("552583")).isEqualTo(TeamColors.parse("#552583"))
    }

    @Test fun `two blues - the away team changes to its second colour`() {
        // TOR (#134a8e) hosting LAD (#005a9c, second colour white): from the recorded World Series game.
        val p = TeamColors.paints("#134a8e", "#005a9c", "#6cace5", "#ffffff", panel, homeFallback, awayFallback)
        assertThat(hex(p.home.fill)).isEqualTo("#134a8e")
        assertThat(hex(p.away.fill)).isEqualTo("#ffffff")
        assertThat(p.away.onFill).isEqualTo(Color.Black) // dark text on the white disc
    }

    @Test fun `a colour too dark for the panel keeps its hue and gets an outline, as does white on the ice`() {
        val navy = TeamColors.parse("#002d62")!! // Winnipeg
        assertThat(Contrast.ratio(navy, panel)).isLessThan(TeamColors.MIN_SURFACE_RATIO)
        val onPanel = TeamColors.paint(navy, panel)
        assertThat(onPanel.fill).isEqualTo(navy)
        assertThat(onPanel.ring).isNotNull()
        assertThat(Contrast.luminance(onPanel.ring!!.copy(alpha = 1f))).isGreaterThan(0.5) // a light outline on a dark panel
        val ice = Color(0.91f, 0.93f, 0.96f)
        val white = TeamColors.paint(Color.White, ice)
        assertThat(white.ring).isNotNull()
        assertThat(Contrast.luminance(white.ring!!.copy(alpha = 1f))).isLessThan(0.5) // a dark outline on the ice
        assertThat(TeamColors.paint(TeamColors.parse("#c8102e")!!, panel).ring).isNull() // a strong red needs none
    }
}
