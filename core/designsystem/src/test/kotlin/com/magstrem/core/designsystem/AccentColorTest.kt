package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AccentColorTest {
    private val background = 0xFF07090F.toInt()

    @Test fun `hsl round trip`() {
        listOf(0xFFFF0000.toInt(), 0xFF336699.toInt(), 0xFF7CE38B.toInt()).forEach { c ->
            val (h, s, l) = AccentColor.toHsl(c)
            val back = AccentColor.fromHsl(h, s, l)
            for (shift in listOf(16, 8, 0)) assertThat(Math.abs(((back shr shift) and 0xFF) - ((c shr shift) and 0xFF))).isAtMost(2)
        }
    }

    @Test fun `accents from dark, grey or neon artwork stay legible on the background`() {
        listOf(0xFF101820.toInt(), 0xFF202020.toInt(), 0xFF00FF00.toInt(), 0xFFFFFFF0.toInt(), 0xFF3B0A45.toInt()).forEach { sampled ->
            val accent = AccentColor.readable(sampled)
            assertThat(AccentColor.contrast(accent, background)).isAtLeast(4.5) // WCAG AA for text
        }
    }
}
