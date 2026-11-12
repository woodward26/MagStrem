package com.magstrem.core.designsystem

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** One line of the groups panel. Lines with the same [section] are listed under that heading. */
data class GroupEntry(val key: String, val label: String, val count: Int? = null, val selected: Boolean = false, val section: String? = null)

/**
 * Channel groups as a list that slides in from the left when the viewer presses Left at the start of a
 * screen, the way TV guides do it, instead of a drop-down. Up/Down walk the list, OK picks a group, Right or
 * Back close it and return to where the viewer was, Left goes on to the side rail.
 */
@Composable
fun GroupsPanel(
    open: Boolean,
    entries: List<GroupEntry>,
    onPick: (GroupEntry) -> Unit,
    onClose: (toRail: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Groups",
) {
    BackHandler(enabled = open) { onClose(false) }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(MagMotion.standard()), exit = fadeOut(MagMotion.quick())) {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xCC05070D), 0.45f to Color(0x8805070D), 1f to Color(0x3305070D))))
        }
        AnimatedVisibility(
            open,
            enter = slideInHorizontally(MagMotion.spring()) { -it } + fadeIn(MagMotion.quick()),
            exit = slideOutHorizontally(MagMotion.spring()) { -it } + fadeOut(MagMotion.quick()),
        ) {
            val selectedIndex = entries.indexOfFirst { it.selected }.coerceAtLeast(0)
            val list = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 3).coerceAtLeast(0))
            val start = remember { FocusRequester() }
            LaunchedEffect(Unit) { start.requestWhenReady() }
            Column(
                Modifier.width(300.dp).fillMaxHeight()
                    .background(Brush.horizontalGradient(0f to Color(0xFA0B0E18), 1f to Color(0xF20E121F)))
                    .drawBehind { drawRect(Color(0x14FFFFFF), topLeft = Offset(size.width - 1f, 0f), size = Size(1f, size.height)) }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionRight -> { onClose(false); true }
                            Key.DirectionLeft -> { onClose(true); true }
                            else -> false
                        }
                    }
                    // Up at the top and Down at the bottom stay in the list.
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }
                    .focusGroup()
                    .padding(top = 26.dp, start = 14.dp, end = 14.dp),
            ) {
                Text(title.uppercase(), style = MagType.Section.copy(fontSize = 18.sp), color = MagColors.Text, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
                ProvideTvScroll(TvScroll.Column) {
                    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(3.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
                        itemsIndexed(entries, key = { _, e -> e.key }) { i, e ->
                            val previous = entries.getOrNull(i - 1)
                            Column {
                                if (e.section != null && e.section != previous?.section) {
                                    Tag(e.section, Modifier.padding(start = 12.dp, top = if (i == 0) 0.dp else 14.dp, bottom = 6.dp))
                                }
                                MagFocusSurface(
                                    onClick = { onPick(e) },
                                    shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f,
                                    container = if (e.selected) Color(0x14FFFFFF) else Color.Transparent,
                                    modifier = Modifier.fillMaxWidth().height(38.dp).then(if (i == selectedIndex) Modifier.focusRequester(start) else Modifier),
                                ) {
                                    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (e.selected) Box(Modifier.size(6.dp).clip(CircleShape).background(MagColors.Amber))
                                        Text(e.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        e.count?.let { Text(it.toString(), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.TextSecondary) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
