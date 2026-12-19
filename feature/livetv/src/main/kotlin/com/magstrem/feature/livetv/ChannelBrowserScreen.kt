package com.magstrem.feature.livetv

import androidx.compose.runtime.setValue
import com.magstrem.core.designsystem.Spacing
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import com.magstrem.core.designsystem.GroupEntry
import com.magstrem.core.designsystem.GroupsPanel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import com.magstrem.core.designsystem.TvLazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.OutlineBadge
import com.magstrem.core.designsystem.PillShape
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.requestWhenReady
import java.util.Date
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.StreamQuality
import com.magstrem.core.model.metaLine

@Composable
fun ChannelBrowserScreen(
    onPlay: (Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onAssignGuide: (Long) -> Unit,
    viewModel: ChannelBrowserViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    // Full-screen playback must never compete with the preview for the provider's connection.
    // OK on the channel playing behind the screen hands that player over, still running.
    val play: (Long) -> Unit = { id -> viewModel.handOffPreview(id); onPlay(id) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        viewModel.startPreview()
        onDispose { viewModel.stopPreview() }
    }
    BackHandler(enabled = state.menuFor != null) { viewModel.closeMenu() }
    AmbientBackground {
        when {
            state.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            state.playlists.isEmpty() -> StateMessage(
                title = "No playlists yet",
                message = "Add an M3U playlist or an Xtream Codes account to start watching live TV.",
                actionLabel = "Add playlist",
                onAction = onAddPlaylist,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> LiveTv(state, preview, viewModel, play)
        }
        state.menuFor?.let { lc ->
            ChannelMenu(
                channel = lc,
                inFavorites = state.filter == CategoryFilter.Favorites,
                onFavorite = { viewModel.toggleFavorite(lc.primary) },
                onMoveUp = { viewModel.moveFavorite(lc.primary, -1) },
                onMoveDown = { viewModel.moveFavorite(lc.primary, +1) },
                onHide = { viewModel.hide(lc.primary) },
                onAssignGuide = { viewModel.closeMenu(); onAssignGuide(lc.primary.id) },
                onPlayVariant = { viewModel.closeMenu(); play(it.id) },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * Live TV: the channel under the cursor plays behind the interface with what is on and what comes next;
 * channels are a row of cards, and Left from the first card opens the list of groups. OK watches full screen, holding OK opens the channel menu.
 */
@Composable
private fun LiveTv(state: BrowserUiState, preview: com.magstrem.core.player.LivePlayerController?, vm: ChannelBrowserViewModel, onPlay: (Long) -> Unit) {
    val focused = state.focused
    val now = System.currentTimeMillis()
    val timeFmt = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    val firstCard = remember { FocusRequester() }
    val cards = remember { FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val rail = com.magstrem.core.designsystem.LocalRailFocus.current
    var groupsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.filter, state.playlistId, state.channels.isNotEmpty()) { if (state.channels.isNotEmpty() && !groupsOpen) firstCard.requestWhenReady() }

    Box(Modifier.fillMaxSize()) {
        // Background: the live picture when it is tuned, otherwise a soft stage with the channel's logo.
        if (preview != null && focused != null && state.previewChannelId == focused.primary.id) {
            com.magstrem.core.player.PlayerVideoSurface(preview.player, Modifier.fillMaxSize())
        } else if (focused != null) {
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(MagColors.AmbientA, MagColors.Night), radius = 900f))) {
                ChannelLogo(focused.primary.logoUrl, focused.primary.name, Modifier.align(Alignment.TopEnd).padding(top = 70.dp, end = 110.dp), size = 96.dp, alternates = focused.logoAlternates)
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to MagColors.scrim(0.8f), 0.32f to MagColors.scrim(0.27f), 0.6f to MagColors.panel(0.73f), 1f to MagColors.panel(0.96f))))

        Column(Modifier.fillMaxSize().padding(top = 26.dp)) {
            // What is on the focused channel.
            Column(Modifier.padding(start = 35.dp, end = 200.dp)) {
                if (focused != null) {
                    val c = focused.primary
                    val p = state.schedule.firstOrNull()?.takeIf { it.isAiringAt(now) } ?: state.nowPlaying[c.remoteId]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(c.name, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 17.sp), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LiveBadge()
                        OutlineBadge(c.number.toString())
                        focused.variants.maxByOrNull { it.quality.rank }?.quality?.takeIf { it != StreamQuality.UNKNOWN }?.let { OutlineBadge(it.label) }
                        if (c.isFavorite) Text("★", color = MagColors.Amber, fontSize = 13.sp)
                        if (state.previewChannelId == c.id) Tag("Live preview")
                    }
                    Text(p?.title ?: "No guide information", style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 36.sp), color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp).widthIn(max = 560.dp))
                    if (p != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${timeFmt.format(Date(p.startMillis))} – ${timeFmt.format(Date(p.stopMillis))}", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.5.sp), color = MagColors.Text)
                            ProgressLine(p.progressAt(now), Modifier.width(110.dp), color = Color.White, height = 3.dp)
                            Text("${((p.stopMillis - now) / 60_000).coerceAtLeast(0)} min left", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.5.sp), color = MagColors.Text)
                        }
                        p.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.5.sp, lineHeight = 17.sp), color = MagColors.TextOnArt, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp).widthIn(max = 520.dp)) }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // The current group; Left from the first channel opens the list of groups.
            Row(Modifier.padding(start = 35.dp, end = 35.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val group = when (val f = state.filter) {
                    CategoryFilter.All -> "All channels"
                    CategoryFilter.Favorites -> "Favourites"
                    is CategoryFilter.Category -> state.categories.firstOrNull { it.id == f.id }?.name ?: "Group"
                }
                val playlist = state.playlists.takeIf { it.size > 1 }?.firstOrNull { it.id == state.playlistId }?.name
                Text("‹  " + listOfNotNull(playlist, group).metaLine(), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute, maxLines = 1)
                Text("${state.channels.size} channels", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Mute)
                Spacer(Modifier.weight(1f))
                com.magstrem.core.designsystem.TvButtonRow {
                    val pr = state.probe
                    if (pr == null) MagChip("Check streams", selected = false, onClick = vm::checkStreams)
                    else MagChip(if (pr.done < pr.total) "Checking ${pr.done} of ${pr.total}. OK: stop" else "${pr.reachable} of ${pr.total} online", selected = true, onClick = vm::cancelProbe)
                }
            }
            // Channels.
            if (state.channels.isEmpty()) {
                StateMessage("Nothing here", "This list is empty. Hold OK on a channel to add it to Favorites.")
            } else {
                TvLazyRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(11.dp), contentPadding = PaddingValues(start = Spacing.ContentStart, end = Spacing.SafeHorizontal, top = 12.dp, bottom = Spacing.SafeVertical),
                    focusRequester = cards, onLeftEdge = { groupsOpen = true },
                ) {
                    itemsIndexed(state.channels, key = { _, lc -> lc.primary.id }) { i, lc ->
                        ChannelCard(lc, state.nowPlaying[lc.primary.remoteId], now, onFocus = { vm.focus(lc) }, onClick = { onPlay(lc.primary.id) }, onLongClick = { vm.openMenu(lc) },
                            modifier = if (i == 0) Modifier.focusRequester(firstCard) else Modifier)
                    }
                }
            }
            // What comes next on the focused channel.
            Row(Modifier.padding(start = 35.dp, top = 8.dp, bottom = 22.dp).height(26.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                state.schedule.filter { it.startMillis > now }.take(4).forEach { p ->
                    Row(Modifier.clip(PillShape).background(MagColors.overlay(0.12f)).padding(horizontal = 11.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(timeFmt.format(Date(p.startMillis)), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp), color = MagColors.Text)
                        Text(p.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
                    }
                }
            }
        }
        GroupsPanel(
            open = groupsOpen,
            entries = buildList {
                if (state.playlists.size > 1) state.playlists.forEach { add(GroupEntry("pl${it.id}", it.name, selected = it.id == state.playlistId, section = "Playlists")) }
                val section = if (state.playlists.size > 1) "Groups" else null
                add(GroupEntry("fav", "Favourites", selected = state.filter == CategoryFilter.Favorites, section = section))
                add(GroupEntry("all", "All channels", selected = state.filter == CategoryFilter.All, section = section))
                state.categories.forEach { add(GroupEntry("c${it.id}", it.name, it.channelCount, selected = state.filter == CategoryFilter.Category(it.id), section = section)) }
            },
            onPick = { e ->
                when {
                    e.key == "fav" -> vm.selectFilter(CategoryFilter.Favorites)
                    e.key == "all" -> vm.selectFilter(CategoryFilter.All)
                    e.key.startsWith("pl") -> vm.selectPlaylist(e.key.removePrefix("pl").toLong())
                    else -> vm.selectFilter(CategoryFilter.Category(e.key.removePrefix("c").toLong()))
                }
                groupsOpen = false
                scope.launch { firstCard.requestWhenReady() }
            },
            onClose = { toRail ->
                groupsOpen = false
                scope.launch { if (toRail && rail != null) runCatching { rail.requestFocus() } else cards.requestWhenReady() }
            },
        )
    }
}

@Composable
private fun ChannelCard(lc: LogicalChannel, programme: EpgProgramme?, now: Long, onFocus: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = lc.primary
    Column(modifier.width(140.dp)) {
        MagFocusSurface(
            onClick = onClick, onLongClick = onLongClick, container = MagColors.overlay(0.18f), border = MagColors.overlay(0.2f), focusedScale = com.magstrem.core.designsystem.FocusSpec.CARD_SCALE,
            modifier = Modifier.fillMaxWidth().height(78.dp).onFocusChanged { if (it.isFocused) onFocus() },
        ) {
            Text(c.number.toString(), style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextSecondary, modifier = Modifier.align(Alignment.TopStart).padding(7.dp))
            Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (lc.hasAlternatives) Text("+${lc.variants.size - 1}", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextSecondary)
                lc.variants.maxByOrNull { it.quality.rank }?.quality?.takeIf { it != StreamQuality.UNKNOWN }?.let { Text(it.label, style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextSecondary) }
                if (c.health?.reachable == false) Text("OFFLINE", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.Live)
            }
            val otherLogos = remember(lc) { lc.logoAlternates }
            if (c.logoUrl.isNullOrBlank() && otherLogos.isEmpty()) {
                Text(c.name, style = MaterialTheme.typography.titleLarge.copy(fontSize = 13.5.sp, lineHeight = 15.sp), color = MagColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp))
            } else ChannelLogo(c.logoUrl, c.name, Modifier.align(Alignment.Center), size = 40.dp, alternates = otherLogos)
            if (c.isFavorite) Text("★", color = MagColors.Amber, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 9.dp))
            if (programme != null) ProgressLine(programme.progressAt(now), Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 22.dp, bottom = 7.dp), color = Color.White, height = 2.5.dp)
        }
        Text(c.name, style = MaterialTheme.typography.titleMedium.copy(fontSize = 12.sp), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
        Text(programme?.title ?: if (c.epgChannelId == null) "No guide data" else "", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChannelMenu(
    channel: LogicalChannel,
    inFavorites: Boolean,
    onFavorite: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onHide: () -> Unit,
    onAssignGuide: () -> Unit,
    onPlayVariant: (Channel) -> Unit,
    modifier: Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(channel.primary.id) { runCatching { focus.requestFocus() } }
    val c = channel.primary
    GlassPanel(modifier.fillMaxHeight().width(440.dp).padding(vertical = 24.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(c.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 12.dp), maxLines = 2) }
            item { MenuItem(if (c.isFavorite) "Remove from favorites" else "Add to favorites", onFavorite, Modifier.focusRequester(focus)) }
            if (inFavorites) {
                item { MenuItem("Move up", onMoveUp) }
                item { MenuItem("Move down", onMoveDown) }
            }
            item { MenuItem(if (c.epgChannelId == null) "Assign guide…" else "Change guide…", onAssignGuide, supporting = c.epgStatus?.name?.lowercase()?.let { "Current link: $it" }) }
            item { MenuItem("Hide channel", onHide, supporting = "Hidden channels can be restored in Settings") }
            if (channel.hasAlternatives) {
                item { Text("Versions", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 12.dp)) }
                items(channel.variants, key = { it.id }) { v ->
                    MenuItem(v.name, { onPlayVariant(v) }, supporting = listOfNotNull("Ch ${v.number}", v.quality.label.ifEmpty { null }, v.health?.label).metaLine())
                }
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, supporting: String? = null) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = supporting?.let { { Text(it) } },
    )
}
