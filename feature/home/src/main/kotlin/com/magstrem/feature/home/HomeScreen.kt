package com.magstrem.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory

@Composable
fun HomeScreen(
    onPlay: (Long) -> Unit,
    onOpenCategory: (Long, Long) -> Unit,
    onAddPlaylist: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        when {
            state.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            state.playlists.isEmpty() -> StateMessage(
                title = "Welcome to MagStrem AI",
                message = "Add your IPTV playlist (M3U URL or Xtream Codes login) to get started. MagStrem does not provide any channels.",
                actionLabel = "Add playlist",
                onAction = onAddPlaylist,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("MagStrem", style = MaterialTheme.typography.displaySmall, color = LocalMagAccent.current.color)
                        if (state.refreshing) {
                            LoadingSpinner(size = 24.dp)
                            Text("Updating playlists and guide…", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                        }
                    }
                }
                if (state.recent.isNotEmpty()) item { ChannelRow("Continue watching", state.recent, onPlay) }
                if (state.favorites.isNotEmpty()) item { ChannelRow("Favorite channels", state.favorites, onPlay) }
                if (state.categories.isNotEmpty()) item { CategoryRow(state.playlists.first().name, state.categories, onOpenCategory) }
                if (state.recent.isEmpty() && state.favorites.isEmpty()) item {
                    Text(
                        "Tip: open Live TV and long-press a channel to add it to Favorites. Recently watched channels appear here.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(title: String, channels: List<Channel>, onPlay: (Long) -> Unit) {
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(channels, key = { it.id }) { ch -> ChannelCard(ch) { onPlay(ch.id) } }
        }
    }
}

@Composable
private fun ChannelCard(channel: Channel, onClick: () -> Unit) {
    MagFocusSurface(onClick = onClick, modifier = Modifier.size(width = 240.dp, height = 140.dp)) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                ChannelLogo(channel.logoUrl, channel.name, size = 64.dp)
                Badge(channel.number.toString())
            }
            Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CategoryRow(playlistName: String, categories: List<ChannelCategory>, onOpen: (Long, Long) -> Unit) {
    Column {
        SectionTitle("Browse $playlistName")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(categories, key = { it.id }) { c ->
                MagFocusSurface(onClick = { onOpen(c.playlistId, c.id) }, modifier = Modifier.size(width = 220.dp, height = 96.dp)) {
                    Box(Modifier.fillMaxSize().padding(16.dp)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${c.channelCount} channels", Modifier.align(Alignment.BottomStart), style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                    }
                }
            }
        }
    }
}
