package com.magstrem.core.designsystem

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The spacing grid, in dp of the 960×540 dp TV screen.
 *
 * Safe area (Apple TV, and the Compose for TV guidance): focusable content and text stay at least
 * [SafeHorizontal] from the left and right edges and [SafeVertical] from the top and bottom, because many TVs
 * still crop the picture's edges. Backgrounds and artwork may run to the edge. On screens with the side rail the
 * left side is already covered: the rail is 56 dp and content starts [ContentStart] after it (91 dp from the edge).
 */
object Spacing {
    val SafeHorizontal = 48.dp
    val SafeVertical = 24.dp

    /** Where content starts after the side rail. */
    val ContentStart = 35.dp

    /** Widest a block of reading text may run (synopses, help text). */
    val ReadingWidth = 600.dp

    // Channel row heights (see LayoutPreferences)
    val RowHeightCompact = 44.dp
    val RowHeightStandard = 56.dp
    val RowHeightPoster = 120.dp

    val GridPadding = 8.dp
    val CardGap = 8.dp
    val ScreenEdgePadding = 24.dp
    val ContentPaddingHorizontal = SafeHorizontal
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
