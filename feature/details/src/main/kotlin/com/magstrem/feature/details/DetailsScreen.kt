package com.magstrem.feature.details

import com.magstrem.core.designsystem.bleedStart

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.blur
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.playback.StreamTags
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
import com.magstrem.core.designsystem.tvRowGroup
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
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.Credit
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.MetadataTitle
import com.magstrem.core.model.WatchProgress
import kotlinx.serialization.Serializable
import com.magstrem.core.model.metaLine

@Serializable data class DetailsRoute(val key: String)

fun NavGraphBuilder.detailsScreen(
    onPlay: (MediaItem, Boolean) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearch: (String) -> Unit,
    onPlaySource: (MediaItem, String) -> Unit = { _, _ -> },
    onPerson: (Credit) -> Unit = {},
    onStudio: (Long, String) -> Unit = { _, _ -> },
    onGenre: (Long, String) -> Unit = { _, _ -> },
) {
    composable<DetailsRoute> { DetailsScreen(onPlay, onOpen, onSearch, onPlaySource, onPerson, onStudio, onGenre) }
}

/** Opens a YouTube trailer in the YouTube app, else in a browser; the words to show when neither is on this TV. */
internal fun openYoutube(context: android.content.Context, id: String): String? =
    com.magstrem.core.designsystem.YouTubeHandoff.open(context, id, what = "This trailer")

/** Over the expanded trailer: what it is, sound on or off, back to the title, close. */
@Composable
private fun TrailerControls(t: com.magstrem.core.model.Trailer, audio: com.magstrem.core.playback.TrailerAudio.State, onMute: () -> Unit, onCollapse: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val first = remember { FocusRequester() }
    LaunchedEffect(t) { first.requestWhenReady() }
    androidx.activity.compose.BackHandler(onBack = onCollapse)
    Column(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.Night.copy(alpha = 0.85f))))
            .padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 30.dp)
            // The page behind keeps its buttons: the cursor stays on these while the trailer fills the screen.
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(t.title, style = MaterialTheme.typography.titleLarge, color = MagColors.Text)
        Text("Trailer\u2003${t.source}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        TvButtonRow(atScreenEdge = false) {
            MagButton(if (audio.muted) "Sound on" else "Mute", onMute, Modifier.focusRequester(first))
            MagButton("Back to the title", onCollapse)
            MagButton("Close trailer", onClose)
            if (audio.audioBusy) Text("Audio busy: another app has the sound", style = MaterialTheme.typography.bodyMedium, color = MagColors.Warning, modifier = Modifier.align(Alignment.CenterVertically))
        }
    }
}

private fun timeLabel(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/**
 * Title page in two panes over the title's own artwork.
 *
 * Left: what it is (title, tagline, year, runtime, maturity rating, verified quality), the ratings the sources
 * publish (IMDb, Rotten Tomatoes critics, Metacritic, TMDB users; a rating no source gave is never shown), the
 * synopsis, Play / Resume (where the cursor lands), cast and crew (select a person for their other titles),
 * and titles like it. Right: for a film, every way to play it, best first, with filters; for a series, the
 * seasons and their episodes (OK plays, hold OK or Menu lists that episode's sources).
 */
@Composable
fun DetailsScreen(
    onPlay: (MediaItem, Boolean) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearch: (String) -> Unit,
    onPlaySource: (MediaItem, String) -> Unit = { _, _ -> },
    onPerson: (Credit) -> Unit = {},
    onStudio: (Long, String) -> Unit = { _, _ -> },
    onGenre: (Long, String) -> Unit = { _, _ -> },
    viewModel: DetailsViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.reload() }
    val item = s.details?.item ?: s.item
    // The title's own colour on its page when the viewer chose artwork accents; the theme's accent otherwise.
    val fromArt = com.magstrem.core.designsystem.LocalAppearance.current.accent == com.magstrem.core.model.AccentSource.FromArtwork
    val accent = rememberArtworkAccent((item?.posterUrl ?: item?.backdropUrl).takeIf { fromArt }, debounceMs = 800)
    val playFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    // The cursor lands on Play / Resume as soon as that button exists; a series' button waits for its episodes.
    val playTarget = item?.let { if (it.type == MediaType.SERIES) s.upNext else it.takeIf { i -> i.isPlayable } }
    var landed by remember(item?.key) { mutableStateOf(false) }
    LaunchedEffect(item?.key, playTarget?.key) { if (!landed && playTarget != null) landed = playFocus.requestWhenReady() }
    // A source chosen in a list: a library copy plays as itself, an add-on stream as the title it was found for.
    // Only direct streams reach the player: a torrent explains what it needs, a web page opens in the browser.
    var needsDebrid by remember { mutableStateOf<Pair<MediaItem, VodSource>?>(null) }
    val debridService = remember { viewModel.debridService() }
    var externalNote by remember { mutableStateOf<String?>(null) }
    // The 24/7 channel panel: asking (null id, no note), making it, then the result.
    var channelPanel by remember { mutableStateOf<SeriesChannelPanel?>(null) }
    var trailerNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(trailerNote) { if (trailerNote != null) { kotlinx.coroutines.delay(5_000); trailerNote = null } }
    val context = androidx.compose.ui.platform.LocalContext.current
    val playSource: (MediaItem, VodSource) -> Unit = { forItem, src ->
        when (src.playability) {
            com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED -> needsDebrid = forItem to src
            com.magstrem.core.model.StreamPlayability.EXTERNAL_ONLY -> src.externalUrl?.let { url ->
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { externalNote = "This TV has no web browser to open that link." }
            }
            else -> src.item?.let { onPlay(it, false) } ?: onPlaySource(forItem, src.id)
        }
    }

    CompositionLocalProvider(LocalMagAccent provides (accent?.let { MagAccent(it) } ?: LocalMagAccent.current)) {
        Box(Modifier.fillMaxSize().background(MagColors.Background)) {
            if (item == null) {
                if (s.error != null) StateMessage("Unavailable", s.error, Modifier.align(Alignment.Center)) else LoadingSpinner(Modifier.align(Alignment.Center))
                return@Box
            }
            // The trailer plays behind the title while collapsed (silent), and over everything when expanded.
            s.trailer?.let { t ->
                com.magstrem.core.player.TrailerVideo(
                    t, volume = if (s.trailerAudio.muted) 0f else 1f, onEnded = viewModel::closeTrailer,
                    modifier = Modifier.fillMaxSize().zIndex(if (s.trailerAudio.expanded) 10f else 0f),
                )
            }
            Backdrop((item.backdropUrl ?: item.posterUrl).takeIf { s.trailer == null }, accent)
            Row(Modifier.fillMaxSize().padding(start = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) com.magstrem.core.designsystem.Spacing.SafeHorizontal else 35.dp, end = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) com.magstrem.core.designsystem.Spacing.SafeHorizontal else 26.dp, top = 30.dp)) {
                // ---- Left: the title ----
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                val headerScroll = com.magstrem.core.designsystem.rememberHeaderScroll(listState)
                com.magstrem.core.designsystem.ProvideTvScroll(headerScroll.spec) {
                    LazyColumn(
                        Modifier.weight(0.5f).fillMaxSize().focusRestorer(), state = listState,
                        contentPadding = PaddingValues(bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item(key = "header", contentType = "header") {
                            Box(headerScroll.header) {
                                Header(
                                    item, s, playTarget, playFocus, onPlay, viewModel::toggleWatched,
                                    onSources = {
                                        if (item.type == MediaType.MOVIE) sourcesFocus.requestFocusSafely()
                                        else playTarget?.let(viewModel::showSources)
                                    },
                                    onChannel = { channelPanel = SeriesChannelPanel() },
                                    onPlaySource = { src -> playSource(item, src) },
                                    onTrailer = {
                                        val t = s.trailer ?: s.trailers.firstOrNull()
                                        when {
                                            t == null -> Unit
                                            t.playsHere -> viewModel.openTrailer(t)
                                            else -> trailerNote = openYoutube(context, t.youtubeId!!)
                                        }
                                    },
                                )
                            }
                        }
                        s.details?.let { d ->
                            if (d.cast.isNotEmpty()) item(key = "cast", contentType = "people") { People("Cast", d.cast, onPerson) }
                            if (d.directors.isNotEmpty() || d.writers.isNotEmpty()) item(key = "crew", contentType = "people") { People("Crew", d.directors + d.writers, onPerson) }
                            val studio = d.studioId?.let { id -> d.studioName?.let { id to it } }
                            if (studio != null || d.genreIds.isNotEmpty()) item(key = "explore", contentType = "row") { Explore(studio, d.genreIds, onStudio, onGenre) }
                        }
                        if (s.related.isNotEmpty()) item(key = "related", contentType = "row") { Related(s.related, onOpen) }
                        s.details?.similar?.takeIf { it.isNotEmpty() }?.let { similar -> item(key = "similar", contentType = "row") { Similar(similar, onSearch) } }
                    }
                }
                Spacer(Modifier.width(22.dp))
                // ---- Right: how to watch it ----
                Box(
                    Modifier.weight(0.5f).fillMaxSize().padding(bottom = 26.dp)
                        .clip(RoundedCornerShape(5.dp)).background(MagColors.panel(0.76f))
                        .padding(start = 16.dp, end = 14.dp, top = 16.dp),
                ) {
                    if (item.type == MediaType.SERIES) EpisodesPane(s, viewModel, onPlay = { onPlay(it, false) }, onSources = viewModel::showSources)
                    else SourcesPane(
                        s.sources, sourcesFocus, onPick = { playSource(item, it) }, onlyPlayable = s.onlyPlayable, onTogglePlayable = viewModel::toggleOnlyPlayable, links = s.links,
                        check = s.check, onTest = viewModel::testSource, onCloseInfo = viewModel::clearCheck, debridSet = s.debridSet, addonNote = s.addonNote, addonReport = s.addonReport,
                    )
                }
            }
            // ---- An episode's sources, over the right pane ----
            s.sourcesFor?.takeIf { it.type == MediaType.EPISODE }?.let { ep ->
                SourcesDrawer(ep, s.drawerSources, onPick = { src -> viewModel.hideSources(); playSource(ep, src) }, onClose = viewModel::hideSources, modifier = Modifier.align(Alignment.CenterEnd), s = s, viewModel = viewModel)
            }
            // ---- The expanded trailer's controls (Back collapses it; the trailer keeps playing silently behind) ----
            s.trailer?.takeIf { s.trailerAudio.expanded }?.let { t ->
                TrailerControls(t, s.trailerAudio, onMute = viewModel::toggleTrailerMute, onCollapse = viewModel::collapseTrailer, onClose = viewModel::closeTrailer, modifier = Modifier.align(Alignment.BottomStart).zIndex(11f))
            }
            trailerNote?.let { note ->
                com.magstrem.core.designsystem.GlassPanel(Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp)) { Text(note, style = MaterialTheme.typography.bodyLarge) }
            }
            needsDebrid?.let { (forItem, src) ->
                val first = remember { FocusRequester() }
                LaunchedEffect(src.id) { first.requestWhenReady() }
                androidx.activity.compose.BackHandler { needsDebrid = null }
                com.magstrem.core.designsystem.GlassPanel(Modifier.align(Alignment.Center).width(600.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (debridService != null) {
                            // Asked every time: playing adds the torrent to the viewer's own account.
                            Text("Play with ${debridService.label}?", style = MaterialTheme.typography.headlineSmall)
                            Text(
                                "${src.provider} lists this as a torrent. ${debridService.label} fetches it into your account and gives a normal link that " +
                                    "plays here (MagStrem never downloads or shares torrents itself). This adds it to your ${debridService.label} list." +
                                    if (src.debridCached == true) " It is already cached, so it should start at once." else "",
                                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                            )
                            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                com.magstrem.core.designsystem.MagButton("Play with ${debridService.label}", { needsDebrid = null; onPlaySource(forItem, src.id) }, modifier = Modifier.focusRequester(first))
                                com.magstrem.core.designsystem.MagButton("Cancel", { needsDebrid = null })
                            }
                        } else {
                            Text("This is a plain torrent link", style = MaterialTheme.typography.headlineSmall)
                            Text(
                                "${src.provider} sent it without debrid, and MagStrem does not play torrents itself. If you set debrid up in ${src.provider}, " +
                                    "install it here with the address its configure page gives you (Settings → Add-ons): its debrid links then play directly, " +
                                    "with no key needed in MagStrem. A Real-Debrid, TorBox or Premiumize key in Settings → API keys also plays links like this one.",
                                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                            )
                            com.magstrem.core.designsystem.MagButton("OK", { needsDebrid = null }, modifier = Modifier.focusRequester(first))
                        }
                    }
                }
            }
            channelPanel?.let { panel ->
                val first = remember { FocusRequester() }
                LaunchedEffect(panel.busy, panel.note) { if (!panel.busy) first.requestWhenReady() }
                androidx.activity.compose.BackHandler { channelPanel = null }
                Box(Modifier.fillMaxSize().background(MagColors.scrim(0.85f))) // the page dims behind the panel so its text reads
                com.magstrem.core.designsystem.GlassPanel(Modifier.align(Alignment.Center).width(640.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            panel.note != null -> {
                                Text(if (panel.channelId != null) "Channel made" else "No channel made", style = MaterialTheme.typography.headlineSmall)
                                Text(panel.note, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    panel.channelId?.let { id ->
                                        MagButton("Watch now", {
                                            channelPanel = null
                                            onPlay(MediaItem(com.magstrem.core.model.MediaKey.customChannel(id), MediaType.VIDEO, "${item?.title ?: ""} 24/7"), false)
                                        }, Modifier.focusRequester(first), icon = MagIcons.Play)
                                    }
                                    MagButton("Done", { channelPanel = null }, if (panel.channelId == null) Modifier.focusRequester(first) else Modifier)
                                }
                            }
                            panel.busy -> Text("Listing the episodes…", style = MaterialTheme.typography.titleMedium)
                            else -> {
                                Text("A 24/7 channel of ${item?.title ?: "this series"}", style = MaterialTheme.typography.headlineSmall)
                                Text(
                                    "It plays the series around the clock from now, like a TV channel: tune in and an episode is already running. " +
                                        "Episodes come from this series' source; specials (season 0) are left out. An episode without a listed length " +
                                        "counts as 45 minutes, so its times are approximate.",
                                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                                )
                                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val make = { shuffled: Boolean ->
                                        channelPanel = SeriesChannelPanel(busy = true)
                                        viewModel.makeSeriesChannel(shuffled) { id, note -> channelPanel = SeriesChannelPanel(channelId = id, note = note) }
                                        Unit
                                    }
                                    MagButton("In order from S1 E1", { make(false) }, Modifier.focusRequester(first))
                                    MagButton("Shuffled", { make(true) })
                                    MagButton("Cancel", { channelPanel = null })
                                }
                            }
                        }
                    }
                }
            }
            externalNote?.let { note ->
                LaunchedEffect(note) { kotlinx.coroutines.delay(4_000); externalNote = null }
                Text(note, color = MagColors.Amber, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
            }
        }
    }
}

private fun FocusRequester.requestFocusSafely() { runCatching { requestFocus() } }

/** The title's artwork behind both panes: blurred where the TV can do it cheaply, darkened everywhere. */
@Composable
private fun Backdrop(url: String?, accent: Color?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Blur is a GPU effect from Android 12; on TVs Android marks as low on memory the scrim alone does the job.
    val blur = remember {
        android.os.Build.VERSION.SDK_INT >= 31 &&
            !(context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
    }
    if (url != null) AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.bleedStart().fillMaxSize().then(if (blur) Modifier.blur(18.dp) else Modifier),
    )
    Box(Modifier.bleedStart().fillMaxSize().background(Brush.horizontalGradient(0f to MagColors.Night.copy(alpha = 0.92f), 0.5f to MagColors.Night.copy(alpha = if (blur) 0.62f else 0.82f), 1f to MagColors.Night.copy(alpha = if (blur) 0.45f else 0.7f))))
    Box(Modifier.bleedStart().fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, (accent ?: MagColors.Background).copy(alpha = 0.16f), MagColors.Background))))
}

@Composable
private fun Header(
    item: MediaItem,
    s: DetailsUiState,
    target: MediaItem?,
    playFocus: FocusRequester,
    onPlay: (MediaItem, Boolean) -> Unit,
    onToggleWatched: (MediaItem) -> Unit,
    onSources: () -> Unit,
    onTrailer: () -> Unit = {},
    onChannel: (() -> Unit)? = null,
    onPlaySource: (VodSource) -> Unit = {},
) {
    val d = s.details
    Column(Modifier.padding(top = 14.dp)) {
        item.seriesTitle?.let { Tag(it, Modifier.padding(bottom = 6.dp)) }
        val long = item.title.length > 22
        Text(
            item.title, style = MagType.Hero.copy(fontSize = if (long) 30.sp else 40.sp, lineHeight = if (long) 36.sp else 46.sp),
            color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        d?.tagline?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = LocalMagAccent.current.color, modifier = Modifier.padding(top = 4.dp)) }
        Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            item.contentRating?.let { OutlineBadge(it) }
            Text(
                listOfNotNull(item.year?.toString(), item.genres.take(3).joinToString(", ").ifBlank { null }, item.runtimeMs?.let(::timeLabel)).metaLine(),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1,
            )
            item.quality?.badges.orEmpty().forEach { OutlineBadge(it, color = MagColors.Sky) }
        }
        RatingBar(d?.ratings.orEmpty(), item.serverRating)
        item.quality?.readyLine?.let { line ->
            Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ready", style = MagType.Tag, color = MagColors.Ok)
                Text(line, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            hdrNote(item.quality?.hdr)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, modifier = Modifier.padding(top = 2.dp)) }
        }
        item.overview?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextOnArt, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        }
        // The buttons wrap onto a second line rather than squeeze one to an icon (Play, Sources, Mark watched, Trailer…).
        androidx.compose.foundation.layout.FlowRow(
            Modifier.padding(top = 14.dp).tvRowGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val p = target?.progress
            val resumable = p != null && !p.completed && p.positionMs >= WatchProgress.MIN_RESUME_MS
            if (target != null) {
                val label = when {
                    resumable -> "Resume " + timeLabel(p.positionMs)
                    item.type == MediaType.SERIES -> "Play " + target.displayTitle.substringBefore("\u2003")
                    else -> "Play"
                }
                // Add-on links first (Settings → Add-ons): Play takes the best add-on link found so far for a film, so the
                // provider's connection stays free; the provider's copy only when no add-on link plays here (yet).
                // Only add-on links: Play goes to the links found rather than the provider's copy.
                val addonPick = if (s.links.addonsFirst && item.type == MediaType.MOVIE) SourceGroups.bestAddonLink(s.sources.orEmpty(), s.debridSet) else null
                MagButton(label, {
                    when {
                        addonPick != null -> onPlaySource(addonPick)
                        s.links.usesProvider -> onPlay(target, false)
                        else -> onSources()
                    }
                }, Modifier.focusRequester(playFocus), icon = MagIcons.Play)
                if (resumable) MagButton("Start over", { onPlay(target, true) }, icon = MagIcons.Restart)
                MagButton("Sources", onSources, icon = MagIcons.Channels)
                if (item.isPlayable) MagButton(if (p?.completed == true) "Mark unwatched" else "Mark watched", { onToggleWatched(item) })
            }
            // A trailer file plays in the panel; a YouTube one opens the YouTube app.
            s.trailers.firstOrNull()?.let { t ->
                MagButton(
                    when { s.trailer != null && !s.trailerAudio.expanded -> "Expand trailer"; t.playsHere -> "Trailer"; else -> "Trailer on YouTube" },
                    onTrailer, icon = MagIcons.Play,
                )
            }
            onChannel?.takeIf { item.type == MediaType.SERIES }?.let { MagButton("24/7 channel", it, icon = MagIcons.Channels) }
        }
        if (d != null) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (d.directors.isNotEmpty()) Credits("Director", d.directors.take(2).joinToString { it.name })
                d.studioName?.let { Credits("Studio", it) }
            }
        }
        if (d?.metadataSource == null && item.tmdbId == null && item.imdbId == null) {
            Text("Add a TMDB key in Settings → API keys for cast, ratings and similar titles.", style = MaterialTheme.typography.labelMedium, color = MagColors.Mute, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * The ratings sources published for this title, side by side in a fixed order. Rotten Tomatoes is the critics'
 * Tomatometer (OMDb publishes no audience score). With no ratings provider set up, the library's own score.
 */
@Composable
private fun RatingBar(ratings: List<com.magstrem.core.model.Rating>, serverRating: Double?) {
    val order = listOf(com.magstrem.core.model.RatingSource.IMDB, com.magstrem.core.model.RatingSource.ROTTEN_TOMATOES, com.magstrem.core.model.RatingSource.METACRITIC, com.magstrem.core.model.RatingSource.TMDB)
    val shown = order.mapNotNull { src -> ratings.firstOrNull { it.source == src } }
    if (shown.isEmpty() && (serverRating == null || serverRating <= 0)) return
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shown.isEmpty()) RatingTile("Library", "%.1f".format(serverRating))
        shown.forEach { r -> RatingTile(if (r.source == com.magstrem.core.model.RatingSource.ROTTEN_TOMATOES) "Tomatometer" else r.source.label, r.display) }
    }
}

@Composable
private fun RatingTile(label: String, value: String) {
    Column(
        Modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.overlay(0.15f)).padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MagColors.Text)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MagColors.TextSecondary)
    }
}

/** Filters for the sources list. */
private enum class SourceFilter(val label: String, val keep: (VodSource) -> Boolean) {
    ALL("All", { true }),
    UHD("4K", { (it.tags.height ?: 0) >= 2160 }),
    FHD("1080p", { it.tags.height == 1080 }),
    HDR("HDR / DV", { it.tags.hdr != null }),
    LIBRARY("Your library", { it.kind == SourceKind.LIBRARY }),
}

/** Every way to play the film, best first, with quick filters. OK plays; hold OK for the source's full description. */
@Composable
private fun SourcesPane(
    sources: List<VodSource>?,
    firstFocus: FocusRequester,
    onPick: (VodSource) -> Unit,
    onlyPlayable: Boolean = true,
    onTogglePlayable: () -> Unit = {},
    check: SourceCheck? = null,
    onTest: (VodSource) -> Unit = {},
    onCloseInfo: () -> Unit = {},
    links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
    debridSet: Boolean = false,
    addonNote: String? = null,
    addonReport: com.magstrem.core.data.media.AddonReport? = null,
) {
    var filter by rememberSaveable { mutableStateOf(SourceFilter.ALL) }
    var inspect by remember { mutableStateOf<VodSource?>(null) }
    Column {
        SectionTitle("Sources", note = sources?.let { "${it.size} found. Hold OK for details and a test" } ?: "Looking…")
        val present = SourceFilter.entries.filter { f -> f == SourceFilter.ALL || sources.orEmpty().any(f.keep) }
        TvButtonRow(Modifier.padding(bottom = 8.dp), atScreenEdge = false) {
            present.forEach { f -> com.magstrem.core.designsystem.MagChip(f.label, selected = f == filter, onClick = { filter = f }) }
        }
        val hiddenByPlayable = SourceGroups.hiddenCount(sources.orEmpty(), debridSet)
        if (hiddenByPlayable > 0) com.magstrem.core.designsystem.MagChip(
            if (onlyPlayable) SourceGroups.hiddenLabel(sources.orEmpty(), debridSet) else "Showing every stream",
            selected = onlyPlayable, onClick = onTogglePlayable, modifier = Modifier.padding(bottom = 8.dp),
        )
        // Add-ons were not asked (no IMDb id for the title): say why and how to fix it, instead of showing nothing.
        if (addonNote != null && links.usesAddons) Text(
            addonNote, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        // What the add-ons were asked and what each said: a missing link always has a reason on screen.
        if (addonReport != null && links.usesAddons) AddonAnswers(addonReport, Modifier.padding(bottom = 8.dp))
        // Plain torrents hidden: the add-on that sent them has no debrid in the address installed here.
        val torrentNote = if (onlyPlayable && links.usesAddons) SourceGroups.torrentNote(sources.orEmpty(), debridSet) else null
        if (torrentNote != null) Text(
            torrentNote, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        val groups = SourceGroups.arrange(sources.orEmpty().filter(filter.keep), onlyPlayable, links, debridSet)
        when {
            sources == null -> LoadingSpinner(Modifier.padding(top = 30.dp).align(Alignment.CenterHorizontally))
            groups.isEmpty() -> Text(
                when {
                    sources.isNotEmpty() -> "Nothing matches this filter."
                    !links.usesAddons -> "Your provider and servers have no copy of this title. Add-on links are off (Settings → Add-ons → Which links play)."
                    !links.usesProvider -> "No add-on found a link for this title. Your provider's links are off (Settings → Add-ons → Which links play)."
                    else -> "No streams available for this title in your sources or add-ons."
                },
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
            else -> LazyColumn(Modifier.fillMaxSize().focusRestorer(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                var first = true
                groups.forEach { (header, list) ->
                    item(key = "h:$header", contentType = "header") { Tag(header, Modifier.padding(top = 6.dp)) }
                    list.forEach { src ->
                        val isFirst = first.also { first = false }
                        item(key = src.id, contentType = "source") {
                            SourceRow(src, if (isFirst) Modifier.focusRequester(firstFocus) else Modifier, onClick = { onPick(src) }, onLongClick = { inspect = src })
                        }
                    }
                }
            }
        }
    }
    inspect?.let { src -> SourceInfo(src, check?.takeIf { it.sourceId == src.id }, onTest = { onTest(src) }) { inspect = null; onCloseInfo() } }
}

/** The IMDb id add-ons were asked with (and where it came from), then one line per add-on: links, none, error, or no answer. */
@Composable
private fun AddonAnswers(report: com.magstrem.core.data.media.AddonReport, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        report.imdbLine?.let { Text("Add-ons asked with $it", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
        report.answers.forEach { a ->
            val color = when (a.outcome) {
                com.magstrem.core.data.media.AddonAnswer.Outcome.LINKS -> MagColors.Sky
                com.magstrem.core.data.media.AddonAnswer.Outcome.FAILED, com.magstrem.core.data.media.AddonAnswer.Outcome.TIMED_OUT -> MagColors.Amber
                else -> MagColors.TextSecondary
            }
            Text(a.text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SourceRow(src: VodSource, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    MagFocusSurface(onClick = onClick, onLongClick = onLongClick, shape = RoundedCornerShape(4.dp), border = null, focusedScale = 1.02f, container = MagColors.overlay(0.08f), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(src.provider)
                Spacer(Modifier.weight(1f))
                src.tags.sizeBytes?.let { Text(StreamTags.sizeLabel(it), style = MaterialTheme.typography.labelSmall, color = MagColors.TextSecondary) }
                src.tags.seeders?.let { Text("$it peers", style = MaterialTheme.typography.labelSmall, color = MagColors.TextSecondary) }
                // What it takes to play: direct, debrid, or a browser.
                src.playability.chip?.takeIf { src.kind == SourceKind.ADDON }?.let { chip ->
                    OutlineBadge(chip, color = when (src.playability) { com.magstrem.core.model.StreamPlayability.DIRECT -> MagColors.Sky; com.magstrem.core.model.StreamPlayability.DEBRID_REQUIRED -> MagColors.Amber; else -> MagColors.TextSecondary })
                }
                if (src.debridCached == true) OutlineBadge("Cached", color = MagColors.Success)
            }
            Text(src.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val badges = src.tags.badges + listOfNotNull(src.tags.release?.takeIf { it != "REMUX" })
            if (badges.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { badges.forEach { OutlineBadge(it, color = MagColors.Sky) } }
            src.detail?.let { Text(it.replace('\n', ' '), style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Hold OK on a source: everything its add-on or library says about it (never its address, which can carry account details). */
@Composable
private fun SourceInfo(src: VodSource, check: SourceCheck?, onTest: () -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    androidx.activity.compose.BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        com.magstrem.core.designsystem.GlassPanel(Modifier.width(520.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(src.title, style = MaterialTheme.typography.titleMedium)
                Text("${src.kind.label}\u2003${src.provider}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                val t = src.tags
                listOfNotNull(
                    t.height?.let { "Picture: ${it}p" + (t.hdr?.let { h -> ", ${h.label}" } ?: "") },
                    t.codec?.let { "Video: $it" }, t.audio?.let { "Sound: $it" + if (t.atmos) ", Dolby Atmos" else "" },
                    t.release?.let { "Release: $it" }, t.sizeBytes?.let { "Size: ${StreamTags.sizeLabel(it)}" },
                ).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                src.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary) }
                // The test's answer: reachable or not, how fast, what kind of file (never the address).
                check?.let { c ->
                    val r = c.result
                    if (r == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        LoadingSpinner(size = 18.dp); Text("Testing…", color = MagColors.TextSecondary)
                    } else Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(r.summary, style = MaterialTheme.typography.bodyLarge, color = when (r.ok) { true -> MagColors.Sky; false -> MagColors.Live; null -> MagColors.TextSecondary })
                        r.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary) }
                    }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MagButton(if (check?.result != null) "Test again" else "Test stream", onTest, enabled = check?.let { it.result != null } ?: true)
                    MagButton("Close", onClose, Modifier.focusRequester(focus))
                }
            }
        }
    }
}

/** A series: the season chooser, then its episodes. OK plays an episode; hold OK (or Menu) lists its sources. */
@Composable
private fun EpisodesPane(s: DetailsUiState, viewModel: DetailsViewModel, onPlay: (MediaItem) -> Unit, onSources: (MediaItem) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    Column {
        SectionTitle("Episodes")
        if (s.seasons.size > 1) TvLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 8.dp), atScreenEdge = false) {
            items(s.seasons, key = { it.key.encode() }) { season ->
                com.magstrem.core.designsystem.MagChip(season.title, selected = season.key == s.season?.key, onClick = { viewModel.selectSeason(season) })
            }
        }
        if (s.episodes.size > 6) TvButtonRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), atScreenEdge = false) {
            TvTextField(s.episodeQuery, viewModel::setEpisodeQuery, "Find episode", Modifier.width(200.dp), placeholder = "12, s2e5 or a title", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
            MagButton(s.episodeSort.label, viewModel::toggleEpisodeSort, compact = true)
            MagButton(if (s.unwatchedOnly) "Unwatched" else "All", viewModel::toggleUnwatchedOnly, compact = true)
            s.upNext?.let { next ->
                MagButton("Up next", {
                    val i = s.visibleEpisodes.indexOfFirst { it.key == next.key }
                    if (i >= 0) scope.launch { list.animateScrollToItem(i) }
                }, compact = true)
            }
        }
        when {
            s.season != null && s.episodes.isEmpty() -> LoadingSpinner(Modifier.padding(top = 30.dp).align(Alignment.CenterHorizontally))
            s.visibleEpisodes.isEmpty() && s.episodes.isNotEmpty() -> Text("No episodes match.", color = MagColors.TextSecondary)
            else -> LazyColumn(state = list, modifier = Modifier.fillMaxSize().focusRestorer(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(s.visibleEpisodes, key = { it.key.encode() }, contentType = { "episode" }) { ep ->
                    EpisodeRow(ep, upNext = ep.key == s.upNext?.key, onClick = { onPlay(ep) }, onSources = { onSources(ep) })
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: MediaItem, upNext: Boolean, onClick: () -> Unit, onSources: () -> Unit) {
    MagFocusSurface(
        onClick = onClick, onLongClick = onSources, shape = RoundedCornerShape(4.dp), border = null, focusedScale = 1.02f,
        container = if (upNext) MagColors.Sky.copy(alpha = 0.10f) else MagColors.overlay(0.08f),
        modifier = Modifier.fillMaxWidth().height(92.dp)
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onSources(); true } else false },
    ) {
        Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(132.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(MagColors.SurfaceRaised)) {
                (ep.posterUrl ?: ep.backdropUrl)?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                ep.progress?.takeIf { !it.completed && it.fraction > 0f }?.let { pr ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(pr.fraction).height(3.dp).background(MagColors.Sky))
                }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        listOfNotNull(ep.episodeNumber?.let { "E$it" }, ep.title).joinToString("  "),
                        Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (ep.progress?.completed == true) Text("✓ Watched", style = MaterialTheme.typography.labelSmall, color = MagColors.Ok)
                    if (upNext) Text("Up next", style = MaterialTheme.typography.labelSmall, color = MagColors.Sky)
                }
                ep.runtimeMs?.let { Text(timeLabel(it), style = MaterialTheme.typography.labelSmall, color = MagColors.TextSecondary) }
                ep.overview?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** An episode's sources, sliding over the right pane. Back closes it and returns to the episode. */
@Composable
private fun SourcesDrawer(ep: MediaItem, sources: List<VodSource>?, onPick: (VodSource) -> Unit, onClose: () -> Unit, modifier: Modifier, s: DetailsUiState, viewModel: DetailsViewModel) {
    val first = remember { FocusRequester() }
    androidx.activity.compose.BackHandler(onBack = onClose)
    LaunchedEffect(sources?.isNotEmpty()) { if (sources?.isNotEmpty() == true) first.requestWhenReady() }
    Box(
        modifier.fillMaxHeight().width(470.dp).background(Brush.horizontalGradient(0f to MagColors.panel(0.9f), 1f to MagColors.panel(0.98f)))
            .padding(start = 18.dp, end = 18.dp, top = 26.dp),
    ) {
        Column {
            Tag(ep.seriesTitle ?: "Episode")
            Text(ep.displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 10.dp))
            SourcesPane(sources, first, onPick, s.onlyPlayable, viewModel::toggleOnlyPlayable, s.check, viewModel::testSource, viewModel::clearCheck, links = s.links, debridSet = s.debridSet, addonNote = s.drawerNote, addonReport = s.drawerReport)
        }
    }
}

@Composable
private fun Related(items: List<MediaItem>, onOpen: (MediaItem) -> Unit) {
    Column {
        SectionTitle("More from your library", note = "Closest in genre first")
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 2.dp)) {
            items(items, key = { it.key.encode() }, contentType = { "poster" }) { m ->
                com.magstrem.core.designsystem.ComposedPoster(
                    title = m.title, imageUrl = m.posterUrl, onClick = { onOpen(m) }, art = m.posterRef(),
                    rating = m.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                    subtitle = listOfNotNull(m.year?.toString(), m.genres.firstOrNull()).metaLine(), width = 104.dp,
                )
            }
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

/** Ways out to the studio's and genres' pages (TMDB ids; films only, where TMDB lists a company). */
@Composable
private fun Explore(studio: Pair<Long, String>?, genres: List<Pair<Long, String>>, onStudio: (Long, String) -> Unit, onGenre: (Long, String) -> Unit) {
    Column {
        SectionTitle("Explore")
        Row(Modifier.tvRowGroup().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            studio?.let { (id, name) -> com.magstrem.core.designsystem.MagChip(name, false, { onStudio(id, name) }) }
            genres.take(4).forEach { (id, name) -> com.magstrem.core.designsystem.MagChip(name, false, { onGenre(id, name) }) }
        }
    }
}

@Composable
private fun People(title: String, people: List<Credit>, onPerson: (Credit) -> Unit) {
    Column {
        SectionTitle(title, note = "Select someone for their other titles")
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(people.distinctBy { it.name + it.role }, key = { it.name + it.role }, contentType = { "person" }) { c ->
                Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MagFocusSurface(
                        onClick = { onPerson(c) }, enabled = c.tmdbPersonId != null, shape = CircleShape, border = null, focusedScale = 1.08f,
                        container = MagColors.SurfaceRaised, modifier = Modifier.size(80.dp).semantics { contentDescription = c.name },
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (c.imageUrl != null) AsyncImage(model = c.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(c.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = MaterialTheme.typography.titleMedium)
                        }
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
        SectionTitle("Similar titles", note = "Select one to look for it in your sources")
        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(titles, key = { "${it.isTv}${it.tmdbId}" }, contentType = { "poster" }) { t ->
                PosterCard(t.title, t.posterUrl, onClick = { onSearch(t.title) }, subtitle = t.year?.toString(), width = 120.dp, art = t.posterRef())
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

/** The 24/7 channel panel on a series' page: asking, [busy] making it, or the result ([note], with the new channel's id). */
private data class SeriesChannelPanel(val busy: Boolean = false, val channelId: Long? = null, val note: String? = null)
