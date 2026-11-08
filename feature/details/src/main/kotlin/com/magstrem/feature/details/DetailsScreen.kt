package com.magstrem.feature.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import com.magstrem.core.designsystem.TvTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.LandscapeCard
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.PosterCard
import com.magstrem.core.designsystem.RatingPill
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.rememberArtworkAccent
import com.magstrem.core.model.Credit
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.MetadataTitle
import com.magstrem.core.model.WatchProgress
import kotlinx.serialization.Serializable

@Serializable data class DetailsRoute(val key: String)

fun NavGraphBuilder.detailsScreen(onPlay: (MediaItem, Boolean) -> Unit, onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit) {
    composable<DetailsRoute> { DetailsScreen(onPlay, onOpen, onSearch) }
}

private fun timeLabel(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/**
 * Rich details: backdrop with artwork-derived ambient colour, ratings only from sources that published
 * them, cast & crew, seasons/episodes, similar titles (searchable in the user's own sources).
 */
@Composable
fun DetailsScreen(
    onPlay: (MediaItem, Boolean) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearch: (String) -> Unit,
    viewModel: DetailsViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.reload() }
    val item = s.details?.item ?: s.item
    val accent = rememberArtworkAccent(item?.backdropUrl ?: item?.posterUrl)
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(item?.key) { if (item != null) runCatching { playFocus.requestFocus() } }

    CompositionLocalProvider(LocalMagAccent provides (accent?.let { MagAccent(it) } ?: LocalMagAccent.current)) {
        Box(Modifier.fillMaxSize().background(MagColors.Background)) {
            if (item == null) {
                if (s.error != null) StateMessage("Unavailable", s.error, Modifier.align(Alignment.Center)) else LoadingSpinner(Modifier.align(Alignment.Center))
                return@Box
            }
            item.backdropUrl?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MagColors.Background, MagColors.Background.copy(alpha = 0.85f), Color.Transparent))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, (accent ?: MagColors.Background).copy(alpha = 0.18f), MagColors.Background))))

            val episodeRow = androidx.compose.foundation.lazy.rememberLazyListState()
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            LazyColumn(contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                item { Header(item, s, playFocus, onPlay, viewModel::toggleWatched) }
                if (s.seasons.isNotEmpty()) item { Seasons(s, viewModel::selectSeason) }
                if (s.episodes.size > 6) item {
                    // Episode navigator for long seasons (daily shows, anime): search, order, unwatched only, jump.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvTextField(s.episodeQuery, viewModel::setEpisodeQuery, "Find episode", Modifier.width(320.dp), placeholder = "12, s2e5 or a title", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
                        MagButton(s.episodeSort.label, viewModel::toggleEpisodeSort)
                        MagButton(if (s.unwatchedOnly) "Unwatched only" else "All episodes", viewModel::toggleUnwatchedOnly)
                        s.upNext?.let { next ->
                            MagButton("Jump to ${next.displayTitle.substringBefore(" · ")}", {
                                val i = s.visibleEpisodes.indexOfFirst { it.key == next.key }
                                if (i >= 0) scope.launch { episodeRow.animateScrollToItem(i) }
                            })
                        }
                    }
                }
                if (s.episodes.isNotEmpty()) item {
                    if (s.visibleEpisodes.isEmpty()) Text("No episodes match.", color = MagColors.TextSecondary)
                    LazyRow(state = episodeRow, horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(s.visibleEpisodes, key = { it.key.encode() }) { ep ->
                            LandscapeCard(
                                title = ep.displayTitle, imageUrl = ep.posterUrl ?: ep.backdropUrl,
                                subtitle = listOfNotNull(ep.runtimeMs?.let(::timeLabel), if (ep.progress?.completed == true) "Watched" else null).joinToString(" · "),
                                progress = ep.progress?.takeIf { !it.completed }?.fraction,
                                onClick = { onPlay(ep, false) },
                            )
                        }
                    }
                }
                s.details?.let { d ->
                    if (d.cast.isNotEmpty()) item { People("Cast", d.cast) }
                    if (d.directors.isNotEmpty() || d.writers.isNotEmpty()) item { People("Crew", d.directors + d.writers) }
                    if (d.similar.isNotEmpty()) item { Similar(d.similar, onSearch) }
                }
            }
        }
    }
}

@Composable
private fun Header(item: MediaItem, s: DetailsUiState, playFocus: FocusRequester, onPlay: (MediaItem, Boolean) -> Unit, onToggleWatched: (MediaItem) -> Unit) {
    val d = s.details
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        com.magstrem.core.designsystem.ComposedPoster(
            item.title, item.posterUrl, onClick = {}, width = 240.dp,
            badges = item.quality?.badges.orEmpty(),
            rating = item.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
            studioLogoUrl = d?.studioLogoUrl,
        )
        Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item.seriesTitle?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary) }
            Text(item.title, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            d?.tagline?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = LocalMagAccent.current.color) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                listOfNotNull(item.year?.toString(), item.runtimeMs?.let(::timeLabel), item.contentRating).forEach { Badge(it) }
                item.genres.take(3).forEach { Badge(it) }
            }
            if (d != null && d.ratings.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { d.ratings.forEach { RatingPill(it.source.label, it.display) } }
            }
            item.overview?.let { Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(820.dp)) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                val target = if (item.type == MediaType.SERIES) s.upNext else item.takeIf { it.isPlayable }
                val p = target?.progress
                val resumable = p != null && !p.completed && p.positionMs >= WatchProgress.MIN_RESUME_MS
                if (target != null) {
                    val label = when {
                        resumable -> "Resume " + timeLabel(p!!.positionMs)
                        item.type == MediaType.SERIES -> "Play " + target.displayTitle
                        else -> "Play"
                    }
                    MagButton(label, { onPlay(target, false) }, Modifier.focusRequester(playFocus))
                    if (resumable) MagButton("Start over", { onPlay(target, true) })
                    if (item.isPlayable) MagButton(if (p?.completed == true) "Mark unwatched" else "Mark watched", { onToggleWatched(item) })
                }
            }
            if (d?.metadataSource == null && item.tmdbId == null && item.imdbId == null) {
                Text("Add a TMDB key in Settings → Metadata for cast, ratings and similar titles.", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun Seasons(s: DetailsUiState, onSelect: (MediaItem) -> Unit) {
    Column {
        SectionTitle("Seasons")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(s.seasons, key = { it.key.encode() }) { season ->
                MagButton((if (season.key == s.season?.key) "● " else "") + season.title, { onSelect(season) })
            }
        }
    }
}

@Composable
private fun People(title: String, people: List<Credit>) {
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            items(people.distinctBy { it.name + it.role }) { c ->
                Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(96.dp).clip(CircleShape).background(MagColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                        if (c.imageUrl != null) AsyncImage(model = c.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Text(c.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(c.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    c.role?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

@Composable
private fun Similar(titles: List<MetadataTitle>, onSearch: (String) -> Unit) {
    Column {
        SectionTitle("Similar titles")
        Text("Select one to look for it in your sources.", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(titles, key = { "${it.isTv}${it.tmdbId}" }) { t ->
                PosterCard(t.title, t.posterUrl, onClick = { onSearch(t.title) }, subtitle = t.year?.toString(), width = 150.dp)
            }
        }
    }
}

