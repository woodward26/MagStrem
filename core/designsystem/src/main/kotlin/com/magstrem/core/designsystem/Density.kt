package com.magstrem.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.magstrem.core.model.ChannelRowDensity
import com.magstrem.core.model.HomeRowDensity

/** Height of rows in the channel lists, from the viewer's setting (provided at the root). */
val LocalChannelRowDensity = staticCompositionLocalOf { ChannelRowDensity.STANDARD }

/** Cards per row on Home shelves, from the viewer's setting (provided at the root). */
val LocalHomeRowDensity = staticCompositionLocalOf { HomeRowDensity.FOUR_UP }

/** Width available to a shelf's cards (set by the shelf); null outside a sized shelf, where cards keep their own size. */
val LocalShelfWidth = staticCompositionLocalOf<Dp?> { null }

/** The kinds of card a shelf can hold. */
enum class ShelfCard { WIDE, POSTER }

/**
 * Card sizes on shelves (Netflix lineage: larger artwork, fewer clicks; ~6 per row as the dense option).
 * The width is chosen so exactly [perRow] cards fit in the shelf's width with the gaps between them.
 */
object ShelfSizing {
    val Gap = 11.dp

    fun perRow(kind: ShelfCard, density: HomeRowDensity): Int = when (kind) {
        ShelfCard.WIDE -> when (density) { HomeRowDensity.FOUR_UP -> 4; HomeRowDensity.SIX_UP -> 6; HomeRowDensity.POSTER -> 5 }
        ShelfCard.POSTER -> when (density) { HomeRowDensity.FOUR_UP -> 6; HomeRowDensity.SIX_UP -> 8; HomeRowDensity.POSTER -> 5 }
    }

    fun width(kind: ShelfCard, density: HomeRowDensity, available: Dp, gap: Dp = Gap): Dp {
        val n = perRow(kind, density)
        return (available - gap * (n - 1)) / n
    }

    /** Card height for its kind: 16:9-ish wide cards (220×124 originally), 2:3 posters. */
    fun height(kind: ShelfCard, width: Dp): Dp = when (kind) { ShelfCard.WIDE -> width * (124f / 220f); ShelfCard.POSTER -> width * 1.5f }
}

/** This card's width on a sized shelf, or [default] elsewhere. */
@Composable
@ReadOnlyComposable
fun shelfCardWidth(kind: ShelfCard, default: Dp): Dp =
    LocalShelfWidth.current?.let { ShelfSizing.width(kind, LocalHomeRowDensity.current, it) } ?: default
