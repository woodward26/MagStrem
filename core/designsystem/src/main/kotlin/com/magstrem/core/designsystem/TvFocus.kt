package com.magstrem.core.designsystem

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp

/*
 * D-pad rules for the whole app.
 *
 * Left alone, Compose moves focus to whichever focusable sits nearest in the pressed direction. Between rows of
 * different widths or scroll positions that lands on an arbitrary item (down from a wide row onto the third
 * button of the next one, down from the eighth card onto the fourth of the row below), and at the end of a row
 * Right can jump to a card of another row that happens to reach further. On a TV the viewer expects rows:
 * Left/Right walk one item at a time and stop at the ends, Up/Down change row and land on the item that row had
 * last, or its first.
 *
 * Scrolling has the same problem. On TV hardware Compose parks the focused item at 30% of the list on every
 * move, which cuts the top off a screen as soon as it opens; elsewhere it scrolls only when the item touches
 * the edge. The rules here are the same on every device, so what the tests render is what a TV shows.
 */

/** The side rail's focus entry, set by the app shell; null where there is no rail (full-screen player). */
val LocalRailFocus = staticCompositionLocalOf<FocusRequester?> { null }

object TvScroll {
    /**
     * Lists and grids that scroll vertically: scroll only as far as needed to keep the focused item clear of
     * the top and bottom edges, so the row before and the row after stay in sight. Something too tall for
     * that band is shown from its start.
     */
    val Column: BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            val lead = containerSize * 0.16f
            val trail = containerSize * 0.20f
            return when {
                size >= containerSize - lead - trail -> offset - minOf(lead, (containerSize - size).coerceAtLeast(0f))
                offset < lead -> offset - lead
                offset + size > containerSize - trail -> offset + size - (containerSize - trail)
                else -> 0f
            }
        }
    }

    /**
     * Long lists walked one item per press (the player's channel list): past the first few items the focused
     * one stays [fraction] of the way down the list and the list slides under it, so the next items are always
     * in sight and the eye does not chase the cursor to the bottom edge. Near the start and the end the list
     * cannot slide further and the cursor moves instead.
     */
    fun anchored(fraction: Float): BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            offset - containerSize * fraction
    }

    /**
     * Rows: the focused item sits at the row's first position ([leadPx] from its start) and the row slides
     * under it, one item per press. At either end the row cannot slide further and focus walks to the edge.
     */
    fun row(leadPx: Float): BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            if (size >= containerSize - leadPx) offset else offset - leadPx
    }
}

/** Sets how scrolling containers inside [content] follow focus. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProvideTvScroll(spec: BringIntoViewSpec, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)

/**
 * Row rules for a horizontal run of focusable items. Coming in from another row lands on the item this row had
 * last, or its first visible one. Right at the end stays put. With [atScreenEdge], Left at the start goes to
 * the side rail rather than to whatever lies left of the row in some other part of the screen; a held Left
 * stops at the start.
 *
 * Apply to a lazy or horizontally scrolling row directly (a scrolling container is its own focus group); for a
 * plain [Row] use [tvRowGroup] or [TvButtonRow].
 */
@Composable
fun Modifier.tvRow(atScreenEdge: Boolean = true, focusRequester: FocusRequester? = null, onLeftEdge: (() -> Unit)? = null): Modifier {
    val own = remember { FocusRequester() }
    val group = focusRequester ?: own
    val rail = if (atScreenEdge) LocalRailFocus.current else null
    return this.focusRequester(group).focusProperties {
        // Moving focus somewhere else inside these callbacks redirects the move. It must not also be cancelled:
        // a cancelled move makes the search carry on to its next candidate, and one press then runs through
        // several rows.
        onExit = {
            val d = requestedFocusDirection
            // Remember the place only when the viewer walked out of the row. Focus that is moved by the app
            // (a screen settling at start-up, a dialog closing) must not become the row's remembered item.
            if (d == FocusDirection.Up || d == FocusDirection.Down || d == FocusDirection.Left || d == FocusDirection.Right) runCatching { group.saveFocusedChild() }
            when (d) {
                FocusDirection.Right -> cancelFocusChange()
                // A screen with its own panel on the left (channel groups) opens it; the rail is one more Left away.
                // A held Left stops at the start of the row; leaving it takes a fresh press (see HeldKeys).
                FocusDirection.Left -> if (HeldKeys.repeating) cancelFocusChange()
                    else if (onLeftEdge != null) { cancelFocusChange(); onLeftEdge() } else if (rail != null) runCatching { rail.requestFocus() }
            }
        }
        onEnter = {
            if (!runCatching { group.restoreFocusedChild() }.getOrDefault(false)) runCatching { group.requestFocus(FocusDirection.Enter) }
        }
    }
}

/** [tvRow] for a plain, non-scrolling [Row] of buttons or chips, which needs a focus group of its own. */
@Composable
fun Modifier.tvRowGroup(atScreenEdge: Boolean = true): Modifier = tvRow(atScreenEdge).focusGroup()

/** A lazy row with the TV row rules: item-by-item movement, remembered position, first-position scrolling. */
@Composable
fun TvLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    atScreenEdge: Boolean = true,
    focusRequester: FocusRequester? = null,
    onLeftEdge: (() -> Unit)? = null,
    /**
     * When this changes (the cards' size, e.g. a density setting), the card at the leading edge is put back there:
     * without it the row keeps its pixel offset and the focused card slides away from its place.
     */
    anchorKey: Any? = null,
    content: LazyListScope.() -> Unit,
) {
    val lead = with(LocalDensity.current) { contentPadding.calculateStartPadding(LocalLayoutDirection.current).toPx() }
    val spec = remember(lead) { TvScroll.row(lead) }
    // The item at the leading edge (offset 0 from the content start) as last laid out.
    val leading = remember(state) { androidx.compose.runtime.mutableIntStateOf(-1) }
    androidx.compose.runtime.LaunchedEffect(state) {
        androidx.compose.runtime.snapshotFlow { state.layoutInfo.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset) }?.index ?: -1 }
            .collect { leading.intValue = it }
    }
    // Read while recomposing for the new key, before the new sizes are laid out: still the old leading card.
    val anchor = remember(anchorKey) { leading.intValue }
    val first = remember { booleanArrayOf(true) }
    androidx.compose.runtime.LaunchedEffect(anchorKey) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        // scrollToItem puts the item at the start of the content, after the leading padding: where it belongs.
        if (anchor >= 0) state.scrollToItem(anchor)
    }
    ProvideTvScroll(spec) {
        LazyRow(
            modifier = modifier.tvRow(atScreenEdge, focusRequester, onLeftEdge), state = state, contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement, verticalAlignment = verticalAlignment, content = content,
        )
    }
}

/** A fixed row of buttons or chips with the TV row rules. */
@Composable
fun TvButtonRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    atScreenEdge: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier.tvRowGroup(atScreenEdge), horizontalArrangement = horizontalArrangement, verticalAlignment = verticalAlignment, content = content)
}

/**
 * For a list that opens with a tall header (the Home billboard, a title page): while focus is inside the
 * header the list goes back to its very top, so the header is never left half scrolled away. Put [header] on
 * the header and provide [spec] around the list.
 */
class HeaderScroll internal constructor(private val state: LazyListState) {
    private var inHeader = false
    val header: Modifier = Modifier.onFocusChanged { inHeader = it.hasFocus }
    val spec: BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
            !inHeader -> TvScroll.Column.calculateScrollDistance(offset, size, containerSize)
            state.firstVisibleItemIndex == 0 -> -state.firstVisibleItemScrollOffset.toFloat()
            else -> -containerSize * 4
        }
    }
}

@Composable
fun rememberHeaderScroll(state: LazyListState): HeaderScroll = remember(state) { HeaderScroll(state) }
