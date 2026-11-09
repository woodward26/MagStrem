package com.magstrem.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
private val RailExpanded = 190.dp

/**
 * Side navigation rail: icons only, widening over the content while it has focus. Entering it from the
 * screen always lands on the current section's item, so Left then OK never jumps somewhere unexpected.
 */
@Composable
internal fun SideRail(
    items: List<RailItem>,
    destination: NavDestination?,
    onSelect: (RailItem) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (open) RailExpanded else RailCollapsed, label = "rail")
    val current = items.indexOfFirst { it.matches(destination) }
    val requesters = remember(items.size) { List(items.size) { FocusRequester() } }
    Column(
        modifier
            .width(width)
            .fillMaxHeight()
            .background(
                Brush.horizontalGradient(
                    0f to Color(0xFF0B0E18),
                    (if (open) 0.85f else 0.8f) to Color(if (open) 0xF50B0E18 else 0xEE0B0E18),
                    1f to Color.Transparent,
                ),
            )
            .drawBehind { drawRect(Color(0x10FFFFFF), topLeft = Offset(size.width - 1f, 0f), size = Size(1f, size.height)) }
            .onFocusChanged { open = it.hasFocus; onFocusChange(it.hasFocus) }
            .focusProperties { onEnter = { requesters.getOrNull(current.coerceAtLeast(0))?.requestFocus() } }
            .focusGroup()
            .padding(horizontal = 8.dp, vertical = 17.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.height(32.dp).padding(start = 9.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(18.dp).shadow(10.dp, CircleShape, ambientColor = MagColors.Amber, spotColor = MagColors.Amber).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFFE0A3), MagColors.Amber, Color(0xFFC9761A)), center = Offset(18f, 14f), radius = 40f)),
            )
            AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
                Text("MAGSTREM", fontFamily = MagFonts.Display, fontSize = 14.sp, letterSpacing = 0.16.em, color = MagColors.Amber, modifier = Modifier.padding(start = 9.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        items.forEachIndexed { i, item ->
            val selected = i == current
            MagFocusSurface(
                onClick = { onSelect(item) },
                shape = RoundedCornerShape(9.dp),
                border = null,
                focusedScale = 1f,
                container = if (selected) Color(0x0FFFFFFF) else Color.Transparent,
                modifier = Modifier.fillMaxWidth().height(34.dp).focusRequester(requesters[i]),
            ) {
                Row(
                    Modifier.fillMaxHeight().drawBehind { if (selected) drawRect(MagColors.Amber, size = Size(2.dp.toPx(), size.height)) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(item.icon, contentDescription = item.label, modifier = Modifier.size(16.dp), tint = MagColors.TextPrimary.takeIf { open } ?: Color(0xFFC6C9D6))
                    if (open) Text(item.label, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.TextPrimary, maxLines = 1, modifier = Modifier.padding(start = 11.dp))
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
