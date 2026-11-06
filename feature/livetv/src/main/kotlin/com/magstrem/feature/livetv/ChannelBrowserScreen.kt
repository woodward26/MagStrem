package com.magstrem.feature.livetv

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

@Composable
fun ChannelBrowserScreen(
    onPlay: (Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onAssignGuide: (Long) -> Unit,
    viewModel: ChannelBrowserViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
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
            else -> Row(Modifier.fillMaxSize().padding(start = 24.dp, top = 32.dp, end = 32.dp)) {
                CategoryColumn(state, viewModel::selectPlaylist, viewModel::selectFilter)
                Spacer(Modifier.width(24.dp))
                Column(Modifier.weight(1f)) {
                    ProbeBar(state, viewModel::checkStreams, viewModel::cancelProbe)
                    ChannelList(state.channels, state.nowPlaying, onPlay, viewModel::openMenu, Modifier.weight(1f))
                }
            }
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
                onPlayVariant = { viewModel.closeMenu(); onPlay(it.id) },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun ProbeBar(state: BrowserUiState, onCheck: () -> Unit, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val p = state.probe
        if (p == null) {
            com.magstrem.core.designsystem.MagButton("Check streams", onCheck, enabled = state.channels.isNotEmpty())
            Text("Tests each stream in this list, one at a time (never while you are watching).", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        } else {
            if (p.done < p.total) LoadingSpinner(size = 24.dp)
            Text(
                if (p.done < p.total) "Checking ${p.done}/${p.total} · ${p.reachable} online" else "Done: ${p.reachable} of ${p.total} streams online",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (p.done < p.total) com.magstrem.core.designsystem.MagButton("Stop", onCancel)
        }
    }
}

@Composable
private fun CategoryColumn(state: BrowserUiState, onPlaylist: (Long) -> Unit, onFilter: (CategoryFilter) -> Unit) {
    LazyColumn(
        modifier = Modifier.width(300.dp).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 6.dp),
    ) {
        if (state.playlists.size > 1) {
            item { Text("Playlists", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary) }
            items(state.playlists, key = { "pl${it.id}" }) { p ->
                FilterItem(p.name, "${p.channelCount}", selected = p.id == state.playlistId) { onPlaylist(p.id) }
            }
            item { Spacer(Modifier.padding(4.dp)) }
        }
        item { FilterItem("All channels", null, state.filter == CategoryFilter.All) { onFilter(CategoryFilter.All) } }
        item { FilterItem("Favorites", null, state.filter == CategoryFilter.Favorites) { onFilter(CategoryFilter.Favorites) } }
        items(state.categories, key = { "cat${it.id}" }) { c ->
            FilterItem(c.name, c.channelCount.toString(), state.filter == CategoryFilter.Category(c.id)) { onFilter(CategoryFilter.Category(c.id)) }
        }
    }
}

@Composable
private fun FilterItem(title: String, count: String?, selected: Boolean, onClick: () -> Unit) {
    MagFocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.03f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) LocalMagAccent.current.color else MagColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) Text(count, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
        }
    }
}

@Composable
private fun ChannelList(
    channels: List<LogicalChannel>,
    nowPlaying: Map<String, EpgProgramme>,
    onPlay: (Long) -> Unit,
    onMenu: (LogicalChannel) -> Unit,
    modifier: Modifier,
) {
    if (channels.isEmpty()) {
        Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
            StateMessage("Nothing here", "This list is empty. Long-press a channel to add it to Favorites.")
        }
        return
    }
    val now = System.currentTimeMillis()
    LazyColumn(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 12.dp)) {
        items(channels, key = { it.primary.id }) { lc ->
            ChannelRow(lc, nowPlaying[lc.primary.remoteId], now, onClick = { onPlay(lc.primary.id) }, onLongClick = { onMenu(lc) })
        }
    }
}

@Composable
private fun ChannelRow(lc: LogicalChannel, programme: EpgProgramme?, now: Long, onClick: () -> Unit, onLongClick: () -> Unit) {
    val channel = lc.primary
    MagFocusSurface(onClick = onClick, onLongClick = onLongClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(channel.number.toString(), modifier = Modifier.width(64.dp), style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
            ChannelLogo(channel.logoUrl, channel.name)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (programme != null) {
                    Text(programme.title, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ProgressLine(programme.progressAt(now), Modifier.padding(top = 6.dp).width(240.dp))
                } else if (channel.epgChannelId == null) {
                    Text("No guide data", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary.copy(alpha = 0.6f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                channel.health?.label?.let { Badge(it, color = if (channel.health?.reachable == false) MagColors.Live else MagColors.SurfaceRaised) }
                if (lc.hasAlternatives) Badge("+${lc.variants.size - 1} versions")
                if (channel.quality != StreamQuality.UNKNOWN) Badge(channel.quality.label)
                if (channel.isFavorite) Icon(Icons.Filled.Star, contentDescription = "Favorite", tint = LocalMagAccent.current.color)
            }
        }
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
                    MenuItem(v.name, { onPlayVariant(v) }, supporting = listOfNotNull("Ch ${v.number}", v.quality.label.ifEmpty { null }, v.health?.label).joinToString(" · "))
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
