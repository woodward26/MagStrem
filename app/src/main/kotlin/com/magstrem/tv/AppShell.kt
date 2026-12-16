package com.magstrem.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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

internal val RailCollapsed = 56.dp
/**
 * The app's own left margin, under each screen's: the rail is hidden while the screen has the remote, so nothing is set
 * aside for it. None when screens use the whole width (screens then keep only [com.magstrem.core.designsystem.Spacing]'s
 * small edge).
 */
internal val ContentStart: androidx.compose.ui.unit.Dp get() = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) 0.dp else 28.dp
private val RailScrimWidth = 180.dp
private val RailItemHeight = 34.dp
private val RailItemGap = 4.dp
private val RailGlassWidth = 42.dp
private val RailGlassShape = RoundedCornerShape(21.dp)
private val RailLabelShape = RoundedCornerShape(10.dp)

/**
 * Side rail: a floating glass capsule of icons (the same glass as the player's panel) that never widens and never
 * covers the screen. The item under the
 * remote shows its name in a small label beside it, and the section on screen keeps an amber marker that
 * slides between items. Entering the rail always lands on the current section's item, so Left then OK never
 * jumps somewhere unexpected.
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
) {
    val current = items.indexOfFirst { it.matches(destination) }
    val requesters = remember(items.size) { List(items.size) { FocusRequester() } }
    val marker by animateDpAsState((RailItemHeight + RailItemGap) * current.coerceAtLeast(0), MagMotion.spring(), label = "marker")
    // Out of sight while the screen has the remote; Left at the screen's edge slides it back in over the screen.
    // It stays in place for focus (just off the left edge), so Left still finds it.
    val reveal by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, MagMotion.quick(), label = "rail")
    // A shade behind the open rail, so its icons and labels read over whatever the screen shows there.
    if (reveal > 0f) Box(
        Modifier.width(RailScrimWidth).fillMaxHeight().graphicsLayer { alpha = reveal }
            .background(Brush.horizontalGradient(listOf(MagColors.Background.copy(alpha = 0.92f), MagColors.Background.copy(alpha = 0.6f), Color.Transparent))),
    )
    Box(
        modifier
            .width(RailCollapsed)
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
            .padding(start = 7.dp)
            // A capsule as tall as its icons, painted, not clipped: the focused item's name and lift reach past its edge.
            .width(RailGlassWidth)
            .background(MagColors.Glass, RailGlassShape)
            .border(1.dp, MagColors.Line, RailGlassShape)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.padding(top = 2.dp, bottom = 12.dp).size(18.dp)
                .shadow(10.dp, CircleShape, ambientColor = MagColors.Sky, spotColor = MagColors.Sky).clip(CircleShape)
                .background(Brush.radialGradient(listOf(MagColors.AccentLight, MagColors.Sky, MagColors.AccentDeep), center = Offset(18f, 14f), radius = 40f)),
        )
        Box {
            // Read in the layout phase: the marker glides without recomposing the rail on every frame.
            if (current >= 0) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (marker + 8.dp).roundToPx()) }.size(width = 2.dp, height = RailItemHeight - 16.dp).clip(RoundedCornerShape(1.dp)).background(MagColors.Sky))
            Column(verticalArrangement = Arrangement.spacedBy(RailItemGap)) {
                items.forEachIndexed { i, item ->
                    val source = remember { MutableInteractionSource() }
                    val focused by source.collectIsFocusedAsState()
                    Box(Modifier.fillMaxWidth().height(RailItemHeight)) {
                        MagFocusSurface(
                            onClick = { onSelect(item) },
                            shape = RoundedCornerShape(9.dp),
                            border = null,
                            focusedScale = com.magstrem.core.designsystem.FocusSpec.CARD_SCALE,
                            container = if (i == current) MagColors.overlay(0.10f) else Color.Transparent,
                            interactionSource = source,
                            modifier = Modifier.fillMaxWidth().height(RailItemHeight).focusRequester(requesters[i])
                                .focusProperties { if (screen != null) right = screen },
                        ) {
                            Icon(
                                item.icon, contentDescription = item.label, modifier = Modifier.align(Alignment.Center).size(16.dp),
                                tint = when { focused -> MagColors.FocusText; i == current -> MagColors.Text; else -> MagColors.Mute },
                            )
                        }
                        // The name of the focused item, beside the rail. A label, not a panel: nothing slides over the screen.
                        androidx.compose.animation.AnimatedVisibility(
                            visible = focused,
                            modifier = Modifier.align(Alignment.CenterStart).wrapContentWidth(Alignment.Start, unbounded = true).offset(x = 48.dp),
                            enter = fadeIn(MagMotion.quick()) + slideInHorizontally(MagMotion.spring()) { -it / 3 },
                            exit = fadeOut(MagMotion.quick()),
                        ) {
                            Text(
                                item.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Text,
                                modifier = Modifier.clip(RailLabelShape).background(MagColors.Glass).border(1.dp, MagColors.Line, RailLabelShape).padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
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
