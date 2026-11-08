package com.magstrem.core.common.artwork

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

class PosterAnalyzerTest {
    private val w = 54
    private val h = 81

    /** Synthetic poster: flat dark sky, a detailed bright "subject" in a region, optional noise elsewhere. */
    private fun poster(subjectX: IntRange, subjectY: IntRange, background: Int = 0xFF202838.toInt(), brightTop: Boolean = false): IntArray {
        val rnd = Random(1)
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            when {
                x in subjectX && y in subjectY -> if ((x + y) % 2 == 0) 0xFFF0C080.toInt() else (0xFF000000.toInt() or rnd.nextInt(0x00FFFFFF))
                brightTop && y < h * 0.18 -> 0xFFF5F5F0.toInt()
                else -> background
            }
        }
    }

    @Test fun `focal box follows the subject and badges avoid it`() {
        // Subject in the upper-right: badges must not go top-end.
        val l = PosterAnalyzer.analyze(poster(30 until 52, 4 until 40), w, h)
        assertThat(l.focal.left).isGreaterThan(0.4f) // subject starts at 0.56; a small halo is the safe side
        assertThat(l.focal.bottom).isLessThan(0.6f)
        assertThat(l.badgeCorner).isNotEqualTo(Corner.TOP_END)
        assertThat(l.logoAtTop).isFalse() // the calm band is the bottom

        // Centred subject: conventional top-end corner, logo at the calmer top.
        val c = PosterAnalyzer.analyze(poster(14 until 40, 30 until 70), w, h)
        assertThat(c.badgeCorner).isEqualTo(Corner.TOP_END)
        assertThat(c.focal.left).isGreaterThan(0.2f)
        assertThat(c.focal.right).isLessThan(0.8f)
    }

    @Test fun `scrim only where white text would be unreadable`() {
        val dark = PosterAnalyzer.analyze(poster(14 until 40, 30 until 70), w, h)
        assertThat(dark.badgeScrimAlpha).isEqualTo(0f) // white on #202838 already passes 4.5:1
        val bright = PosterAnalyzer.analyze(poster(14 until 40, 30 until 70, brightTop = true), w, h)
        assertThat(bright.logoAtTop || bright.badgeCorner.name.startsWith("TOP")).isTrue()
        // White on near-white needs a strong scrim; after it the contrast must reach 4.5:1.
        val lum = PosterAnalyzer.luminance(0xFFF5F5F0.toInt())
        val alpha = PosterAnalyzer.scrimFor(FloatArray(100) { lum }, 10, 10, Box(0f, 0f, 1f, 1f))
        assertThat(alpha).isGreaterThan(0.5f)
        assertThat(PosterAnalyzer.contrastWithWhite(lum * (1 - alpha))).isAtLeast(4.49f)
    }

    @Test fun `contrast maths matches WCAG`() {
        assertThat(PosterAnalyzer.contrastWithWhite(PosterAnalyzer.luminance(0xFF000000.toInt()))).isWithin(0.01f).of(21f)
        assertThat(PosterAnalyzer.contrastWithWhite(PosterAnalyzer.luminance(0xFF767676.toInt()))).isWithin(0.05f).of(4.54f)
    }
}
