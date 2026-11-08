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
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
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
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.model.HomeRow
import com.magstrem.core.model.Reminder
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.designsystem.LandscapeCard
import androidx.compose.foundation.layout.Spacer
import java.text.DateFormat
import java.util.Date
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory

@Composable
fun HomeScreen(
    onPlay: (Long) -> Unit,
    onOpenCategory: (Long, Long) -> Unit,
    onAddPlaylist: () -> Unit,
    onSwitchProfile: () -> Unit,
    onSearch: () -> Unit,
    onGuide: () -> Unit,
    onPlayReminder: (Reminder) -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenMedia: (com.magstrem.core.model.MediaItem) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        when {
            state.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            state.playlists.isEmpty() && state.resume.isEmpty() -> StateMessage(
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
                        Spacer(Modifier.weight(1f))
                        MagButton("Search", onSearch)
                        MagButton("TV Guide", onGuide)
                        state.profile?.let { p -> MagButton(p.name, onSwitchProfile) }
                    }
                }
                val enabled = state.layout.filter { it.enabled }.map { it.row }
                enabled.forEach { row ->
                    when (row) {
                        HomeRow.RESUME_MEDIA -> if (state.resume.isNotEmpty()) item(key = row.name) { ResumeRow(row.title, state.resume, onResume) }
                        HomeRow.FOR_YOU_NOW -> if (state.forYouNow.isNotEmpty()) item(key = row.name) { ForYouChannels(row.title, state.forYouNow, onPlay) }
                        HomeRow.FOR_YOU_MEDIA -> if (state.forYouMedia.isNotEmpty()) item(key = row.name) { ForYouMedia(row.title, state.forYouMedia, state.posterDepth, onOpenMedia) }
                        HomeRow.CONTINUE_WATCHING -> if (state.recent.isNotEmpty()) item(key = row.name) { ChannelRow(row.title, state.recent, onPlay) }
                        HomeRow.ON_NOW -> if (state.onNow.isNotEmpty()) item(key = row.name) { OnNowRow(row.title, state.onNow, onPlay) }
                        HomeRow.FAVORITES -> if (state.favorites.isNotEmpty()) item(key = row.name) { ChannelRow(row.title, state.favorites, onPlay) }
                        HomeRow.REMINDERS -> if (state.reminders.isNotEmpty()) item(key = row.name) { ReminderRow(row.title, state.reminders, onPlayReminder) }
                        HomeRow.CATEGORIES -> if (state.categories.isNotEmpty()) item(key = row.name) { CategoryRow(state.playlists.first().name, state.categories, onOpenCategory) }
                    }
                }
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
private fun ResumeRow(title: String, entries: List<ResumeEntry>, onResume: (ResumeEntry) -> Unit) {
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(entries, key = { it.key.encode() }) { e ->
                val label = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber} · ${e.title}" else e.title
                LandscapeCard(
                    title = e.seriesTitle ?: label,
                    subtitle = if (e.seriesTitle != null) label else "${(e.progress.fraction * 100).toInt()}% watched",
                    imageUrl = e.backdropUrl ?: e.posterUrl,
                    progress = e.progress.fraction,
                    onClick = { onResume(e) },
                )
            }
        }
    }
}

@Composable
private fun OnNowRow(title: String, items: List<OnNowItem>, onPlay: (Long) -> Unit) {
    val now = System.currentTimeMillis()
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(items, key = { it.channel.id }) { item ->
                MagFocusSurface(onClick = { onPlay(item.channel.id) }, modifier = Modifier.size(width = 320.dp, height = 140.dp)) {
                    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ChannelLogo(item.channel.logoUrl, item.channel.name, size = 48.dp)
                            Text(item.channel.name, style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(item.programme.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ProgressLine(item.programme.progressAt(now))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReminderRow(title: String, reminders: List<Reminder>, onPlay: (Reminder) -> Unit) {
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(reminders, key = { it.id }) { r ->
                MagFocusSurface(onClick = { onPlay(r) }, modifier = Modifier.size(width = 300.dp, height = 120.dp)) {
                    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${r.channelName} · ${fmt.format(Date(r.startMillis))}", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Recommendations always show why they are there (computed on this TV from your own history). */
@Composable
private fun ForYouChannels(title: String, recs: List<com.magstrem.core.data.RecommendedChannel>, onPlay: (Long) -> Unit) {
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(recs, key = { it.channel.id }) { r ->
                MagFocusSurface(onClick = { onPlay(r.channel.id) }, modifier = Modifier.size(width = 300.dp, height = 140.dp)) {
                    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ChannelLogo(r.channel.logoUrl, r.channel.name, size = 56.dp)
                            Text(r.channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(r.reason, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ForYouMedia(title: String, recs: List<com.magstrem.core.data.RecommendedMedia>, depth: Boolean, onOpen: (com.magstrem.core.model.MediaItem) -> Unit) {
    var focusedIndex by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)) {
            items(recs.size, key = { recs[it].item.key.encode() }) { i ->
                val r = recs[i]
                com.magstrem.core.designsystem.ComposedPoster(
                    title = r.item.title, imageUrl = r.item.posterUrl, subtitle = r.reason, onClick = { onOpen(r.item) },
                    rating = r.item.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                    depth = if (depth && focusedIndex >= 0) (i - focusedIndex).coerceIn(-1, 1).toFloat() else 0f,
                    modifier = Modifier.onFocusChanged { if (it.hasFocus) focusedIndex = i },
                )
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
