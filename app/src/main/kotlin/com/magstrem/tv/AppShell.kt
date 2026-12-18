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
/** The open menu: a panel this wide with every section's icon and name. */
private val RailPanelWidth = 236.dp
/** The shade behind the open menu reaches this far across the screen. */
private val RailScrimWidth = 560.dp
private val RailItemHeight = 42.dp
private val RailItemGap = 4.dp
private val RailPanelShape = RoundedCornerShape(20.dp)
private val RailItemShape = RoundedCornerShape(12.dp)

/**
 * The side menu. Out of sight while the screen has the remote; Left at the screen's edge opens it over the screen as a
 * panel listing every section with its icon and name, the one under the remote filled, the section on screen marked
 * with a bar. Entering the menu always lands on the current section, so Left then OK never jumps somewhere
 * unexpected; Right (or choosing a section) closes it and hands the remote back to the screen.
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
            .background(Brush.horizontalGradient(listOf(MagColors.Background.copy(alpha = 0.9f), MagColors.Background.copy(alpha = 0.55f), Color.Transparent))),
    )
    Box(
        modifier
            .width(RailPanelWidth + 24.dp)
            .fillMaxHeight()
            .graphicsLayer { translationX = -size.width * (1f - reveal); alpha = reveal }
            .onFocusChanged { onFocusChange(it.hasFocus) }
            .focusProperties { onEnter = { requesters.getOrNull(current.coerceAtLeast(0))?.requestFocus() } }
            .focusGroup(),
    ) {
    Column(
        Modifier
            // Centred on the screen's height, so the remote's reach is the same up and down.
            .align(Alignment.CenterStart)
            .padding(start = 12.dp)
            .width(RailPanelWidth)
            .background(MagColors.S2.copy(alpha = 0.97f), RailPanelShape)
            .border(1.dp, MagColors.Line, RailPanelShape)
            .padding(horizontal = 10.dp, vertical = 14.dp),
    ) {
        // The app's mark and name at the top of the panel.
        Row(Modifier.padding(start = 12.dp, top = 2.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(18.dp)
                    .shadow(10.dp, CircleShape, ambientColor = MagColors.Sky, spotColor = MagColors.Sky).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(MagColors.AccentLight, MagColors.Sky, MagColors.AccentDeep), center = Offset(18f, 14f), radius = 40f)),
            )
            Text("MagStrem", style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = MagColors.Text, maxLines = 1)
        }
        Box {
            // Read in the layout phase: the marker glides without recomposing the menu on every frame.
            if (current >= 0) Box(
                Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (marker + 11.dp).roundToPx()) }
                    .size(width = 3.dp, height = RailItemHeight - 22.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.Sky),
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
            Box(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(MagColors.Line))
            RailRow("Exit", com.magstrem.core.designsystem.MagIcons.Power, current = false, onClick = onExit,
                modifier = Modifier.testTag("rail-exit").focusProperties { if (screen != null) right = screen })
        }
    }
    }
}

/** One row of the side menu: icon and name, filled under the remote, lighter when it is the section on screen. */
@Composable
private fun RailRow(label: String, icon: ImageVector, current: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick,
        shape = RailItemShape,
        border = null,
        focusedScale = 1.03f,
        container = if (current) MagColors.overlay(0.08f) else Color.Transparent,
        interactionSource = source,
        modifier = modifier.fillMaxWidth().height(RailItemHeight),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val tint = when { focused -> MagColors.FocusText; current -> MagColors.Text; else -> MagColors.TextSecondary }
            // The section's name is said once, from the icon; the written name repeats it for the eye only.
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = tint)
            Text(
                label, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = if (focused || current) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium),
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
