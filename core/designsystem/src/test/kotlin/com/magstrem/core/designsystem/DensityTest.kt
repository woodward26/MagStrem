package com.magstrem.core.designsystem

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.GuideDensity
import com.magstrem.core.model.GuideLook
import com.magstrem.core.model.GuideRowSize
import com.magstrem.core.model.HomeRowDensity
import org.junit.Test

class DensityTest {
    /** Home's content width at 1080p: 960 dp screen − 56 dp rail − 35 dp start − 48 dp safe area. */
    private val shelf = (960 - 56 - 35 - 48).dp

    @Test fun `shelf cards fill the row exactly - four, six, or posters`() {
        for (d in HomeRowDensity.entries) for (k in ShelfCard.entries) {
            val n = ShelfSizing.perRow(k, d)
            val w = ShelfSizing.width(k, d, shelf)
            assertThat((w * n + ShelfSizing.Gap * (n - 1)).value).isWithin(0.5f).of(shelf.value)
        }
        assertThat(ShelfSizing.perRow(ShelfCard.WIDE, HomeRowDensity.SIX_UP)).isEqualTo(6)
        assertThat(ShelfSizing.perRow(ShelfCard.WIDE, HomeRowDensity.FOUR_UP)).isEqualTo(4)
        // Netflix lineage: the default is the larger artwork.
        assertThat(ShelfSizing.width(ShelfCard.WIDE, HomeRowDensity.FOUR_UP, shelf)).isGreaterThan(ShelfSizing.width(ShelfCard.WIDE, HomeRowDensity.SIX_UP, shelf))
        assertThat(ShelfSizing.height(ShelfCard.POSTER, 100.dp)).isEqualTo(150.dp)
    }

    @Test fun `guide density is its own setting, with title lines to match`() {
        assertThat(GuideLook(rowSize = GuideRowSize.COMPACT).density).isEqualTo(GuideDensity.DENSE)
        assertThat(GuideLook(rowSize = GuideRowSize.STANDARD).titleLines).isEqualTo(1)
        assertThat(GuideLook(rowSize = GuideRowSize.LARGE).density).isEqualTo(GuideDensity.COMFORTABLE)
        assertThat(GuideLook(rowSize = GuideRowSize.EXTRA_LARGE).titleLines).isEqualTo(2)
        // Dense never shrinks text below the minimum, whatever the guide text size.
        assertThat(MagType.atLeast(androidx.compose.ui.unit.TextUnit(13f * 0.88f, androidx.compose.ui.unit.TextUnitType.Sp)).value).isAtLeast(12f)
    }
}
