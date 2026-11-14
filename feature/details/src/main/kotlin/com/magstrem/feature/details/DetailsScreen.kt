package com.magstrem.feature.details

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.OutlineBadge
import com.magstrem.core.designsystem.Tag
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
import com.magstrem.core.designsystem.TvButtonRow
import com.magstrem.core.designsystem.TvLazyRow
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
import androidx.compose.ui.focus.focusRestorer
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
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to MagColors.Night, 0.38f to MagColors.Night.copy(alpha = 0.8f), 0.75f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, (accent ?: MagColors.Background).copy(alpha = 0.18f), MagColors.Background))))

            val episodeRow = androidx.compose.foundation.lazy.rememberLazyListState()
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            // Back on the buttons, the page returns to its top so the title is never left half scrolled away.
            val headerScroll = com.magstrem.core.designsystem.rememberHeaderScroll(listState)
            com.magstrem.core.designsystem.ProvideTvScroll(headerScroll.spec) {
            LazyColumn(Modifier.focusRestorer(), state = listState, contentPadding = PaddingValues(start = 35.dp, end = 35.dp, top = 0.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item { Box(headerScroll.header) { Header(item, s, playFocus, onPlay, viewModel::toggleWatched) } }
                if (s.seasons.isNotEmpty()) item { Seasons(s, viewModel::selectSeason) }
                if (s.episodes.size > 6) item {
                    // Episode navigator for long seasons (daily shows, anime): search, order, unwatched only, jump.
                    TvButtonRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    TvLazyRow(state = episodeRow, horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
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
                if (s.related.isNotEmpty()) item {
                    Column {
                        SectionTitle("More from your library", note = "Closest in genre first")
                        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 2.dp)) {
                            items(s.related, key = { it.key.encode() }) { m ->
                                com.magstrem.core.designsystem.ComposedPoster(
                                    title = m.title, imageUrl = m.posterUrl, onClick = { onOpen(m) },
                                    rating = m.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                                    subtitle = listOfNotNull(m.year?.toString(), m.genres.firstOrNull()).joinToString(" · "), width = 104.dp,
                                )
                            }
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
}

@Composable
private fun Header(item: MediaItem, s: DetailsUiState, playFocus: FocusRequester, onPlay: (MediaItem, Boolean) -> Unit, onToggleWatched: (MediaItem) -> Unit) {
    val d = s.details
    // Artwork-led header: the backdrop fills the screen behind; text sits on the left over a scrim.
    Column(Modifier.padding(top = 64.dp).widthIn(max = 560.dp)) {
        item.seriesTitle?.let { Tag(it, Modifier.padding(bottom = 6.dp)) }
        val long = item.title.length > 22
        Text(
            item.title, style = MagType.Hero.copy(fontSize = if (long) 32.sp else 44.sp, lineHeight = if (long) 38.sp else 50.sp),
            color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        d?.tagline?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = LocalMagAccent.current.color, modifier = Modifier.padding(top = 4.dp)) }
        Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            item.contentRating?.let { OutlineBadge(it) }
            if (d != null && d.ratings.isNotEmpty()) d.ratings.take(3).forEach { RatingPill(it.source.label, it.display) }
            else item.serverRating?.takeIf { it > 0 }?.let { Text("★ %.1f".format(it), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Amber) }
            Text(
                listOfNotNull(item.year?.toString(), item.genres.take(3).joinToString(", ").ifBlank { null }, item.runtimeMs?.let(::timeLabel)).joinToString("  ·  "),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1,
            )
            item.quality?.badges.orEmpty().forEach { OutlineBadge(it, color = MagColors.Sky) }
        }
        // What the file is, from the server's own analysis of it, before pressing play.
        item.quality?.readyLine?.let { line ->
            Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("READY", style = MagType.Tag, color = MagColors.Ok)
                Text(line, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            hdrNote(item.quality?.hdr)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, modifier = Modifier.padding(top = 2.dp)) }
        }
        item.overview?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextOnArt, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp).width(480.dp))
        }
        TvButtonRow(Modifier.padding(top = 14.dp)) {
            val target = if (item.type == MediaType.SERIES) s.upNext else item.takeIf { it.isPlayable }
            val p = target?.progress
            val resumable = p != null && !p.completed && p.positionMs >= WatchProgress.MIN_RESUME_MS
            if (target != null) {
                val label = when {
                    resumable -> "Resume " + timeLabel(p!!.positionMs)
                    item.type == MediaType.SERIES -> "Play " + target.displayTitle
                    else -> "Play"
                }
                MagButton(label, { onPlay(target, false) }, Modifier.focusRequester(playFocus), icon = MagIcons.Play)
                if (resumable) MagButton("Start over", { onPlay(target, true) }, icon = MagIcons.Restart)
                if (item.isPlayable) MagButton(if (p?.completed == true) "Mark unwatched" else "Mark watched", { onToggleWatched(item) })
            }
        }
        if (d != null) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (d.directors.isNotEmpty()) Credits("Director", d.directors.take(2).joinToString { it.name })
                if (d.cast.isNotEmpty()) Credits("Cast", d.cast.take(4).joinToString { it.name })
                d.studioName?.let { Credits("Studio", it) }
            }
        }
        if (d?.metadataSource == null && item.tmdbId == null && item.imdbId == null) {
            Text("Add a TMDB key in Sources & settings → Metadata for cast, ratings and similar titles.", style = MaterialTheme.typography.labelMedium, color = MagColors.Mute, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun Credits(label: String, names: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text)
        Text(names, style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Seasons(s: DetailsUiState, onSelect: (MediaItem) -> Unit) {
    Column {
        SectionTitle("Seasons")
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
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
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(titles, key = { "${it.isTv}${it.tmdbId}" }) { t ->
                PosterCard(t.title, t.posterUrl, onClick = { onSearch(t.title) }, subtitle = t.year?.toString(), width = 150.dp)
            }
        }
    }
}

/**
 * A plain statement when the file's HDR format is one this TV's display does not report: the picture will
 * then not be shown in that format. Null when the display supports it, or says nothing about HDR at all.
 */
@Composable
private fun hdrNote(hdr: com.magstrem.core.model.HdrFormat?): String? {
    hdr ?: return null
    val context = androidx.compose.ui.platform.LocalContext.current
    val types = remember {
        runCatching {
            @Suppress("DEPRECATION")
            (context.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.hdrCapabilities?.supportedHdrTypes?.toSet()
        }.getOrNull()
    } ?: return null
    val needed = when (hdr) {
        com.magstrem.core.model.HdrFormat.DOLBY_VISION -> android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
        com.magstrem.core.model.HdrFormat.HDR10 -> android.view.Display.HdrCapabilities.HDR_TYPE_HDR10
        com.magstrem.core.model.HdrFormat.HLG -> android.view.Display.HdrCapabilities.HDR_TYPE_HLG
        com.magstrem.core.model.HdrFormat.HDR10_PLUS -> 4 // HDR_TYPE_HDR10_PLUS (API 29)
    }
    return if (needed in types) null else "This TV does not report ${hdr.label} support, so the picture will not be shown in ${hdr.label}."
}
