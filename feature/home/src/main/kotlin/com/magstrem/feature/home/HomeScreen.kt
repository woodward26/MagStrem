package com.magstrem.feature.home

import com.magstrem.core.designsystem.bleedStart

import com.magstrem.core.designsystem.visibleScoreLine
import com.magstrem.core.designsystem.Spacing
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.magstrem.core.designsystem.OutlineBadge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import com.magstrem.core.designsystem.TvButtonRow
import com.magstrem.core.designsystem.TvLazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import com.magstrem.core.designsystem.focusMemory
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import com.magstrem.core.designsystem.readsAs
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.PosterCard
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.WideCard
import com.magstrem.core.designsystem.isLiveNow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.QuickMenu
import com.magstrem.core.data.media.TitleAction
import com.magstrem.core.data.media.TitleActions
import com.magstrem.core.designsystem.kickoffText
import com.magstrem.core.designsystem.shortTitle
import com.magstrem.core.designsystem.statusText
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.metaLine
import com.magstrem.core.model.Channel
import com.magstrem.core.model.HomeRow
import kotlinx.coroutines.flow.first
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.Reminder
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.Sport
import java.text.DateFormat
import java.util.Date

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
    onOpenMedia: (MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit = {},
    onMultiView: (Long) -> Unit = {},
    onDeviceSetup: () -> Unit = {},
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
                secondaryLabel = "Set up for this TV",
                onSecondary = onDeviceSetup,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> {
                // Startup measurement: Home with its content is the "fully drawn" point (once per activity).
                val activity = androidx.activity.compose.LocalActivity.current
                LaunchedEffect(Unit) { runCatching { activity?.reportFullyDrawn() } }
                val preview by viewModel.preview.collectAsStateWithLifecycle()
                val actions by viewModel.actions.collectAsStateWithLifecycle()
                val menu = remember { CardMenu() }
                // Full-screen playback must never compete with the billboard preview for the provider's connection.
                HomeContent(
                    state, preview, viewModel::previewChannel,
                    onPlay = { viewModel.handOffPreview(it); onPlay(it) }, onOpenCategory, onGuide,
                    onPlayReminder = { viewModel.stopPreview(); onPlayReminder(it) },
                    onResume = { viewModel.stopPreview(); onResume(it) }, onOpenMedia, onOpenFixture,
                    onMultiView = { viewModel.stopPreview(); onMultiView(it) },
                    menu = menu,
                    onActions = { rowId, item -> menu.from = menu.id(rowId, item); viewModel.openActions(rowId, item) },
                )
                actions?.let { a ->
                    val entries = a.entries
                    QuickMenu(
                        a.item.title, entries.map { it.second }, openedFor = a,
                        onPick = { i ->
                            val action = entries[i].first
                            if (action == TitleAction.DETAILS) { viewModel.closeActions(); viewModel.stopPreview(); onOpenMedia(a.item) }
                            else {
                                // Taken off the row it is on: the cursor then goes to the title that takes its place.
                                menu.removing = action == TitleAction.FORGET || (action == TitleAction.MY_LIST && a.saved && a.rowId == HomeRow.MY_LIST.name)
                                viewModel.act(action); menu.closed++
                            }
                        },
                        onDismiss = { viewModel.closeActions(); menu.removing = false; menu.closed++ },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    preview: com.magstrem.core.player.LivePlayerController?,
    onPreview: (Long?) -> Unit,
    onPlay: (Long) -> Unit,
    onOpenCategory: (Long, Long) -> Unit,
    onGuide: () -> Unit,
    onPlayReminder: (Reminder) -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit,
    onMultiView: (Long) -> Unit,
    menu: CardMenu = remember { CardMenu() },
    onActions: (String, MediaItem) -> Unit = { _, _ -> },
) {
    val heroFocus = remember { FocusRequester() }
    // Closing a card's quick menu puts the cursor back on that card. As on coming back from a title, the rule that
    // focus is never lost can take it elsewhere in the same frames, so ask again until the card has it (it may be
    // gone from its row by then: then let it be).
    val current by androidx.compose.runtime.rememberUpdatedState(state)
    LaunchedEffect(menu.closed) {
        val target = menu.from?.takeIf { menu.closed > 0 } ?: return@LaunchedEffect
        val rowId = target.substringBefore('|')
        if (menu.removing) {
            // The card leaves its row a moment later, once the change is saved: wait for that, then put the cursor on
            // the title that takes its place, so it stays in the row instead of jumping to another one.
            kotlinx.coroutines.withTimeoutOrNull(3_000) { androidx.compose.runtime.snapshotFlow { current.holds(target) }.first { !it } }
            val row = menu.rows[menu.rowKey(rowId)] ?: return@LaunchedEffect
            repeat(10) {
                if (!row.requestWhenReady(frames = 10)) return@LaunchedEffect
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                if (menu.focused?.startsWith("$rowId|") == true) return@LaunchedEffect
            }
            return@LaunchedEffect
        }
        repeat(10) {
            if (!menu.back.requestWhenReady(frames = 10)) return@LaunchedEffect
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            if (menu.focused == target) return@LaunchedEffect
        }
    }
    /** A title card's quick menu: hold OK, or the Menu key. */
    fun Modifier.titleMenu(rowId: String, item: MediaItem) = cardMenu(menu, menu.id(rowId, item)) { onActions(rowId, item) }
    val slides = state.featured
    // Coming back to Home (Back from a title or the player) gives focus to the row left last, not the billboard.
    val memory = com.magstrem.core.designsystem.rememberFocusMemory()
    LaunchedEffect(slides.isNotEmpty()) { if (slides.isNotEmpty() && !memory.pending(HERO)) heroFocus.requestWhenReady() }
    LaunchedEffect(Unit) {
        // The remembered row is gone (data changed): the billboard after all.
        kotlinx.coroutines.delay(1_500)
        if (memory.pending(HERO)) { memory.done(); if (slides.isNotEmpty()) heroFocus.requestWhenReady() }
    }
    val now = System.currentTimeMillis()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // While the billboard has focus the list sits at its very top; rows below scroll just enough to stay clear of the edges.
    val headerScroll = com.magstrem.core.designsystem.rememberHeaderScroll(listState)
    com.magstrem.core.designsystem.ProvideTvScroll(headerScroll.spec) {
    androidx.compose.runtime.CompositionLocalProvider(com.magstrem.core.designsystem.LocalFocusMemory provides memory, LocalCardMenu provides menu) {
    // Rows never touch (24 dp apart) and the last one scrolls fully clear of the bottom edge.
    LazyColumn(Modifier.fillMaxSize().focusRestorer(), state = listState, contentPadding = PaddingValues(bottom = 80.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        item(key = "hero", contentType = "hero") {
            Box(headerScroll.header.onFocusChanged { if (it.hasFocus) memory.record(HERO) }) {
                if (slides.isNotEmpty()) Billboard(slides, heroFocus, state, preview, onPreview, onPlay, onGuide, onResume, onOpenMedia, onOpenFixture, onMultiView)
                else Column(Modifier.padding(start = Spacing.ContentStart, top = 40.dp)) {
                    Text("MAGSTREM", style = MagType.ScreenTitle.copy(letterSpacing = 0.08.em), color = MagColors.Text, modifier = Modifier.readsAs("MagStrem"))
                    if (state.refreshing) Tag("Updating playlists and guide…")
                }
            }
        }
        if (state.liveSports.isNotEmpty()) shelf("live", "Live now", "Updated every minute") {
            items(state.liveSports, key = { it.fixture.id }) { s ->
                val f = s.fixture
                WideCard(
                    title = f.shortTitle(), live = true, source = s.channel?.channelName,
                    subtitle = listOfNotNull(f.league.name, f.statusText(), f.visibleScoreLine()).metaLine(),
                    imageUrl = s.art, logoUrl = s.channel?.logoUrl, crests = f.crests(),
                    onClick = { s.channel?.let { onPlay(it.channelId) } ?: onOpenFixture(f.id) },
                    onLongClick = { onOpenFixture(f.id) },
                )
            }
        }
        if (state.teamGames.isNotEmpty()) shelf("teams", "Your teams", "From your favourites") {
            items(state.teamGames, key = { "t" + it.fixture.id }) { s ->
                val f = s.fixture
                WideCard(
                    title = f.shortTitle(), live = f.isLiveNow,
                    subtitle = listOfNotNull(s.channel?.channelName, if (f.isLiveNow) f.statusText() else f.kickoffText(), f.visibleScoreLine()).metaLine(),
                    logoUrl = s.channel?.logoUrl, crests = f.crests(),
                    onClick = { if (f.isLiveNow && s.channel != null) onPlay(s.channel.channelId) else onOpenFixture(f.id) },
                )
            }
        }
        state.layout.filter { it.enabled }.map { it.row }.forEach { row ->
            when (row) {
                HomeRow.RESUME_MEDIA -> if (state.resume.isNotEmpty()) shelf(row.name, row.title) {
                    items(state.resume, key = { it.key.encode() }) { e ->
                        val ep = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber}" else null
                        val item = e.asItem()
                        WideCard(
                            title = e.seriesTitle ?: e.title, imageUrl = e.backdropUrl ?: e.posterUrl, progress = e.progress.fraction,
                            subtitle = listOfNotNull(ep, "${(e.progress.fraction * 100).toInt()}% watched").metaLine(),
                            onClick = { onResume(e) },
                            onLongClick = { onActions(TitleActions.CONTINUE_ROW, item) },
                            modifier = Modifier.titleMenu(TitleActions.CONTINUE_ROW, item),
                        )
                    }
                }
                HomeRow.MY_LIST -> if (state.myList.isNotEmpty()) shelf(row.name, row.title) {
                    items(state.myList, key = { "ml" + it.key.encode() }) { m ->
                        PosterCard(
                            title = m.title, subtitle = m.year?.toString(), imageUrl = m.posterUrl, onClick = { onOpenMedia(m) }, art = m.posterRef(),
                            onLongClick = { onActions(row.name, m) }, modifier = Modifier.titleMenu(row.name, m),
                        )
                    }
                }
                HomeRow.NEW_MOVIES -> if (state.newMovies.isNotEmpty()) shelf(row.name, row.title, "In your library") {
                    items(state.newMovies, key = { "nm" + it.key.encode() }) { m ->
                        PosterCard(
                            title = m.title, subtitle = m.year?.toString(), imageUrl = m.posterUrl, onClick = { onOpenMedia(m) }, art = m.posterRef(),
                            onLongClick = { onActions(row.name, m) }, modifier = Modifier.titleMenu(row.name, m),
                        )
                    }
                }
                HomeRow.NEW_SERIES -> if (state.newSeries.isNotEmpty()) shelf(row.name, row.title, "In your library") {
                    items(state.newSeries, key = { "ns" + it.key.encode() }) { m ->
                        PosterCard(
                            title = m.title, subtitle = m.year?.toString(), imageUrl = m.posterUrl, onClick = { onOpenMedia(m) }, art = m.posterRef(),
                            onLongClick = { onActions(row.name, m) }, modifier = Modifier.titleMenu(row.name, m),
                        )
                    }
                }
                HomeRow.ON_NOW -> if (state.onNow.isNotEmpty()) shelf(row.name, row.title, "From your guide") {
                    items(state.onNow, key = { "n" + it.channel.id }) { n ->
                        val left = ((n.programme.stopMillis - now) / 60_000).coerceAtLeast(0)
                        WideCard(
                            title = n.programme.title, subtitle = "${n.channel.name}\u2003$left min left",
                            progress = n.programme.progressAt(now), source = n.channel.number.toString(),
                            imageUrl = n.programme.iconUrl, logoUrl = n.channel.logoUrl,
                            onClick = { onPlay(n.channel.id) },
                        )
                    }
                }
                HomeRow.FOR_YOU_NOW -> if (state.forYouNow.isNotEmpty()) shelf(row.name, row.title, "Learned on this TV") {
                    items(state.forYouNow, key = { "u" + it.channel.id }) { r ->
                        WideCard(title = r.channel.name, subtitle = r.reason, onClick = { onPlay(r.channel.id) }, logoUrl = r.channel.logoUrl)
                    }
                }
                HomeRow.FOR_YOU_MEDIA -> if (state.forYouMedia.isNotEmpty()) {
                    // The biggest "Because you watched <title>" group gets its own row, named after that title; the rest
                    // stay under "Recommended for you". Without watch history there is no such group and no such row.
                    val because = com.magstrem.core.recommendations.BecauseYouWatched.pick(state.forYouMedia, { it.reason })
                    if (because != null) shelf(row.name + "-because", because.first) {
                        items(because.second, key = { "b" + it.item.key.encode() }) { r ->
                            PosterCard(
                                title = r.item.title, subtitle = r.item.year?.toString(), imageUrl = r.item.posterUrl, onClick = { onOpenMedia(r.item) }, art = r.item.posterRef(),
                                onLongClick = { onActions(row.name + "-because", r.item) }, modifier = Modifier.titleMenu(row.name + "-because", r.item),
                            )
                        }
                    }
                    val rest = if (because == null) state.forYouMedia else state.forYouMedia - because.second.toSet()
                    if (rest.isNotEmpty()) shelf(row.name, row.title) {
                        items(rest, key = { it.item.key.encode() }) { r ->
                            PosterCard(
                                title = r.item.title, subtitle = r.reason, imageUrl = r.item.posterUrl, onClick = { onOpenMedia(r.item) }, art = r.item.posterRef(),
                                onLongClick = { onActions(row.name, r.item) }, modifier = Modifier.titleMenu(row.name, r.item),
                            )
                        }
                    }
                }
                HomeRow.CONTINUE_WATCHING -> if (state.recent.isNotEmpty()) channelShelf(row.name, row.title, state.recent, state, now, onPlay)
                HomeRow.FAVORITES -> if (state.favorites.isNotEmpty()) channelShelf(row.name, row.title, state.favorites, state, now, onPlay)
                HomeRow.REMINDERS -> if (state.reminders.isNotEmpty()) shelf(row.name, row.title) {
                    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    items(state.reminders, key = { "r" + it.id }) { r ->
                        WideCard(title = r.title, subtitle = "${r.channelName}\u2003${fmt.format(Date(r.startMillis))}", onClick = { onPlayReminder(r) })
                    }
                }
                HomeRow.CATEGORIES -> if (state.categories.isNotEmpty()) item(key = row.name) {
                    Column {
                        SectionTitle("Browse ${state.playlists.first().name}", Modifier.padding(start = Spacing.ContentStart))
                        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(start = Spacing.ContentStart, end = Spacing.SafeHorizontal, top = 7.dp, bottom = 7.dp)) {
                            items(state.categories, key = { "c" + it.id }) { c ->
                                MagChip("${c.name}  ${c.channelCount}", selected = false, onClick = { onOpenCategory(c.playlistId, c.id) })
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

private const val HERO = "hero"

/** Which card's quick menu is (or was last) open, so closing the menu puts the cursor back on that card. */
@androidx.compose.runtime.Stable
internal class CardMenu {
    var from by mutableStateOf<String?>(null)
    var closed by mutableIntStateOf(0)
    /** The card under the cursor (by [id]), or null when the cursor is on something else. */
    var focused: String? = null
    val back = FocusRequester()
    /** The last action takes the card off its row (off My list in the My list row, off Continue watching). */
    var removing = false
    /** Each shown row's focus, by row key. */
    val rows = HashMap<String, FocusRequester>()

    fun id(rowId: String, item: MediaItem) = "$rowId|${item.key.encode()}"

    /** The row key of a menu row id (Continue watching's menu id is shared with the Movies page). */
    fun rowKey(rowId: String) = if (rowId == TitleActions.CONTINUE_ROW) HomeRow.RESUME_MEDIA.name else rowId
}

private val LocalCardMenu = androidx.compose.runtime.staticCompositionLocalOf<CardMenu?> { null }

/** Whether the card [id] ("row|key") is still in its row, for the rows a quick menu can take a card off. */
private fun HomeUiState.holds(id: String): Boolean = when (id.substringBefore('|')) {
    TitleActions.CONTINUE_ROW -> resume.any { "${TitleActions.CONTINUE_ROW}|${it.key.encode()}" == id }
    HomeRow.MY_LIST.name -> myList.any { "${HomeRow.MY_LIST.name}|${it.key.encode()}" == id }
    else -> true
}

/** Holds [menu]'s way back to this card, notes when it has the cursor, and opens its quick menu on the Menu key. */
private fun Modifier.cardMenu(menu: CardMenu, id: String, open: () -> Unit): Modifier =
    (if (menu.from == id) focusRequester(menu.back) else this)
        .onFocusChanged { if (it.hasFocus) menu.focused = id else if (menu.focused == id) menu.focused = null }
        .onPreviewKeyEvent { if (it.key == Key.Menu && it.type == KeyEventType.KeyDown) { open(); true } else false }

/** A Continue watching entry as a title, for its quick menu (an episode reads "Show  Episode", as on the Movies page). */
private fun ResumeEntry.asItem() = MediaItem(
    key, type, seriesTitle?.let { "$it\u2003$title" } ?: title, posterUrl = posterUrl, backdropUrl = backdropUrl, progress = progress,
    seasonNumber = seasonNumber, episodeNumber = episodeNumber, seriesTitle = seriesTitle, runtimeMs = progress.durationMs.takeIf { it > 0 },
)

private fun LazyListScope.channelShelf(key: String, title: String, list: List<Channel>, state: HomeUiState, now: Long, onPlay: (Long) -> Unit) =
    shelf(key, title) {
        items(list, key = { key + it.id }) { ch ->
            val p = state.onNow.firstOrNull { it.channel.id == ch.id }?.programme
            WideCard(
                title = ch.name, subtitle = p?.title ?: ch.categoryName, source = ch.number.toString(),
                progress = p?.progressAt(now), imageUrl = p?.iconUrl, logoUrl = ch.logoUrl, onClick = { onPlay(ch.id) },
            )
        }
    }

/** A titled horizontal row; re-entering it returns to the card focused last. */
// Every shelf is the same shape (title + row of cards): one content type lets Compose reuse a shelf that
// scrolled away for the next one, instead of building each from nothing.
private fun LazyListScope.shelf(key: String, title: String, note: String? = null, content: LazyListScope.() -> Unit) = item(key = key, contentType = "shelf") {
    val memory = com.magstrem.core.designsystem.LocalFocusMemory.current
    val rowFocus = remember { FocusRequester() }
    // A card's quick menu can take the card off this row; the cursor then comes back to the row through this.
    val cardMenu = LocalCardMenu.current
    if (cardMenu != null) DisposableEffect(key) {
        cardMenu.rows[key] = rowFocus
        onDispose { if (cardMenu.rows[key] === rowFocus) cardMenu.rows.remove(key) }
    }
    val density = com.magstrem.core.designsystem.LocalHomeRowDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints {
    // Cards are sized so exactly the chosen number fits between the safe-area paddings (4 or 6 per row, or posters).
    val cardsWidth = maxWidth - Spacing.ContentStart - Spacing.SafeHorizontal
    androidx.compose.runtime.CompositionLocalProvider(com.magstrem.core.designsystem.LocalShelfWidth provides cardsWidth) {
    Column {
        SectionTitle(title, Modifier.padding(start = Spacing.ContentStart), note = note)
        TvLazyRow(
            modifier = if (memory != null) Modifier.focusMemory(memory, key, rowFocus) else Modifier,
            focusRequester = rowFocus,
            // A new density keeps the focused card where it was, at the leading edge.
            anchorKey = density,
            horizontalArrangement = Arrangement.spacedBy(com.magstrem.core.designsystem.ShelfSizing.Gap),
            contentPadding = PaddingValues(start = Spacing.ContentStart, end = Spacing.SafeHorizontal, top = 6.dp, bottom = 10.dp),
            content = content,
        )
    }
    }
    }
}

/**
 * Billboard: featured slides that rotate on their own while it is focused and the remote is idle. Each slide
 * has a backdrop (artwork when the source has it, a drawing of the playing surface for sport), and for live
 * slides the channel itself plays muted behind the text. Right past the last button shows the next slide.
 */
@Composable
private fun Billboard(
    slides: List<HomeHero>,
    focus: FocusRequester,
    state: HomeUiState,
    preview: com.magstrem.core.player.LivePlayerController?,
    onPreview: (Long?) -> Unit,
    onPlay: (Long) -> Unit,
    onGuide: () -> Unit,
    onResume: (ResumeEntry) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenFixture: (String) -> Unit,
    onMultiView: (Long) -> Unit,
) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val slide = slides[index.coerceIn(0, slides.lastIndex)]
    // Time of the last key press, kept out of snapshot state: pressing keys must not recompose the billboard
    // or restart its timer; the timer reads it when it fires and waits on while the remote is in use.
    val lastKeyAt = remember { longArrayOf(0L) }
    var focused by remember { mutableStateOf(false) }
    var lastButtonFocused by remember { mutableStateOf(false) }
    LaunchedEffect(index, slides.size, focused) {
        if (slides.size < 2 || !focused) return@LaunchedEffect
        var wait = SLIDE_MS
        while (true) {
            kotlinx.coroutines.delay(wait)
            val idle = android.os.SystemClock.uptimeMillis() - lastKeyAt[0]
            if (idle >= SLIDE_MS) break
            wait = SLIDE_MS - idle
        }
        index = (index + 1) % slides.size
    }
    // The primary button of a new slide takes focus if the billboard had it.
    LaunchedEffect(slide.id) { if (focused) focus.requestWhenReady() }
    LaunchedEffect(slide.id, state.livePreviews) { onPreview(if (state.livePreviews) slide.channelId else null) }
    DisposableEffect(Unit) { onDispose { onPreview(null) } }

    Box(Modifier.fillMaxWidth().height(350.dp)) {
        Crossfade(slide, animationSpec = tween(600), label = "backdrop") { s -> Backdrop(s) }
        if (preview != null && slide.channelId != null && state.previewChannelId == slide.channelId) {
            com.magstrem.core.player.PlayerVideoSurface(preview.player, Modifier.fillMaxSize())
        }
        // Full-bleed picture, darkened only where the words sit: the left third and the foot, into the rows below.
        Box(Modifier.bleedStart().fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 0.82f to MagColors.Night.copy(alpha = 0.7f), 1f to MagColors.Night)))
        Box(Modifier.bleedStart().fillMaxSize().background(Brush.horizontalGradient(0f to MagColors.Night.copy(alpha = 0.94f), 0.3f to MagColors.Night.copy(alpha = 0.6f), 0.62f to Color.Transparent)))

        Column(Modifier.align(Alignment.BottomStart).padding(start = Spacing.ContentStart + 14.dp, bottom = 22.dp).widthIn(max = 560.dp)) {
            val buttons = Modifier.padding(top = 14.dp)
                .onFocusChanged { focused = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    lastKeyAt[0] = android.os.SystemClock.uptimeMillis()
                    if (e.key == Key.DirectionRight && lastButtonFocused && slides.size > 1) { index = (index + 1) % slides.size; true } else false
                }
            val last = Modifier.onFocusChanged { lastButtonFocused = it.isFocused }
            when (slide) {
                is HomeHero.Match -> {
                    val f = slide.item.fixture
                    // The live badge is the only thing above the title: it is the game's state, not a name for it.
                    // Where and when it is (the clock, the league, the channel) follows the title as facts.
                    if (f.isLiveNow) LiveBadge()
                    HeroTitle(f.home.shortName ?: f.home.name, f.away.shortName ?: f.away.name)
                    Meta(listOfNotNull(f.visibleScoreLine(), f.statusText(), f.league.name, slide.item.channel?.channelName, f.venue), boldFirst = f.visibleScoreLine() != null)
                    slide.programme?.description?.let { HeroText(it) }
                    TvButtonRow(buttons) {
                        val ch = slide.item.channel
                        if (ch != null) MagButton("Watch live", onClick = { onPlay(ch.channelId) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus))
                        MagButton("Match centre", onClick = { onOpenFixture(f.id) }, icon = MagIcons.Sports, modifier = (if (ch == null) Modifier.focusRequester(focus) else Modifier).then(if (ch == null) last else Modifier))
                        if (ch != null) MagButton("MultiView", onClick = { onMultiView(ch.channelId) }, icon = MagIcons.MultiView, modifier = last)
                    }
                }
                is HomeHero.OnNow -> {
                    val p = slide.item.programme
                    val now = System.currentTimeMillis()
                    LiveBadge(text = "On now")
                    BigTitle(p.title)
                    Meta(listOf(slide.item.channel.name, "${((p.stopMillis - now) / 60_000).coerceAtLeast(0)} min left", "Channel ${slide.item.channel.number}") + p.categories.take(2))
                    p.description?.let { HeroText(it) }
                    TvButtonRow(buttons) {
                        MagButton("Watch live", onClick = { onPlay(slide.item.channel.id) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus))
                        MagButton("Live guide", onClick = onGuide, icon = MagIcons.Guide, modifier = last)
                    }
                }
                is HomeHero.Resume -> {
                    val e = slide.entry
                    BigTitle(e.seriesTitle ?: e.title)
                    Meta(listOfNotNull("${(e.progress.fraction * 100).toInt()}% watched", if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber}" else null, e.title.takeIf { e.seriesTitle != null }))
                    TvButtonRow(buttons) {
                        MagButton("Resume", onClick = { onResume(e) }, icon = MagIcons.Play, modifier = Modifier.focusRequester(focus).then(last))
                    }
                }
                is HomeHero.Title -> {
                    val m = slide.item
                    BigTitle(m.title)
                    Row(Modifier.padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Why it is here comes after the title, with the other facts, not over it.
                        Text(slide.kicker, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.Text, maxLines = 1)
                        m.contentRating?.let { OutlineBadge(it) }
                        m.serverRating?.takeIf { it > 0 }?.let { Text("★ %.1f".format(it), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Amber) }
                        Text(listOfNotNull(m.year?.toString(), m.genres.take(2).joinToString(", ").ifBlank { null }, m.runtimeMs?.let { ms -> (ms / 60_000).let { if (it >= 60) "${it / 60}h ${"%02d".format(it % 60)}m" else "$it min" } }).metaLine(),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1)
                    }
                    m.overview?.let { HeroText(it) }
                    TvButtonRow(buttons) {
                        MagButton("More info", onClick = { onOpenMedia(m) }, icon = MagIcons.Info, modifier = Modifier.focusRequester(focus).then(last))
                    }
                }
            }
        }
        // Slide count as a film-strip of hairline bars; the one showing is ivory and long.
        if (slides.size > 1) Row(Modifier.align(Alignment.BottomEnd).padding(end = 35.dp, bottom = 30.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            slides.forEachIndexed { i, _ ->
                Box(Modifier.size(width = if (i == index) 26.dp else 10.dp, height = 2.dp).background(if (i == index) MagColors.Text else MagColors.overlay(0.32f)))
            }
        }
        if (state.refreshing) Tag("Updating playlists and guide…", Modifier.align(Alignment.TopStart).padding(start = Spacing.ContentStart, top = 18.dp))
    }
}

/** Slide backdrop: artwork when there is any, otherwise a warm gradient with the sport's playing surface. */
@Composable
private fun Backdrop(slide: HomeHero) {
    val image = when (slide) {
        is HomeHero.Title -> slide.item.backdropUrl ?: slide.item.posterUrl
        is HomeHero.Resume -> slide.entry.backdropUrl ?: slide.entry.posterUrl
        is HomeHero.OnNow -> slide.item.programme.iconUrl
        is HomeHero.Match -> null
    }
    Box(
        Modifier.bleedStart().fillMaxSize().drawBehind {
            // No artwork: a dark stage with one low warm light, like a screen before the film starts.
            drawRect(Brush.linearGradient(listOf(MagColors.Night, MagColors.AmbientA, MagColors.AmbientB), start = Offset(0f, 0f), end = Offset(size.width, size.height * 0.8f)))
            drawRect(Brush.radialGradient(listOf(MagColors.Glow.copy(alpha = 0.16f), Color.Transparent), center = Offset(size.width * 0.8f, size.height * 0.55f), radius = size.width * 0.45f))
        },
    ) {
        if (image != null) AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
        else Canvas(Modifier.fillMaxHeight().fillMaxWidth(0.58f).align(Alignment.TopEnd)) { surface((slide as? HomeHero.Match)?.item?.fixture?.sport) }
    }
}

@Composable
private fun BigTitle(title: String) {
    // A title card: tall condensed capitals, big enough to read from the sofa, smaller only for long titles.
    val long = title.length > 28
    Text(title.uppercase(), style = MagType.Hero.copy(fontSize = if (long) 40.sp else 58.sp, lineHeight = if (long) 42.sp else 60.sp),
        color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp).readsAs(title))
}

@Composable
private fun Meta(parts: List<String>, boldFirst: Boolean = false) {
    Row(Modifier.padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        parts.forEachIndexed { i, t ->
            Text(t, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp, fontWeight = if (i == 0 && boldFirst) FontWeight.Bold else FontWeight.Medium),
                color = if (i == 0) MagColors.Text else MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HeroTitle(home: String, away: String) {
    Text(
        // One colour, one weight: the teams carry the line, not a coloured "v" between them.
        "${home.uppercase()} V ${away.uppercase()}",
        style = MagType.Hero.copy(fontSize = if (home.length + away.length > 24) 42.sp else 58.sp, lineHeight = 60.sp),
        color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp).readsAs("$home v $away"),
    )
}

@Composable
private fun HeroText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextOnArt, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(380.dp))
}

/** A thin amber line drawing of the playing surface (or a soft disc for non-sport content). */
private fun DrawScope.surface(sport: Sport?) {
    val c = MagColors.Sky.copy(alpha = 0.32f)
    val st = Stroke(width = 1.5.dp.toPx())
    val cx = size.width * 0.62f
    val cy = size.height * 0.48f
    drawCircle(MagColors.Sky.copy(alpha = 0.12f), radius = size.height * 0.23f, center = Offset(size.width * 0.82f, size.height * 0.15f))
    when (sport) {
        Sport.SOCCER, null -> {
            val rx = size.width * 0.32f; val ry = size.height * 0.33f
            drawOval(c, Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2), style = st)
            drawOval(c, Offset(cx - rx * 0.35f, cy - ry * 0.36f), Size(rx * 0.7f, ry * 0.72f), style = st)
            drawLine(c, Offset(cx, cy - ry), Offset(cx, cy + ry), st.width)
            drawLine(c, Offset(cx - rx, cy), Offset(cx + rx, cy), st.width)
        }
        Sport.BASKETBALL -> {
            val w = size.width * 0.62f; val h = size.height * 0.62f
            val l = cx - w / 2; val t = cy - h / 2
            drawRect(c, Offset(l, t), Size(w, h), style = st)
            drawLine(c, Offset(cx, t), Offset(cx, t + h), st.width)
            drawCircle(c, radius = h * 0.17f, center = Offset(cx, cy), style = st)
            drawArc(c, -90f, 180f, false, Offset(l - h * 0.42f, cy - h * 0.42f), Size(h * 0.84f, h * 0.84f), style = st)
            drawArc(c, 90f, 180f, false, Offset(l + w - h * 0.42f, cy - h * 0.42f), Size(h * 0.84f, h * 0.84f), style = st)
        }
        Sport.AMERICAN_FOOTBALL -> {
            val w = size.width * 0.66f; val h = size.height * 0.56f
            val l = cx - w / 2; val t = cy - h / 2
            drawRect(c, Offset(l, t), Size(w, h), style = st)
            for (i in 1..9) drawLine(c, Offset(l + w * i / 10f, t), Offset(l + w * i / 10f, t + h), st.width * (if (i == 5) 1.6f else 1f))
        }
        Sport.ICE_HOCKEY -> {
            val w = size.width * 0.64f; val h = size.height * 0.6f
            drawRoundRect(c, Offset(cx - w / 2, cy - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h * 0.3f), style = st)
            drawLine(c, Offset(cx, cy - h / 2), Offset(cx, cy + h / 2), st.width)
            drawCircle(c, radius = h * 0.16f, center = Offset(cx, cy), style = st)
            listOf(-0.3f, 0.3f).forEach { dx -> listOf(-0.22f, 0.22f).forEach { dy -> drawCircle(c, radius = h * 0.1f, center = Offset(cx + w * dx, cy + h * dy), style = st) } }
        }
        else -> drawCircle(c, radius = size.height * 0.3f, center = Offset(cx, cy), style = st)
    }
}

/** Both teams' crests for a game card (the abbreviation shows when the provider has no crest). */
private fun com.magstrem.core.model.Fixture.crests() =
    com.magstrem.core.designsystem.CardCrest(home.shortName ?: home.name, home.badgeUrl) to
        com.magstrem.core.designsystem.CardCrest(away.shortName ?: away.name, away.badgeUrl)

/** How long a billboard slide stays while the remote is idle. */
private const val SLIDE_MS = 12_000L
