package com.magstrem.core.designsystem

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The spacing grid, in dp of the 960×540 dp TV screen.
 *
 * Safe area (Apple TV, and the Compose for TV guidance): focusable content and text stay at least
 * [SafeHorizontal] from the left and right edges and [SafeVertical] from the top and bottom, because many TVs
 * still crop the picture's edges. Backgrounds and artwork may run to the edge. Most TVs today show the whole
 * picture, so by default screens use the whole width ([ScreenEdges]); the margins come back with that switched off.
 */
object Spacing {
    /**
     * Space kept from the left and right screen edges. With the whole width in use ([ScreenEdges.fullWidth], the
     * default) only enough for a focused card to grow without being cut off; otherwise the TV-safe margin.
     */
    val SafeHorizontal: Dp get() = if (ScreenEdges.fullWidth) ScreenEdges.EDGE else 48.dp
    val SafeVertical = 24.dp

    /** Where rows of cards start from the screen's left. */
    val ContentStart: Dp get() = if (ScreenEdges.fullWidth) ScreenEdges.EDGE else 35.dp

    /** Side margin of a list page (Search, Recordings, the pages opened from Settings). */
    val PageHorizontal: Dp get() = if (ScreenEdges.fullWidth) ScreenEdges.EDGE else 56.dp

    /** Widest a block of reading text may run (synopses, help text). */
    val ReadingWidth = 600.dp

    // Channel row heights (see LayoutPreferences)
    val RowHeightCompact = 44.dp
    val RowHeightStandard = 56.dp
    val RowHeightPoster = 120.dp

    val GridPadding = 8.dp
    val CardGap = 8.dp
    val ScreenEdgePadding = 24.dp
    val ContentPaddingHorizontal: Dp get() = SafeHorizontal
}

/**
 * Whether screens use the whole width of the TV (on by default) or keep the TV-safe margins at the sides, for sets that
 * crop the picture's edges (overscan). Set by the app from Settings; read through [Spacing], so every screen follows.
 */
object ScreenEdges {
    var fullWidth: Boolean by mutableStateOf(true)

    /** With the whole width: room for a focused card's growth and ring at the edge, nothing more. */
    val EDGE: Dp = 12.dp

    /** Margin a full-screen panel (the guide) keeps at the sides: none with the whole width. */
    val panel: Dp get() = if (fullWidth) 0.dp else 48.dp
}

/** Caps a block of reading text at [Spacing.ReadingWidth]. */
fun Modifier.readingColumn(): Modifier = widthIn(max = Spacing.ReadingWidth)

/**
 * A decorative divider one physical pixel thick, along the bottom edge (or the end edge when [vertical]).
 * For dividers only: focus, selection and state never use hairlines, which vanish on TV panels under motion.
 */
fun Modifier.hairlineDivider(color: Color = MagColors.Line, vertical: Boolean = false): Modifier = drawBehind {
    // strokeWidth is in pixels here: exactly one physical pixel whatever the density.
    if (vertical) drawLine(color, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), strokeWidth = 1f)
    else drawLine(color, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), strokeWidth = 1f)
}
