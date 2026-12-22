package com.magstrem.feature.sports

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import com.magstrem.core.designsystem.onBackKey
import androidx.compose.foundation.background
import androidx.compose.ui.input.key.type
import com.magstrem.core.designsystem.Spacing
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.shape.RoundedCornerShape
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.LocalMagFocused
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.Panel
import com.magstrem.core.designsystem.ScoreCard
import com.magstrem.core.designsystem.ScreenHeader
import com.magstrem.core.designsystem.StatComparison
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TeamCrest
import com.magstrem.core.designsystem.abbr
import com.magstrem.core.designsystem.isLiveNow
import com.magstrem.core.designsystem.kickoffText
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.statusText
import com.magstrem.core.model.EventKind
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.MatchEvent
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.TeamSide
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Highlights from both sources as 16:9 cards with the source's badge: red for YouTube, the accent for an add-on. */
@Composable
private fun HighlightsGrid(items: List<com.magstrem.core.data.highlights.HighlightItem>?, hasYouTubeKey: Boolean, onOpen: (com.magstrem.core.data.highlights.HighlightItem) -> Unit) {
    when {
        items == null -> Box(Modifier.fillMaxSize()) { LoadingSpinner(Modifier.align(Alignment.Center)) }
        items.isEmpty() -> StateMessage(
            "No highlights yet",
            (if (hasYouTubeKey) "" else "Add your YouTube key in Settings → API keys to find highlights of today's and yesterday's games. ") +
                "A Stremio add-on with sports or replay catalogs adds its titles here too.",
        )
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(4), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 10.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items, key = { it.id }) { h ->
                MagFocusSurface(onClick = { onOpen(h) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(4.dp), focusedScale = 1.03f) {
                    Column {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MagColors.S2)) {
                            h.imageUrl?.let { coil3.compose.AsyncImage(model = it, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                            val youtube = h.source == com.magstrem.core.data.highlights.HighlightSource.YOUTUBE
                            Text(
                                h.source.badge, style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                color = if (youtube) androidx.compose.ui.graphics.Color.White else MagColors.OnSky,
                                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(if (youtube) MagColors.Live else MagColors.Sky, RoundedCornerShape(2.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Text(h.title, style = MaterialTheme.typography.titleSmall, color = MagColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(h.sourceName, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Sports hub: today's games as score cards, filterable by sport or "live now", with the user's channel for each. */
@Composable
fun SportsHubScreen(
    onOpenFixture: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onPlayMedia: (String) -> Unit = {},
    onPlayChannel: (Long) -> Unit = {},
    viewModel: SportsHubViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val highlights by viewModel.highlights.collectAsStateWithLifecycle()
    val window by viewModel.window.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) { if (note != null) { kotlinx.coroutines.delay(4_000); note = null } }
    val first = remember { FocusRequester() }
    val channelsEntry = remember { FocusRequester() }
    val featured = s.featured { f -> viewModel.isFavorite(f.home, s.favorites) || viewModel.isFavorite(f.away, s.favorites) }
    val featuredChannels = featured?.let { s.channels[it.id] }.orEmpty()
    val playing = featuredChannels.firstOrNull { it.channelId == s.windowChannelId }
    LaunchedEffect(featured != null || s.visible.isNotEmpty()) { if (featured != null || s.visible.isNotEmpty()) first.requestWhenReady() }
    // The hub opens on the game window. On a slow device the app's rule that focus is never lost can enter the page
    // first, on the filter chips below the window, and the list scrolls the window and scoreboard off the top. The
    // first time a featured game is shown: back to the top and into the window, asking again until it has the cursor.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var featuredShown by remember { mutableStateOf(false) }
    var windowFocused by remember { mutableStateOf(false) }
    LaunchedEffect(featured != null) {
        if (featured == null || featuredShown) return@LaunchedEffect
        featuredShown = true
        repeat(10) {
            listState.scrollToItem(0)
            first.requestWhenReady()
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            if (windowFocused) return@LaunchedEffect
        }
    }

    // The window plays while the hub is on screen; full screen takes its player along, Back brings it back running.
    DisposableEffect(Unit) {
        viewModel.startWindow()
        onDispose { viewModel.stopWindow() }
    }
    val suspended = remember { booleanArrayOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { window?.let { it.suspendPlayback(); suspended[0] = true } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { if (suspended[0]) { suspended[0] = false; window?.resumePlayback() } }
    val fullScreen: (Long) -> Unit = { id -> viewModel.handOffWindow(id); onPlayChannel(id) }

    AmbientBackground {
        Column(Modifier.fillMaxSize().padding(start = Spacing.ContentStart, top = Spacing.SafeVertical, end = Spacing.SafeHorizontal)) {
            val day = if (s.date == LocalDate.now()) "Today, " + s.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) else s.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
            ScreenHeader("Sports Hub", caption = com.magstrem.core.model.MetaLine.of(day, "${s.fixtures.size} games", "${s.liveCount} live"))
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Amber, modifier = Modifier.padding(vertical = 4.dp)) }
            // While the guide downloads, games may not have their channels yet: say so instead of showing none.
            s.guideStatus?.let { status ->
                Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoadingSpinner(size = 16.dp)
                    Text("Updating the TV guide to find the channels showing these games: $status", style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky, maxLines = 1)
                }
            }
            val chips: @Composable () -> Unit = {
                Row(Modifier.tvRowGroup().fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    MagChip("All", selected = s.sport == null && !s.liveOnly && !s.highlightsMode, onClick = { viewModel.selectSport(null) })
                    if (s.liveCount > 0) MagChip("Live now", selected = s.liveOnly, onClick = viewModel::showLiveOnly)
                    MagChip("Highlights", selected = s.highlightsMode, onClick = viewModel::showHighlights)
                    s.sports.forEach { sp -> MagChip(sp.label, selected = s.sport == sp, onClick = { viewModel.selectSport(sp) }) }
                    Spacer(Modifier.weight(1f))
                    MagChip("‹", selected = false, onClick = { viewModel.shiftDay(-1) })
                    MagChip("Today", selected = false, onClick = viewModel::today)
                    MagChip("›", selected = false, onClick = { viewModel.shiftDay(1) })
                    MagChip("Sources", selected = false, onClick = onOpenSettings, icon = MagIcons.Settings)
                }
            }
            when {
                s.highlightsMode -> {
                    chips()
                    HighlightsGrid(highlights, viewModel.hasYouTubeKey) { item ->
                        // YouTube opens in the YouTube app; an add-on's replay plays in the app's own player.
                        when (val r = com.magstrem.core.data.highlights.PlaybackRouter.route(item)) {
                            is com.magstrem.core.data.highlights.PlaybackRouter.Route.OpenYouTubeApp -> note = com.magstrem.core.designsystem.YouTubeHandoff.open(context, r.videoId, "This highlight")
                            is com.magstrem.core.data.highlights.PlaybackRouter.Route.PlayInPlayer -> onPlayMedia(r.mediaKey)
                        }
                    }
                }
                s.configured == false -> StateMessage("Sports data is off", "Turn on ESPN or add a football-data.org / TheSportsDB key in Sources.", actionLabel = "Sports sources", onAction = onOpenSettings)
                s.loading && s.fixtures.isEmpty() -> Box(Modifier.fillMaxSize()) { LoadingSpinner(Modifier.align(Alignment.Center)) }
                else -> androidx.compose.foundation.lazy.LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().focusRestorer(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // The featured game: playing on the left, its scoreboard on the right, then every channel showing it.
                    if (featured != null) {
                        // Down from the window or the scoreboard: the channel playing in the window, in the row below.
                        val downTo = if (featuredChannels.any { it.channelId == s.windowChannelId }) channelsEntry else FocusRequester.Default
                        item(key = "top") {
                            Row(Modifier.fillMaxWidth().height(TOP_HEIGHT), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                GameWindow(
                                    game = featured, channel = playing,
                                    video = window?.takeIf { s.windowChannelId != null && s.windowNote == null }?.let { c -> { com.magstrem.core.player.StageVideo(c.player, Modifier.fillMaxSize()) } },
                                    note = s.windowNote,
                                    onClick = { s.windowChannelId?.let(fullScreen) ?: onOpenFixture(featured.id) },
                                    modifier = Modifier.fillMaxHeight().aspectRatio(16f / 9f).focusRequester(first).focusProperties { down = downTo }
                                        .onFocusChanged { windowFocused = it.hasFocus },
                                )
                                GameScoreboard(
                                    featured, playing ?: featuredChannels.firstOrNull(), onClick = { onOpenFixture(featured.id) },
                                    modifier = Modifier.weight(1f).fillMaxHeight().focusProperties { down = downTo },
                                )
                            }
                        }
                        if (featuredChannels.isNotEmpty()) item(key = "channels") {
                            SameGameChannels(featuredChannels, s.windowChannelId, entry = channelsEntry, onPick = { c ->
                                // The one already playing goes full screen; another starts in the window.
                                if (c.channelId == s.windowChannelId && window != null) fullScreen(c.channelId) else viewModel.pick(c.channelId)
                            })
                        }
                    }
                    item(key = "chips") { chips() }
                    if (s.visible.isEmpty()) item(key = "none") { StateMessage("No games", s.error ?: "Nothing scheduled for this filter on this day.") }
                    if (s.liveNow.isNotEmpty()) item(key = "live") {
                        GameRow(
                            "Live now", "${s.liveNow.size} in progress, ${s.startingSoon} starting soon", s.liveNow, s, featured?.id,
                            onChoose = { f -> if (s.channels[f.id].isNullOrEmpty()) onOpenFixture(f.id) else viewModel.choose(f) },
                            onHold = { f -> onOpenFixture(f.id) },
                            firstFocus = if (featured == null) first else null,
                        )
                    }
                    s.byLeague.forEachIndexed { i, (league, games) ->
                        item(key = "l:$league") {
                            GameRow(
                                league, null, games, s, featured?.id,
                                onChoose = { f -> if (f.status.isLive && !s.channels[f.id].isNullOrEmpty()) viewModel.choose(f) else onOpenFixture(f.id) },
                                onHold = { f -> if (f.status != MatchStatus.FINISHED) viewModel.toggleReminder(f) },
                                firstFocus = if (featured == null && s.liveNow.isEmpty() && i == 0) first else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val TOP_HEIGHT = 250.dp

/**
 * A row of games: a heading (and a count), then the score cards side by side. OK on a live game with a channel puts it
 * in the window; on any other, its match centre. Held: the match centre for a live game, a reminder for one to come.
 */
@Composable
private fun GameRow(
    title: String,
    count: String?,
    games: List<Fixture>,
    s: HubUiState,
    featuredId: String?,
    onChoose: (Fixture) -> Unit,
    onHold: (Fixture) -> Unit,
    firstFocus: FocusRequester?,
) {
    Column {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(bottom = 6.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = MagColors.TextPrimary)
            count?.let { Text("   $it", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 2.dp)) }
        }
        // Room on every side for the focused card to grow without being cut by the row.
        androidx.compose.foundation.lazy.LazyRow(Modifier.focusRestorer(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            itemsIndexed(games, key = { _, f -> f.id }) { i, f ->
                val chs = s.channels[f.id].orEmpty()
                val ch = chs.firstOrNull()
                ScoreCard(
                    fixture = f,
                    // Channels from the viewer's guide; otherwise what the sports data says, marked as such.
                    footer = when {
                        ch != null -> ch.channelName + (if (chs.size > 1) " +${chs.size - 1}" else "") + (if (!ch.fromGuide) " (listed broadcaster)" else "")
                        f.broadcasts.isNotEmpty() -> f.broadcasts.first().name + ", not found in your guide"
                        else -> f.venue
                    },
                    action = when {
                        f.id == featuredId && ch != null -> "In the window"
                        f.isLiveNow && ch != null -> "OK: watch here"
                        f.isLiveNow -> "Stats"
                        f.status == MatchStatus.FINISHED -> "Final: stats"
                        f.id in s.reminders -> "Reminder set"
                        else -> "Hold OK: remind"
                    },
                    onClick = { onChoose(f) },
                    onLongClick = { onHold(f) },
                    modifier = Modifier.width(320.dp).then(if (i == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier),
                )
            }
        }
    }
}

/**
 * Match centre: score and state, team statistics side by side, key events, win probability, game leaders,
 * form and head-to-head, and where to watch. Only what the provider publishes is shown.
 */
@Composable
fun MatchCentreScreen(onPlayChannel: (Long) -> Unit, onOpenTable: (String, String) -> Unit, viewModel: FixtureViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val d = s.detail
    // Channels arrive a moment after the match: when they do, the first one takes focus, unless the viewer
    // has already pressed a key.
    var touched by remember { mutableStateOf(false) }
    val hasBroadcasts = !s.where.isNullOrEmpty()
    LaunchedEffect(d != null, hasBroadcasts) { if (d != null && !touched) focus.requestWhenReady() }
    var fixing by remember { mutableStateOf(false) }
    // "Other channels": any channel of the viewer's, played in the window (nothing is remembered).
    var picking by remember { mutableStateOf(false) }
    // The window in the corner plays the game while the page is open; full screen takes its player along and Back
    // brings it back running, as in the hub.
    val window by viewModel.window.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        viewModel.startWindow()
        onDispose { viewModel.stopWindow() }
    }
    val suspended = remember { booleanArrayOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { window?.let { it.suspendPlayback(); suspended[0] = true } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { if (suspended[0]) { suspended[0] = false; window?.resumePlayback() } }
    val fullScreen: (Long) -> Unit = { id -> viewModel.handOffWindow(id); onPlayChannel(id) }
    AmbientBackground {
        if (d == null) {
            if (s.error != null) StateMessage("Match unavailable", s.error, Modifier.align(Alignment.Center))
            else LoadingSpinner(Modifier.align(Alignment.Center))
            return@AmbientBackground
        }
        val f = d.fixture
        // Three columns of the same width. Left: the score and buttons over the team statistics. Middle: the same
        // header, then the game playing in the window and the viewer's channels showing it right under it. Right,
        // from the top: recent plays, win probability, leaders.
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxSize().onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) touched = true; false }
                .padding(start = 30.dp, end = 30.dp, top = 16.dp, bottom = 14.dp),
        ) {
            val gap = 11.dp
            val column = (maxWidth - gap * 2) / 3
            val live = f.isLiveNow
            val broadcasts = s.where.orEmpty().take(if (live) 3 else 4)
            // The channel in the window: a listed broadcast, or one picked under "Other channels".
            val allChannels by viewModel.allChannels.collectAsStateWithLifecycle()
            val playing = s.where.orEmpty().firstOrNull { it.channelId == s.windowChannelId }
                ?: allChannels?.firstOrNull { it.id == s.windowChannelId }?.let { c ->
                    com.magstrem.core.model.ChannelSuggestion(c.id, c.name, c.number, c.logoUrl, 0.0, com.magstrem.core.model.MatchEvidence.POSSIBLE, "Your pick")
                }
            val hide = com.magstrem.core.designsystem.LocalHideScores.current
            val showBroadcasts = broadcasts.isNotEmpty() || live
            val showWin = !hide && d.winProbabilityHome.size > 1
            val showLeaders = !hide && d.leaders.isNotEmpty()
            val facts = if (hide) listOfNotNull(d.headToHead, f.venue) else listOfNotNull(
                d.form[TeamSide.HOME]?.takeIf { it.isNotEmpty() }?.let { "Form ${f.home.abbr()}  ${it.joinToString(" ")}" },
                d.form[TeamSide.AWAY]?.takeIf { it.isNotEmpty() }?.let { "Form ${f.away.abbr()}  ${it.joinToString(" ")}" },
                d.headToHead, d.odds?.let { "Line: $it" }, d.attendance?.let { "Attendance %,d".format(it) }, f.venue,
            )
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(Modifier.width(column * 2 + gap).fillMaxHeight()) {
                    ScoreHeader(d)
                    Row(Modifier.tvRowGroup().padding(top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val first = if (broadcasts.isEmpty() && !live) Modifier.focusRequester(focus) else Modifier
                        if (f.status == MatchStatus.SCHEDULED) MagButton(if (f.id in s.reminders) "Reminder set" else "Remind me", onClick = viewModel::toggleReminder, compact = true, modifier = first)
                        MagButton((if (viewModel.isFavorite(f.home)) "★ " else "☆ ") + (f.home.shortName ?: f.home.name), onClick = { viewModel.toggleFavorite(f.home) }, compact = true, modifier = if (f.status != MatchStatus.SCHEDULED) first else Modifier)
                        MagButton((if (viewModel.isFavorite(f.away)) "★ " else "☆ ") + (f.away.shortName ?: f.away.name), onClick = { viewModel.toggleFavorite(f.away) }, compact = true)
                        MagButton("${f.league.name} table", onClick = { onOpenTable(f.league.id, f.league.name) }, compact = true)
                        // The game is on another channel than the one suggested (or none): the viewer says which, once.
                        MagButton("Fix channel", onClick = { viewModel.loadChannels(); fixing = true }, compact = true)
                    }
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        if (hide) Panel(Modifier.width(column).fillMaxHeight(), title = "Spoiler-free") {
                            Text(
                                "Score, statistics, plays and win probability are hidden. Your channels showing the game are listed beside this.",
                                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                            )
                            Text("Turn it off in Settings → Sports data.", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, modifier = Modifier.padding(top = 8.dp))
                        } else Panel(Modifier.width(column).fillMaxHeight(), title = "Team stats") {
                            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                                Tag(f.home.abbr(), color = MagColors.Amber)
                                Spacer(Modifier.weight(1f))
                                Tag(f.away.abbr(), color = MagColors.Blue)
                            }
                            d.possessionHome?.let { StatComparison("Possession", "$it%", "${100 - it}%", homeShare = it / 100f) }
                            if (d.stats.isEmpty() && d.possessionHome == null) Text("Statistics appear once the game starts.", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute)
                            d.stats.take(if (d.possessionHome != null) 8 else 9).forEach { StatComparison(it.name, it.home, it.away) }
                        }
                        Column(Modifier.width(column).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                            if (live) GameWindow(
                                game = f, channel = playing,
                                video = window?.takeIf { s.windowChannelId != null && s.windowNote == null }?.let { c -> { com.magstrem.core.player.StageVideo(c.player, Modifier.fillMaxSize()) } },
                                note = s.windowNote ?: when {
                                    s.where == null -> "Finding the channel showing it"
                                    s.windowChannelId == null && s.where.isNullOrEmpty() -> "None of your channels shows this game: pick one under Other channels"
                                    else -> null
                                },
                                onClick = { s.windowChannelId?.let(fullScreen) ?: run { viewModel.loadChannels(); picking = true } },
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            )
                            // Where the viewer can watch it: their own channels, the strongest evidence first. During
                            // the game OK plays one in the window (the one already there goes full screen); before or
                            // after, OK opens it full screen.
                            if (showBroadcasts) Panel(Modifier.fillMaxWidth(), title = "Your broadcasts") {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    broadcasts.forEachIndexed { i, b ->
                                        val inWindow = live && b.channelId == s.windowChannelId
                                        Broadcast(
                                            b, live = live, inWindow = inWindow,
                                            onClick = {
                                                when {
                                                    !live -> { viewModel.chosen(b.channelId); onPlayChannel(b.channelId) }
                                                    inWindow && window != null && s.windowNote == null -> fullScreen(b.channelId)
                                                    else -> viewModel.pick(b.channelId)
                                                }
                                            },
                                            modifier = if (i == 0) Modifier.focusRequester(focus) else Modifier,
                                        )
                                    }
                                    if (live) OtherChannels(
                                        onClick = { viewModel.loadChannels(); picking = true },
                                        modifier = if (broadcasts.isEmpty()) Modifier.focusRequester(focus) else Modifier,
                                    )
                                }
                            }
                            // Whatever room is left under the channels: form, head-to-head, the line, the venue. Without
                            // room for the heading and one line, nothing.
                            if (facts.isNotEmpty() && !hide) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                                if (maxHeight >= 68.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale) Panel(Modifier.fillMaxSize(), title = "Match facts") {
                                    FitColumn { facts.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 2.dp)) } }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.width(column).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    if (!hide) Panel(Modifier.fillMaxWidth().weight(1f), title = if (f.sport == com.magstrem.core.model.Sport.BASKETBALL) "Recent plays" else "Key events") {
                        val events = d.events.filter { it.kind != EventKind.PERIOD }
                        d.downAndDistance?.let { dd -> Text(com.magstrem.core.model.MetaLine.of(d.ballPossession, dd), style = MaterialTheme.typography.bodyMedium, color = MagColors.Amber, modifier = Modifier.padding(bottom = 6.dp)) }
                        if (events.isEmpty()) Text(if (d.downAndDistance == null) "No events yet." else "No plays yet.", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute)
                        // As many as the column holds, newest first during the game; never half a line.
                        FitColumn { (if (f.isLiveNow) events.takeLast(18).reversed() else events.take(18)).forEach { EventLine(it, f) } }
                    }
                    if (showWin) Panel(Modifier.fillMaxWidth(), title = "Win probability") { WinProbability(d) }
                    if (showLeaders) Panel(Modifier.fillMaxWidth(), title = "Leaders") {
                        d.leaders.groupBy { it.category }.entries.take(if (showWin) 1 else 2).forEach { (cat, list) ->
                            Tag(cat, Modifier.padding(top = 4.dp))
                            list.sortedBy { it.side }.forEach { l ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (l.side == TeamSide.HOME) f.home.abbr() else f.away.abbr(), style = MagType.Tag.copy(fontSize = 12.sp), color = if (l.side == TeamSide.HOME) MagColors.Amber else MagColors.Blue, modifier = Modifier.width(30.dp))
                                    Text(l.player, style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(l.value, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, maxLines = 1)
                                }
                            }
                        }
                    }
                    // Spoiler-free: only who plays, where and their past meetings.
                    if (hide && facts.isNotEmpty()) Panel(Modifier.fillMaxWidth().weight(1f), title = "Match facts") {
                        FitColumn { facts.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 2.dp)) } }
                    }
                }
            }
        }
        if (fixing) {
            val all by viewModel.allChannels.collectAsStateWithLifecycle()
            FixChannelPanel(
                f, all, fixed = s.where.orEmpty().any { it.reason.startsWith("Your choice") },
                onPick = { team, ch -> viewModel.fixChannel(team, ch); fixing = false },
                onClear = { viewModel.clearFix(); fixing = false },
                onClose = { fixing = false },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        if (picking) {
            val all by viewModel.allChannels.collectAsStateWithLifecycle()
            FixChannelPanel(
                f, all, fixed = false, watchOnly = true, playingId = s.windowChannelId,
                onPick = { _, ch -> viewModel.pick(ch.id); picking = false },
                onClear = {},
                onClose = { picking = false },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** A column that shows only the children that fit whole in its height: the rest are left out, never cut in half. */
@Composable
private fun FitColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        var used = 0
        val shown = mutableListOf<androidx.compose.ui.layout.Placeable>()
        for (m in measurables) {
            val p = m.measure(loose)
            if (constraints.hasBoundedHeight && used + p.height > constraints.maxHeight) break
            shown += p
            used += p.height
        }
        layout(constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: (shown.maxOfOrNull { it.width } ?: 0), used) {
            var y = 0
            shown.forEach { it.placeRelative(0, y); y += it.height }
        }
    }
}

/**
 * "Fix channel": which channel shows this game. The choice is kept for one team's games (either side) or the whole
 * league, and from then on comes before what the guide and the sports data suggest. Back closes without a change.
 */
@Composable
private fun FixChannelPanel(
    f: com.magstrem.core.model.Fixture,
    channels: List<com.magstrem.core.model.Channel>?,
    fixed: Boolean,
    onPick: (String?, com.magstrem.core.model.Channel) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** "Other channels": the pick plays in the window, for this game only. */
    watchOnly: Boolean = false,
    /** The channel in the window, marked in the list. */
    playingId: Long? = null,
) {
    // Remembered for: the home team, the away team, or every game of the league.
    val scopes = listOf<Pair<String?, String>>(f.home.name to (f.home.shortName ?: f.home.name), f.away.name to (f.away.shortName ?: f.away.name), null to "All ${f.league.name}")
    var scope by remember { mutableStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(channels != null) { if (channels != null) first.requestWhenReady() }
    androidx.activity.compose.BackHandler { onClose() }
    Column(
        modifier.fillMaxHeight().width(560.dp).then(Modifier.background(MagColors.S1).border(1.dp, MagColors.Line)).padding(20.dp)
            .then(Modifier.onBackKey { onClose(); true }),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (watchOnly) {
            Text("Other channels", style = MaterialTheme.typography.headlineSmall, color = MagColors.TextPrimary)
            Text("Plays in the window, and this game starts on it next time. To keep a channel for these teams, use Fix channel.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        } else {
            Text("Fix channel", style = MaterialTheme.typography.headlineSmall, color = MagColors.TextPrimary)
            Text("Which channel shows ${f.home.name} v ${f.away.name}? Remembered for:", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                scopes.forEachIndexed { i, (_, label) -> com.magstrem.core.designsystem.MagChip(label, selected = i == scope, onClick = { scope = i }) }
            }
        }
        if (fixed && !watchOnly) MagButton("Use the suggested channels again", onClear, compact = true)
        if (channels == null) LoadingSpinner(Modifier.padding(20.dp))
        else androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(channels.size, key = { channels[it].id }) { i ->
                val c = channels[i]
                MagFocusSurface(
                    onClick = { onPick(scopes[scope].first, c) },
                    modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    shape = RoundedCornerShape(3.dp), focusedScale = 1.02f,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(c.number.toString(), style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextSecondary, modifier = Modifier.width(36.dp))
                        ChannelLogo(c.logoUrl, c.name, size = 24.dp)
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (c.id == playingId) Text("In the window", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Sky)
                    }
                }
            }
        }
    }
}

/** One channel carrying the game: logo, name, why we think so, and how sure. */
@Composable
private fun Broadcast(b: com.magstrem.core.model.ChannelSuggestion, live: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, inWindow: Boolean = false) {
    MagFocusSurface(
        onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(3.dp), border = if (inWindow) MagColors.Sky else null, focusedScale = 1.02f,
        container = if (inWindow) MagColors.Sky.copy(alpha = 0.14f) else MagColors.overlay(0.06f),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            ChannelLogo(b.logoUrl, b.channelName, size = 24.dp)
            Column(Modifier.weight(1f)) {
                Text(b.channelName, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (inWindow) (if (LocalMagFocused.current) "In the window. OK: full screen" else "In the window") else b.reason,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = if (inWindow) MagColors.Sky else MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (b.evidence) {
                com.magstrem.core.model.MatchEvidence.STRONG -> Text(if (live) "● On now" else "Listed", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = if (live) MagColors.Live else MagColors.Ok)
                com.magstrem.core.model.MatchEvidence.LIKELY -> Text("Likely", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Amber)
                com.magstrem.core.model.MatchEvidence.POSSIBLE -> Text("Possible", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.TextSecondary)
            }
            Text(b.channelNumber.toString(), style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextSecondary)
        }
    }
}

/** "Other channels": any channel of the viewer's, to play in the window when the game is on one not listed. */
@Composable
private fun OtherChannels(onClick: () -> Unit, modifier: Modifier = Modifier) {
    MagFocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(3.dp), border = null, focusedScale = 1.02f, container = MagColors.overlay(0.06f)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Other channels", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = MagColors.TextPrimary, maxLines = 1)
                Text("Play any of your channels in the window", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("›", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
        }
    }
}


@Composable
private fun ScoreHeader(d: FixtureDetail) {
    val f = d.fixture
    val hide = com.magstrem.core.designsystem.LocalHideScores.current
    val started = f.homeScore != null && f.awayScore != null && !hide
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (f.isLiveNow) LiveBadge()
            Tag(com.magstrem.core.model.MetaLine.of(f.league.name, f.round, if (f.isLiveNow) f.statusText() else if (f.status == MatchStatus.FINISHED) "Full time" else f.kickoffText()))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TeamCrest(f.home.abbr(), f.home.badgeUrl, size = 60.dp, teamColor = f.home.color)
                Text(f.home.shortName ?: f.home.name, style = MaterialTheme.typography.displaySmall.copy(fontSize = 26.sp), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            Text(
                if (started) "${f.homeScore}  –  ${f.awayScore}" else "v",
                style = MagType.Score.copy(fontSize = 44.sp), color = if (started) MagColors.Text else MagColors.Sky,
                modifier = Modifier.padding(horizontal = 32.dp), textAlign = TextAlign.Center,
            )
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End)) {
                Text(f.away.shortName ?: f.away.name, style = MaterialTheme.typography.displaySmall.copy(fontSize = 26.sp), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                TeamCrest(f.away.abbr(), f.away.badgeUrl, size = 60.dp, teamColor = f.away.color)
            }
        }
        d.lastPlay?.takeUnless { hide }?.let { Text("Last play: $it", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun EventLine(e: MatchEvent, f: Fixture) {
    // Theme-coloured marks, not colour emoji: a card is drawn as a card and also named in the label, so colour is
    // never the only way to tell a yellow from a red.
    val glyph = when (e.kind) {
        EventKind.SUBSTITUTION -> "⇄"
        EventKind.SCORE -> "●"
        EventKind.PENALTY -> "⚑"
        else -> ""
    }
    val label = when (e.kind) {
        EventKind.GOAL -> "Goal " + (e.player ?: "")
        EventKind.PENALTY_GOAL -> "Penalty " + (e.player ?: "")
        EventKind.OWN_GOAL -> "Own goal " + (e.player ?: "")
        EventKind.YELLOW_CARD -> "Yellow card: " + (e.player ?: e.text)
        EventKind.RED_CARD -> "Red card: " + (e.player ?: e.text)
        EventKind.SUBSTITUTION -> e.player ?: e.text
        else -> e.text
    }.trim()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(listOfNotNull(e.period?.takeIf { f.sport != com.magstrem.core.model.Sport.SOCCER }?.let { "P$it" }, e.clock).joinToString(" "), style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.Mute, modifier = Modifier.width(52.dp))
        Box(Modifier.width(18.dp), contentAlignment = Alignment.CenterStart) {
            when (e.kind) {
                EventKind.GOAL, EventKind.PENALTY_GOAL, EventKind.OWN_GOAL ->
                    androidx.tv.material3.Icon(MagIcons.Sports, contentDescription = null, tint = MagColors.Text, modifier = Modifier.size(13.dp))
                EventKind.YELLOW_CARD, EventKind.RED_CARD -> Box(
                    Modifier.size(width = 9.dp, height = 12.dp).clip(RoundedCornerShape(1.5.dp))
                        .background(if (e.kind == EventKind.RED_CARD) MagColors.Live else MagColors.Warning),
                )
                else -> Text(glyph, style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.Text)
            }
        }
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        e.side?.let { Text(if (it == TeamSide.HOME) f.home.abbr() else f.away.abbr(), style = MagType.Tag.copy(fontSize = 12.sp), color = if (it == TeamSide.HOME) MagColors.Amber else MagColors.Blue) }
        if (e.homeScore != null && e.awayScore != null && e.kind == EventKind.SCORE) Text("  ${e.homeScore}–${e.awayScore}", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = MagColors.Text)
    }
}

/** Home win probability over the game (amber above 50 %, blue below), with the latest value. */
@Composable
private fun WinProbability(d: FixtureDetail) {
    val f = d.fixture
    val values = d.winProbabilityHome
    val now = values.last()
    val leader = if (now >= 0.5f) f.home.abbr() else f.away.abbr()
    Text("$leader ${(maxOf(now, 1 - now) * 100).toInt()}%", style = MagType.Score.copy(fontSize = 18.sp), color = if (now >= 0.5f) MagColors.Amber else MagColors.Blue)
    Canvas(Modifier.fillMaxWidth().height(44.dp).padding(top = 4.dp)) {
        val mid = size.height / 2
        drawLine(MagColors.overlay(0.2f), Offset(0f, mid), Offset(size.width, mid), 1f)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = size.height * (1 - v)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, if (now >= 0.5f) MagColors.Amber else MagColors.Blue, style = Stroke(width = 2.dp.toPx()))
    }
    Row(Modifier.fillMaxWidth()) {
        Tag(f.home.abbr(), color = MagColors.Amber)
        Spacer(Modifier.weight(1f))
        Tag(f.away.abbr(), color = MagColors.Blue)
    }
}
