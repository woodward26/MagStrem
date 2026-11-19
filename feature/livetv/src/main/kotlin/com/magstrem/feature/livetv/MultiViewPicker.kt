package com.magstrem.feature.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.Channel

/** The picker's quick filters, as chips above its lists. */
enum class PickerFilter(val label: String) { RECENT("Recent"), SPORTS("Sports"), ALL("All channels") }

/** Pure rules of the MultiView channel picker (unit-tested). */
object MultiViewPicking {
    /** Opens on Sports while games are on, else on every channel. */
    fun defaultFilter(liveSportIds: Set<Long>): PickerFilter = if (liveSportIds.isEmpty()) PickerFilter.ALL else PickerFilter.SPORTS

    /**
     * The channels a filter shows: Recent in the order they were watched (most recent first, at most 15), Sports the
     * channels with a live game on now, All in the provider's order.
     */
    fun filtered(channels: List<Channel>, filter: PickerFilter, recentIds: List<Long>, liveSportIds: Set<Long>): List<Channel> = when (filter) {
        PickerFilter.ALL -> channels
        PickerFilter.SPORTS -> channels.filter { it.id in liveSportIds }
        PickerFilter.RECENT -> {
            val byId = channels.associateBy { it.id }
            recentIds.mapNotNull { byId[it] }.take(15)
        }
    }

    /** "All" first, then the channels' groups in the order they first appear; null id = All. */
    fun categories(channels: List<Channel>): List<Pair<String?, String>> =
        listOf<Pair<String?, String>>(null to "All") + channels.mapNotNull { it.categoryName?.takeIf { n -> n.isNotBlank() } }.distinct().map { it to it }

    fun channelsIn(channels: List<Channel>, category: String?): List<Channel> =
        if (category == null) channels else channels.filter { it.categoryName == category }

    /** Quality badges read from the channel's name (providers put them there): 4K/UHD, HDR. */
    fun badges(name: String): List<String> {
        val words = name.uppercase().split(Regex("[^A-Z0-9+]+")).toSet()
        return buildList {
            if ("UHD" in words || "4K" in words || "2160P" in words) add("UHD")
            if ("HDR" in words || "HDR10" in words || "HDR10+" in words || "DV" in words) add("HDR")
        }
    }
}

/**
 * The channel picker for a MultiView window: a glass panel on the right 40 % of the screen, so the windows keep
 * playing beside it, with the groups in a narrow rail and the group's channels next to it.
 *
 * Focus: Left in the channels goes to the groups; Right in the groups goes to the channels; Left in the groups,
 * or Back anywhere, closes the picker. Up at the top and Down at the bottom stay in their list. A new group starts
 * its list at the top.
 */
@Composable
internal fun MultiViewPicker(
    allChannels: List<Channel>, onPick: (Channel) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    recentIds: List<Long> = emptyList(), liveSportIds: Set<Long> = emptySet(),
) {
    var filter by remember { mutableStateOf(MultiViewPicking.defaultFilter(liveSportIds)) }
    val channels = remember(allChannels, filter, recentIds, liveSportIds) { MultiViewPicking.filtered(allChannels, filter, recentIds, liveSportIds) }
    val categories = remember(channels) { MultiViewPicking.categories(channels) }
    var category by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(filter) { category = null }
    val shown = remember(channels, category) { MultiViewPicking.channelsIn(channels, category) }
    val railFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(category) { listState.scrollToItem(0) }
    LaunchedEffect(Unit) { runCatching { listFocus.requestFocus() } }
    // Down at the bottom stays in its list; Up at the top reaches the filter chips.
    val stay = Modifier.focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }

    Box(
        modifier.fillMaxHeight().fillMaxWidth(0.42f)
            .background(Brush.horizontalGradient(listOf(MagColors.scrim(0.35f), MagColors.Glass)))
            .border(1.dp, MagColors.Line, RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
            .padding(top = 24.dp, bottom = 24.dp, start = 16.dp, end = 32.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Select channel for MultiView", style = MaterialTheme.typography.titleLarge, color = MagColors.Text, modifier = Modifier.weight(1f))
                Text("Back: cancel", style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
            }
            // Quick filters: OK on a chip changes the lists below at once; Down goes back to the channels.
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerFilter.entries.forEach { f ->
                    com.magstrem.core.designsystem.MagChip(f.label, selected = f == filter, onClick = { filter = f })
                }
            }
            if (shown.isEmpty()) Text(
                when (filter) { PickerFilter.SPORTS -> "No live games on your channels right now."; PickerFilter.RECENT -> "No channels watched yet."; PickerFilter.ALL -> "No channels." },
                style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute,
            )
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // ---- Groups ----
                LazyColumn(
                    Modifier.width(112.dp).fillMaxHeight().then(stay)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.DirectionLeft -> { onClose(); true }
                                Key.DirectionRight -> { runCatching { listFocus.requestFocus() }; true }
                                else -> false
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(4.dp),
                ) {
                    items(categories, key = { it.first ?: "\u0000all" }) { (id, name) ->
                        PickerGroup(
                            name, selected = id == category, onClick = { runCatching { listFocus.requestFocus() } },
                            modifier = (if (id == category) Modifier.focusRequester(railFocus) else Modifier)
                                .onFocusChanged { if (it.isFocused) category = id },
                        )
                    }
                }
                // ---- Channels ----
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight().then(stay)
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) { runCatching { railFocus.requestFocus() }; true }
                            else if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) true
                            else false
                        },
                    state = listState, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp),
                ) {
                    items(shown, key = { it.id }) { ch ->
                        PickerChannel(ch, modifier = if (ch == shown.first()) Modifier.focusRequester(listFocus) else Modifier, onClick = { onPick(ch) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerGroup(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(10.dp), border = null, focusedScale = 1.05f,
        container = when { focused -> MagColors.S2; selected -> MagColors.Sky.copy(alpha = 0.12f); else -> androidx.compose.ui.graphics.Color.Transparent },
        modifier = modifier.fillMaxWidth().height(40.dp).semantics { this.selected = selected },
    ) {
        Text(
            name, Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge, color = when { focused -> MagColors.FocusText; selected -> MagColors.Text; else -> MagColors.Mute },
        )
    }
}

@Composable
private fun PickerChannel(ch: Channel, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(8.dp), border = androidx.compose.ui.graphics.Color.Transparent, focusedScale = 1.02f,
        container = if (focused) MagColors.S2.copy(alpha = 0.8f) else MagColors.S2.copy(alpha = 0.4f),
        modifier = modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                ch.number.toString(),
                Modifier.widthIn(min = 38.dp).background(MagColors.panel(0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
                textAlign = TextAlign.Center, maxLines = 1, color = MagColors.Text,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
            )
            Box(Modifier.size(28.dp).background(MagColors.panel(0.6f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { ChannelLogo(ch.logoUrl, ch.name, size = 24.dp) }
            Text(ch.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, color = if (focused) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MultiViewPicking.badges(ch.name).forEach { b ->
                Text(
                    b, style = MaterialTheme.typography.labelSmall, color = MagColors.OnSky,
                    modifier = Modifier.background(MagColors.Sky, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
