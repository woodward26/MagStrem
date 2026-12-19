package com.magstrem.tv

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import com.magstrem.core.designsystem.MagMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation.NavDestination
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagFonts
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.hairlineDivider
import com.magstrem.core.designsystem.StatusPill
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal data class RailItem(val label: String, val icon: ImageVector, val route: Any, val matches: (NavDestination?) -> Boolean)

/**
 * The app's own left margin, under each screen's: the rail is hidden while the screen has the remote, so nothing is set
 * aside for it. None when screens use the whole width (screens then keep only [com.magstrem.core.designsystem.Spacing]'s
 * small edge).
 */
internal val ContentStart: androidx.compose.ui.unit.Dp get() = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) 0.dp else 28.dp
/** The open menu: a full-height sheet this wide, flush with the TV's left edge. */
private val RailPanelWidth = 264.dp
/** The shade behind the open menu reaches this far across the screen. */
private val RailScrimWidth = 620.dp
private val RailItemHeight = 40.dp
private val RailItemGap = 2.dp
private val RailItemShape = RoundedCornerShape(2.dp)

/**
 * The side menu. Out of sight while the screen has the remote; Left at the screen's edge slides it in over the screen
 * as a full-height sheet: the wordmark at the top, every section in tall capitals, the one under the remote a solid
 * ivory slab, the section on screen marked by an ember bar at the edge. Entering the menu always lands on the current
 * section, so Left then OK never jumps somewhere unexpected; Right (or choosing a section) closes it and hands the
 * remote back to the screen.
 */
@Composable
internal fun SideRail(
    items: List<RailItem>,
    destination: NavDestination?,
    onSelect: (RailItem) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    shown: Boolean = true,
    /**
     * Where Right goes from the rail: the screen. Named rather than found by position, because a screen using the
     * whole width starts at the TV's left edge, under the rail, where a search to the right would never find it.
     */
    screen: FocusRequester? = null,
    /** Closes the app; shown as the last row when set. */
    onExit: (() -> Unit)? = null,
) {
    val current = items.indexOfFirst { it.matches(destination) }
    val requesters = remember(items.size) { List(items.size) { FocusRequester() } }
    val marker by animateDpAsState((RailItemHeight + RailItemGap) * current.coerceAtLeast(0), MagMotion.spring(), label = "marker")
    // It stays in place for focus while hidden (just off the left edge), so Left still finds it.
    val reveal by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, MagMotion.quick(), label = "rail")
    // A shade behind the open menu, so it reads as a layer over the screen and its names stay clear of the picture.
    if (reveal > 0f) Box(
        Modifier.width(RailScrimWidth).fillMaxHeight().graphicsLayer { alpha = reveal }
            .background(Brush.horizontalGradient(listOf(MagColors.Background.copy(alpha = 0.92f), MagColors.Background.copy(alpha = 0.6f), Color.Transparent))),
    )
    Box(
        modifier
            .width(RailPanelWidth)
            .fillMaxHeight()
            .graphicsLayer { translationX = -size.width * (1f - reveal); alpha = reveal }
            .background(MagColors.Background.copy(alpha = 0.97f))
            .hairlineDivider(MagColors.Line, vertical = true)
            .onFocusChanged { onFocusChange(it.hasFocus) }
            .focusProperties { onEnter = { requesters.getOrNull(current.coerceAtLeast(0))?.requestFocus() } }
            .focusGroup(),
    ) {
        // The wordmark: condensed capitals with a single ember full stop, the app's only flourish.
        Row(Modifier.align(Alignment.TopStart).padding(start = 28.dp, top = 26.dp), verticalAlignment = Alignment.Bottom) {
            Text("MAGSTREM", style = MagType.ScreenTitle.copy(fontSize = 26.sp, lineHeight = 28.sp, letterSpacing = 0.08.em), color = MagColors.Text, maxLines = 1)
            Box(Modifier.padding(start = 3.dp, bottom = 6.dp).size(5.dp).background(MagColors.Sky))
        }
        Column(
            Modifier
                // Centred on the screen's height, so the remote's reach is the same up and down.
                .align(Alignment.CenterStart)
                .padding(top = 40.dp)
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp),
        ) {
            Box {
                // Read in the layout phase: the marker glides without recomposing the menu on every frame.
                if (current >= 0) Box(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset((-14).dp.roundToPx(), (marker + 8.dp).roundToPx()) }
                        .size(width = 3.dp, height = RailItemHeight - 16.dp).background(MagColors.Sky),
                )
                Column(verticalArrangement = Arrangement.spacedBy(RailItemGap)) {
                    items.forEachIndexed { i, item ->
                        RailRow(item.label, item.icon, current = i == current, onClick = { onSelect(item) },
                            modifier = Modifier.focusRequester(requesters[i]).focusProperties { if (screen != null) right = screen })
                    }
                }
            }
            // Closes the app, below the sections and set apart from them by a line.
            if (onExit != null) {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().height(1.dp).background(MagColors.Line))
                RailRow("Exit", com.magstrem.core.designsystem.MagIcons.Power, current = false, onClick = onExit,
                    modifier = Modifier.testTag("rail-exit").focusProperties { if (screen != null) right = screen })
            }
        }
    }
}

/** One row of the side menu: icon and name in capitals, a solid slab under the remote, bright when it is on screen. */
@Composable
private fun RailRow(label: String, icon: ImageVector, current: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick,
        shape = RailItemShape,
        border = null,
        focusedScale = 1.02f,
        container = Color.Transparent,
        interactionSource = source,
        modifier = modifier.fillMaxWidth().height(RailItemHeight),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val tint = when { focused -> MagColors.FocusText; current -> MagColors.Text; else -> MagColors.TextSecondary }
            // The section's name is said once, from the icon; the written name repeats it for the eye only.
            Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp), tint = tint)
            Text(
                label.uppercase(), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MagType.Section.copy(fontSize = 20.sp, lineHeight = 22.sp, letterSpacing = 0.06.em, fontWeight = if (focused || current) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.SemiBold),
                color = tint, modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

/** Top-right status: how many playlists are loaded, and the clock. */
@Composable
internal fun StatusPills(playlists: PlaylistRepository, modifier: Modifier = Modifier) {
    val count by playlists.observe().collectAsState(initial = null)
    val time by produceState(now()) { while (true) { value = now(); delay(15_000) } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        count?.let { list ->
            if (list.isNotEmpty()) StatusPill("${list.size} playlist${if (list.size == 1) "" else "s"}", dot = if (list.any { it.lastError != null }) MagColors.Amber else MagColors.Ok)
        }
        StatusPill(time)
    }
}

private fun now(): String = LocalTime.now().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
