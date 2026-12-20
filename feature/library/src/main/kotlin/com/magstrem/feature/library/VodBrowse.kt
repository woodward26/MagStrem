@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.magstrem.feature.library

import androidx.compose.animation.Crossfade
import com.magstrem.core.designsystem.Spacing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.data.RecommendationRepository
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.Moods
import com.magstrem.core.data.media.VodPool
import com.magstrem.core.data.media.VodShelves
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.data.media.TitleAction
import com.magstrem.core.data.media.TitleActions
import com.magstrem.core.data.media.TitleMenu
import com.magstrem.core.designsystem.QuickMenu
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.FocusSpec
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.OutlineBadge
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TvButtonRow
import com.magstrem.core.designsystem.TvLazyRow
import com.magstrem.core.designsystem.rememberArtworkAccent
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import com.magstrem.core.model.metaLine

/** One shelf of the browse page. [id] is stable, for keys and focus memory. */
@Immutable
data class BrowseRow(
    val id: String,
    val title: String,
    val note: String?,
    val items: List<MediaItem>,
    val status: RowStatus = RowStatus.OK,
    /** More pages to load when the cursor nears the end (add-on catalogs). */
    val more: Boolean = false,
)

/** OK rows show their titles; a failed catalog shows a Retry tile; an empty one says so (it never vanishes silently). */
enum class RowStatus { OK, FAILED, EMPTY }

/**
 * The rows of one tab, cut from that tab's [VodPool] (so no row can hold the other type); pure, so it is
 * unit-tested. Rows with too few titles to browse are left out; a title appears once per row.
 */
object BrowseRows {
    /** The row id of Discover by mood (a built-in row: it can be moved or hidden in Settings → Rows). */
    const val MOOD_ROW = "mood"

    fun build(
        kind: LibraryKind,
        continuing: List<MediaItem>,
        picks: List<MediaItem>,
        trending: List<MediaItem>,
        pool: VodPool,
        random: List<MediaItem>,
        catalogs: List<com.magstrem.core.data.media.CatalogShelf> = emptyList(),
        layout: com.magstrem.core.model.RowLayout = com.magstrem.core.model.RowLayout(),
        hidden: Set<String> = emptySet(),
        saved: List<MediaItem> = emptyList(),
    ): List<BrowseRow> {
        val type = kind.contentType
        val rows = buildList {
            fun title(id: String) = com.magstrem.core.data.media.BuiltInRows.title(id, type) ?: id
            fun row(id: String, note: String?, items: List<MediaItem>, min: Int = 3, name: String = title(id)) {
                val list = items.filter { kind.holds(it) }.distinctBy { it.key }.take(30)
                if (list.size >= min) add(BrowseRow(id, name, note, list))
            }
            val movies = kind == LibraryKind.MOVIES
            // Continue watching keeps episodes (they are what you resume), so it is filtered by the show's type, not the pool.
            continuing.filter { kind.holds(it.type) }.distinctBy { it.key }.take(30)
                .takeIf { it.isNotEmpty() }?.let { add(BrowseRow("continue", title("continue"), null, it)) }
            // My list: what the viewer saved (hold OK on a title, or the title page), last added first; one title is a row.
            // A saved title still on the sources shows as the sources have it now (rating, overview, quality).
            val current = if (saved.isEmpty()) emptyMap() else pool.all.associateBy { it.key }
            saved.map { current[it.key] ?: it }.filter { kind.holds(it) }.distinctBy { it.key }.take(30)
                .takeIf { it.isNotEmpty() }?.let { add(BrowseRow("mylist", title("mylist"), null, it)) }
            row("trending", "Trending this week on TMDB, from your sources", trending)
            row("recent", if (movies) "Newest on your sources" else "Shows added or updated on your sources", VodShelves.newReleases(pool))
            row("top", "By your sources' ratings", VodShelves.topRated(pool))
            row("picks", "From what you watch on this TV", picks)
            // Discover by mood: one place in the page for every mood; the moods themselves are in [BrowseUiState.moods].
            Moods.shelves(pool).firstOrNull()?.let { add(BrowseRow(MOOD_ROW, title(MOOD_ROW), it.mood.note, it.items)) }
            VodShelves.genres(pool).forEach { genre -> row("genre:$genre", null, VodShelves.byGenre(pool, genre)) }
            // 4K only where a server analysed the file (verified), never from a title.
            row("uhd", "Verified by your media server", pool.all.filter { it.quality?.uhd == true })
            row("random", "Shuffled once per session", random)
            // A small library fills no shelf of three: show what there is rather than call the tab empty.
            if (none { it.id != "continue" && it.id != "mylist" } && catalogs.isEmpty()) row("all", null, pool.all, min = 1, name = if (movies) "All movies" else "All shows")
            // Add-on catalogs come after the app's own rows, one row per catalog, each named and credited.
            catalogs.filter { it.type == type }.forEach { c ->
                val items = c.items.filter { kind.holds(it) }.distinctBy { it.key }.take(com.magstrem.core.data.media.CatalogShelf.MAX_ITEMS)
                add(
                    BrowseRow(
                        c.id, c.title, "From ${c.addon}", items,
                        status = when { c.failed -> RowStatus.FAILED; items.isEmpty() -> RowStatus.EMPTY; else -> RowStatus.OK },
                        more = c.nextOffset != null && items.size < com.magstrem.core.data.media.CatalogShelf.MAX_ITEMS,
                    ),
                )
            }
        }.filter { it.id !in hidden }
        // Merged rows take the place of their first member; then the viewer's order.
        val byId = rows.associateBy { it.id }
        return com.magstrem.core.data.media.RowPlan.plan(rows.map { it.id }, layout, type).mapNotNull { slot ->
            val c = slot.custom ?: return@mapNotNull byId[slot.id]
            if (c.id in hidden) return@mapNotNull null
            val parts = slot.members.mapNotNull { byId[it] }
            val items = com.magstrem.core.model.RowLayout.interleave(parts.map { it.items }) { it.key }.take(com.magstrem.core.data.media.CatalogShelf.MAX_ITEMS)
            BrowseRow(
                c.id, c.title, "From " + parts.mapNotNull { it.note?.removePrefix("From ") }.distinct().joinToString(" + ").ifBlank { "your rows" }, items,
                status = when { items.isNotEmpty() -> RowStatus.OK; parts.isNotEmpty() && parts.all { it.status == RowStatus.FAILED } -> RowStatus.FAILED; else -> RowStatus.EMPTY },
                more = parts.any { it.more },
            )
        }
    }
}

data class BrowseUiState(
    val kind: LibraryKind? = null,
    val rows: List<BrowseRow> = emptyList(),
    val loading: Boolean = true,
    /** Discover by mood: the moods with enough titles, each with its titles ([Moods.shelves]). */
    val moods: List<Moods.Shelf> = emptyList(),
)

/**
 * The TMDB invitation on Movies and TV Shows: only once setup is finished, only while no TMDB key is saved (checked
 * once the key store has loaded, so it never flashes for a TV that has one), and never again after Not now.
 */
object TmdbInvite {
    fun show(storeLoaded: Boolean, keySaved: Boolean, dismissed: Boolean, onboardingDone: Boolean) = storeLoaded && !keySaved && !dismissed && onboardingDone
}

@HiltViewModel
class VodBrowseViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
    private val progress: ProgressRepository,
    private val recommendations: RecommendationRepository,
    private val byok: com.magstrem.core.data.ByokCredentialStore,
    private val myList: com.magstrem.core.data.media.MyListRepository,
    private val titleMenu: TitleMenu,
) : ViewModel() {
    /** Show the TMDB invitation ([TmdbInvite]). */
    val tmdbInvite: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(byok.state, settings.tmdbBannerDismissed, settings.onboardingDone) { k, dismissed, done ->
        TmdbInvite.show(k.loaded, k.tmdbStatus != com.magstrem.core.data.KeyStatus.NOT_CONFIGURED, dismissed, done)
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)

    fun dismissTmdbInvite() { viewModelScope.launch { settings.setTmdbBannerDismissed() } }

    private val _state = MutableStateFlow(BrowseUiState())
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** The quick menu of a title card (hold OK or the Menu key), or null when closed. */
    private val _actions = MutableStateFlow<TitleActions?>(null)
    val actions: StateFlow<TitleActions?> = _actions.asStateFlow()

    /** Opens the quick menu with what is true of the title now (on My list, watched). */
    fun openActions(rowId: String, item: MediaItem) {
        viewModelScope.launch { _actions.value = titleMenu.open(rowId, item) }
    }

    fun closeActions() { _actions.value = null }

    fun act(action: TitleAction) {
        val a = _actions.value ?: return
        _actions.value = null
        viewModelScope.launch {
            titleMenu.act(a, action)?.let { marks[a.item.key] = it; publishNow() }
        }
    }

    /** Titles marked watched or unwatched from their cards this visit: their rows show the new state without gathering again. */
    private val marks = java.util.concurrent.ConcurrentHashMap<com.magstrem.core.model.MediaKey, com.magstrem.core.model.WatchProgress>()

    /** Leaving for a title page or the player: what happens there is newer than these marks. */
    fun leaving() { marks.clear(); _actions.value = null }

    /** The card opened last ("row|key"), so coming back from its page lands on it. */
    var lastOpened: String? = null

    /** The mood picked in Discover by mood (kept while the page is in the back stack, so coming back shows the same titles). */
    var mood by androidx.compose.runtime.mutableStateOf<String?>(null)

    private var catalogs: List<com.magstrem.core.data.media.CatalogShelf> = emptyList()
    private var layout = com.magstrem.core.model.RowLayout()
    private var hidden: Set<String> = emptySet()

    /** The catalog rows a row id stands for: itself, or every member of a merged row. */
    private fun membersOf(rowId: String): List<com.magstrem.core.data.media.CatalogShelf> =
        layout.custom.firstOrNull { it.id == rowId }?.let { c -> catalogs.filter { it.id in c.members } } ?: catalogs.filter { it.id == rowId }
    private var publishNow: () -> Unit = {}
    private val paging = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** A failed catalog row's Retry: read its first page again. */
    fun retryCatalog(rowId: String) {
        membersOf(rowId).filter { it.failed || layout.custom.none { c -> c.id == rowId } }.forEach { retryOne(it.id) }
    }

    private fun retryOne(rowId: String) {
        val c = catalogs.firstOrNull { it.id == rowId } ?: return
        viewModelScope.launch {
            val page = runCatching { library.catalogPage(c.sourceId, c.libraryId, 0) }
            catalogs = catalogs.map { if (it.id == rowId) it.copy(items = page.getOrNull()?.items.orEmpty(), nextOffset = page.getOrNull()?.nextOffset, failed = page.isFailure) else it }
            publishNow()
        }
    }

    /** The cursor is near the end of a catalog row: fetch its next page (once at a time per row). */
    fun loadMore(rowId: String) {
        val members = membersOf(rowId)
        if (members.size != 1 || members[0].id != rowId) { members.forEach { loadMore(it.id) }; return }
        val c = members[0]
        val offset = c.nextOffset ?: return
        if (c.items.size >= com.magstrem.core.data.media.CatalogShelf.MAX_ITEMS || !paging.add(rowId)) return
        viewModelScope.launch {
            val page = runCatching { library.catalogPage(c.sourceId, c.libraryId, offset) }.getOrNull()
            catalogs = catalogs.map { if (it.id == rowId) it.copy(items = (it.items + page?.items.orEmpty()).distinctBy { i -> i.key }, nextOffset = page?.nextOffset?.takeIf { page.items.isNotEmpty() }) else it }
            paging.remove(rowId)
            publishNow()
        }
    }

    /** [refresh]: gather the titles again rather than reuse this session's (Refresh on the empty page). */
    fun load(kind: LibraryKind, refresh: Boolean = false) {
        if (!refresh && _state.value.kind == kind && job != null) return
        job?.cancel()
        marks.clear()
        _state.value = BrowseUiState(kind = kind, loading = true)
        job = viewModelScope.launch {
            val type = kind.contentType
            var continuing = emptyList<MediaItem>()
            var picks = emptyList<MediaItem>()
            var trending = emptyList<MediaItem>()
            var pool = VodPool(type, emptyList(), emptyList())
            var random = emptyList<MediaItem>()
            var saved = emptyList<MediaItem>()
            fun publish(done: Boolean) = _state.update {
                val rows = BrowseRows.build(kind, continuing, picks, trending, pool, random, catalogs, layout, hidden, saved)
                fun marked(items: List<MediaItem>) = if (marks.isEmpty()) items else items.map { i -> marks[i.key]?.let { p -> i.copy(progress = p) } ?: i }
                val moods = if (rows.any { r -> r.id == BrowseRows.MOOD_ROW }) Moods.shelves(pool).map { m -> m.copy(items = marked(m.items.filter { i -> kind.holds(i) })) } else emptyList()
                it.copy(rows = rows.map { r -> r.copy(items = marked(r.items)) }, loading = !done, moods = moods)
            }
            publishNow = { publish(true) }
            launch {
                progress.observeContinueWatching(30).collect { list ->
                    continuing = list.filter { e -> kind.holds(e.type) }.map { e ->
                        MediaItem(e.key, e.type, e.seriesTitle?.let { s -> "$s\u2003${e.title}" } ?: e.title, posterUrl = e.posterUrl, backdropUrl = e.backdropUrl, progress = e.progress,
                            seasonNumber = e.seasonNumber, episodeNumber = e.episodeNumber, seriesTitle = e.seriesTitle, runtimeMs = e.progress.durationMs.takeIf { it > 0 })
                    }
                    publish(false)
                }
            }
            launch { myList.observe().collect { list -> saved = list; publish(!_state.value.loading) } }
            launch { picks = runCatching { recommendations.media(30) }.getOrDefault(emptyList()).map { it.item }; publish(false) }
            // One gathering per tab (every source at once, a slow one dropped after 12 s); every row is cut from it.
            pool = runCatching { library.vodPool(type, refresh) }.getOrDefault(pool)
            random = runCatching { library.getRandomBatch(type, 20) }.getOrDefault(emptyList())
            publish(false)
            trending = runCatching { withTimeoutOrNull(8_000) { library.getTrending(type) } }.getOrNull().orEmpty()
            // Add-on catalogs, one row each; rows the viewer hid stay out, and come back when switched on.
            launch {
                settings.hiddenRows.distinctUntilChanged().collect { h ->
                    hidden = h
                    catalogs = runCatching { library.catalogShelves(type, h) }.getOrDefault(emptyList())
                    publish(true)
                }
            }
            // The viewer's row order and merged rows (Settings → Rows); applied without fetching anything again.
            launch {
                kotlinx.coroutines.flow.combine(settings.rowOrder(type), settings.customRows) { o, c -> com.magstrem.core.model.RowLayout(o, c) }
                    .distinctUntilChanged().collect { layout = it; publish(true) }
            }
            publish(true)
            // A source switched on or off for this tab in Settings: gather again (this job is replaced).
            // Only this tab's switches count: turning a source off for TV Shows leaves Movies alone.
            library.vodExclusions.map { all -> all.filter { it.endsWith(":${type.name}") }.toSet() }.distinctUntilChanged().drop(1).collect { load(kind, refresh = true) }
        }
    }
}

/** The empty state of a tab: says which kind is missing, never a generic "nothing here". */
fun emptyTitle(kind: LibraryKind) = if (kind == LibraryKind.SERIES) "No TV shows in this playlist" else "No movies in this playlist"

/**
 * A tab's browse page: a large hero for the title under the cursor (its artwork, tinted with a colour
 * taken from it), then shelves. The hero follows the cursor once it rests (120 ms), so holding a direction
 * across a shelf does not decode a backdrop per poster. The focused poster grows and its neighbours dim
 * (done in the draw phase, not by recomposing). Coming back from a title lands on the poster opened.
 */
@Composable
fun VodBrowse(
    kind: LibraryKind, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem) -> Unit, onManageSources: () -> Unit = {}, onAddTmdbKey: () -> Unit = {},
    /** The title the hero shows, for a screen that paints its artwork behind everything ([artBehind]). */
    onHero: (MediaItem?) -> Unit = {},
    artBehind: Boolean = false,
    viewModel: VodBrowseViewModel = hiltViewModel(),
) {
    LaunchedEffect(kind) { viewModel.load(kind) }
    val s by viewModel.state.collectAsStateWithLifecycle()
    val invite by viewModel.tmdbInvite.collectAsStateWithLifecycle()
    // Per kind: switching between films and series must not keep the other page's title in the hero.
    val focused = remember(kind) { mutableStateOf<MediaItem?>(null) }
    var hero by remember(kind) { mutableStateOf<MediaItem?>(null) }
    LaunchedEffect(kind) { snapshotFlow { focused.value }.debounce(120).collect { if (it != null) hero = it } }
    val shownHero = (hero ?: s.rows.firstOrNull()?.items?.firstOrNull())?.takeIf { s.kind == kind && kind.holds(it) }
    LaunchedEffect(shownHero?.key) { onHero(shownHero) }
    val restore = remember { FocusRequester() }
    val restoreTarget = viewModel.lastOpened
    // Once per return to the page, when its rows are there: a later reload must not pull the cursor back here.
    LaunchedEffect(restoreTarget) {
        if (restoreTarget == null) return@LaunchedEffect
        snapshotFlow { viewModel.state.value.rows.isNotEmpty() }.first { it }
        // A request can be overtaken in the same frames by the app's rule that focus is never lost (which enters
        // the page at its first poster): ask again until the poster opened is the one under the cursor.
        repeat(10) {
            restore.requestWhenReady()
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            if (focused.value?.let { restoreTarget.endsWith("|" + it.key.encode()) } == true) return@LaunchedEffect
        }
    }
    val actions by viewModel.actions.collectAsStateWithLifecycle()
    // The card whose menu is (or was last) open, so closing the menu puts the cursor back on it.
    var menuFrom by remember(kind) { mutableStateOf<String?>(null) }
    var menuClosed by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val menuReturn = remember { FocusRequester() }
    // The last action took the card off its row (off My list in the My list row, off Continue watching).
    var menuRemoved by remember { mutableStateOf(false) }
    val rowReturn = remember { FocusRequester() }
    LaunchedEffect(menuClosed) {
        val target = menuFrom?.takeIf { menuClosed > 0 } ?: return@LaunchedEffect
        val rowId = target.substringBefore('|')
        if (menuRemoved) {
            // The card leaves its row a moment later, once the change is saved: wait for that, then put the cursor on
            // the title that takes its place, so it stays in the row instead of jumping to another one.
            fun row() = viewModel.state.value.rows.firstOrNull { it.id == rowId }
            kotlinx.coroutines.withTimeoutOrNull(3_000) {
                snapshotFlow { row()?.items?.any { target.endsWith("|" + it.key.encode()) } == true }.first { !it }
            }
            repeat(10) {
                if (!rowReturn.requestWhenReady(frames = 10)) return@LaunchedEffect
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                if (focused.value?.let { f -> row()?.items?.any { it.key == f.key } } == true) return@LaunchedEffect
            }
            return@LaunchedEffect
        }
        // As on coming back from a title: the rule that focus is never lost can enter the page at its first poster in
        // the same frames, so ask again until the card is the one under the cursor (it may be gone: then let it be).
        repeat(10) {
            if (!menuReturn.requestWhenReady(frames = 10)) return@LaunchedEffect
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            if (focused.value?.let { target.endsWith("|" + it.key.encode()) } == true) return@LaunchedEffect
        }
    }
    val openMenu: (String, MediaItem) -> Unit = { rowId, item -> menuFrom = "$rowId|${item.key.encode()}"; viewModel.openActions(rowId, item) }
    val open: (String, MediaItem) -> Unit = { rowId, item ->
        viewModel.leaving()
        viewModel.lastOpened = "$rowId|${item.key.encode()}"
        if (rowId == TitleActions.CONTINUE_ROW) onPlay(item) else onOpen(item)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = maxHeight * 0.38f
        Hero(shownHero, Modifier.fillMaxWidth().height(heroHeight), drawArt = !artBehind, onPlay = { it?.let { item -> viewModel.lastOpened = null; if (item.type == MediaType.SERIES) onOpen(item) else onPlay(item) } }, onOpen = { it?.let(onOpen) })
        LazyColumn(
            Modifier.fillMaxSize().padding(top = heroHeight),
            contentPadding = PaddingValues(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (s.rows.isEmpty()) item(key = "empty") {
                if (s.loading) LoadingSpinner(Modifier.padding(top = 30.dp))
                else StateMessage(
                    emptyTitle(kind),
                    "None of your sources returned any ${kind.noun}, or they are switched off for this tab (Settings → Playlists & sources).",
                    actionLabel = "Refresh", onAction = { viewModel.load(kind, refresh = true) },
                    secondaryLabel = "Manage sources", onSecondary = onManageSources,
                )
            }
            // The TMDB invitation sits below the second shelf: seen while browsing, never in the way of the first Down.
            val split = minOf(2, s.rows.size)
            listOf(s.rows.take(split), s.rows.drop(split)).forEachIndexed { part, rows ->
                if (part == 1 && invite && s.rows.isNotEmpty()) item(key = "tmdb-invite") { TmdbInviteBanner(onAdd = onAddTmdbKey, onDismiss = viewModel::dismissTmdbInvite) }
                items(rows, key = { it.id }, contentType = { if (it.id == BrowseRows.MOOD_ROW) "mood" else "shelf" }) { row ->
                    val shelf: @Composable (BrowseRow, Boolean) -> Unit = { r, titled ->
                        Shelf(
                            r, focused, restoreTarget, restore, onClick = { open(r.id, it) }, onRetry = { viewModel.retryCatalog(r.id) }, onNearEnd = { viewModel.loadMore(r.id) },
                            onActions = { openMenu(r.id, it) }, menuFrom = menuFrom, menuReturn = menuReturn,
                            rowReturn = rowReturn.takeIf { menuFrom?.startsWith(r.id + "|") == true }, titled = titled,
                        )
                    }
                    if (row.id == BrowseRows.MOOD_ROW && s.moods.isNotEmpty()) MoodShelf(row, s.moods, viewModel.mood, onSelect = { viewModel.mood = it }) { shelf(it, false) }
                    else shelf(row, true)
                }
            }
        }
        actions?.let { a ->
            val entries = a.entries
            QuickMenu(
                a.item.title, entries.map { it.second }, openedFor = a,
                onPick = { i ->
                    val action = entries[i].first
                    // Details opens the title page, from Continue watching too (where OK resumes instead).
                    if (action == TitleAction.DETAILS) {
                        viewModel.closeActions(); viewModel.leaving()
                        viewModel.lastOpened = "${a.rowId}|${a.item.key.encode()}"
                        onOpen(a.item)
                    } else {
                        menuRemoved = action == TitleAction.FORGET || (action == TitleAction.MY_LIST && a.saved && a.rowId == "mylist")
                        viewModel.act(action); menuClosed++
                    }
                },
                onDismiss = { viewModel.closeActions(); menuRemoved = false; menuClosed++ },
            )
        }
    }
}

/** Asks once for a TMDB key: what it adds, a way to add it, and Not now (which is final). */
@Composable
private fun TmdbInviteBanner(onAdd: () -> Unit, onDismiss: () -> Unit) {
    com.magstrem.core.designsystem.GlassPanel(Modifier.fillMaxWidth().padding(end = Spacing.SafeHorizontal, bottom = 6.dp), padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Add a TMDB key", style = MaterialTheme.typography.titleMedium)
                Text(
                    "A free key from themoviedb.org adds ratings, artwork, cast and the Trending rows. Enter it from your phone, paste it, or type it.",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            TvButtonRow(atScreenEdge = false) {
                MagButton("Add TMDB key", onAdd, compact = true)
                MagButton("Not now", onDismiss, compact = true)
            }
        }
    }
}

@Composable
private fun Hero(item: MediaItem?, modifier: Modifier, drawArt: Boolean = true, onPlay: (MediaItem?) -> Unit, onOpen: (MediaItem?) -> Unit) {
    // Artwork colour only when the viewer chose it, and only once the cursor has rested on a title.
    val fromArt = com.magstrem.core.designsystem.LocalAppearance.current.accent == com.magstrem.core.model.AccentSource.FromArtwork
    val accent = rememberArtworkAccent((item?.posterUrl ?: item?.backdropUrl).takeIf { fromArt }, debounceMs = 800)
    Box(modifier) {
        // With the screen painting the artwork full-bleed behind its glass, the hero is only the words and buttons.
        if (drawArt) {
            Crossfade(item?.backdropUrl ?: item?.posterUrl, animationSpec = tween(250), label = "hero") { url ->
                if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            }
            // The profiles' scrim: dark from the left where the text is, fading down into the page.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to MagColors.Background, 0.3f to MagColors.Background.copy(alpha = 0.85f), 0.7f to MagColors.Background.copy(alpha = 0.2f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 0.8f to (accent ?: MagColors.Background).copy(alpha = 0.3f), 1f to MagColors.Background)))
        }
        if (item != null) Column(Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 6.dp).width(560.dp)) {
            Text(item.title, style = MaterialTheme.typography.displaySmall.copy(fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MetaChips(item, Modifier.padding(top = 8.dp), withRuntime = false)
            item.overview?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)) }
            TvButtonRow(Modifier.padding(top = 8.dp), atScreenEdge = false) {
                val resumable = item.progress?.let { !it.completed && it.positionMs > 0 } == true
                MagButton(
                    when { item.type == MediaType.SERIES -> "Episodes"; resumable -> "Resume"; else -> "Play" },
                    { onPlay(item) }, icon = MagIcons.Play, compact = true,
                )
                MagButton("Details", { onOpen(item) }, icon = MagIcons.Info, compact = true)
            }
        }
    }
}

@Composable
private fun Shelf(
    row: BrowseRow, focused: MutableState<MediaItem?>, restoreTarget: String?, restore: FocusRequester, onClick: (MediaItem) -> Unit, onRetry: () -> Unit = {}, onNearEnd: () -> Unit = {},
    onActions: (MediaItem) -> Unit = {}, menuFrom: String? = null, menuReturn: FocusRequester? = null,
    /** The way back into this row after its card's quick menu took the card off it. */
    rowReturn: FocusRequester? = null,
    /** False under a heading of its own (Discover by mood puts its chips between the heading and the posters). */
    titled: Boolean = true,
) {
    val rowHasFocus = remember { mutableStateOf(false) }
    Column {
        if (titled) com.magstrem.core.designsystem.ProfileSectionTitle(row.title, Modifier.padding(start = 2.dp, top = 6.dp), note = row.note)
        TvLazyRow(
            Modifier.onFocusChanged { rowHasFocus.value = it.hasFocus },
            focusRequester = rowReturn,
            // Room above and below for the focused poster to grow without being cut by the row.
            contentPadding = PaddingValues(start = 6.dp, end = Spacing.SafeHorizontal, top = 12.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            atScreenEdge = false,
        ) {
            if (row.status == RowStatus.FAILED) item(key = "retry") {
                MagButton("Couldn't load. Try again", onRetry, modifier = Modifier.padding(vertical = 40.dp))
            }
            if (row.status == RowStatus.EMPTY) item(key = "empty") {
                Text("No items in this catalog", color = MagColors.TextSecondary, modifier = Modifier.padding(vertical = 48.dp, horizontal = 8.dp))
            }
            itemsIndexed(row.items, key = { _, it -> it.key.encode() }, contentType = { _, _ -> "poster" }) { index, item ->
                // Within three of the end of a catalog row that has more: the next page is fetched (lazily, once).
                if (row.more && index >= row.items.size - 3) LaunchedEffect(row.items.size) { onNearEnd() }
                val id = "${row.id}|${item.key.encode()}"
                BrowseCard(
                    item, rowHasFocus,
                    modifier = Modifier.then(if (restoreTarget == id) Modifier.focusRequester(restore) else Modifier)
                        .then(if (menuFrom == id && menuReturn != null) Modifier.focusRequester(menuReturn) else Modifier),
                    onFocused = { focused.value = item },
                    onClick = { onClick(item) },
                    onActions = { onActions(item) },
                )
            }
        }
    }
}

/**
 * Discover by mood: the heading, a row of moods, and the picked mood's titles. Moving along the moods shows each
 * one's titles below (no OK needed); Down goes into them. Only moods with enough titles are offered ([Moods.shelves]).
 */
@Composable
private fun MoodShelf(row: BrowseRow, moods: List<Moods.Shelf>, selected: String?, onSelect: (String) -> Unit, posters: @Composable (BrowseRow) -> Unit) {
    val current = moods.firstOrNull { it.mood.id == selected } ?: moods.first()
    val chips = remember { FocusRequester() }
    // Down from the row above always lands on the moods (the wide poster row below them would otherwise win the
    // move from anything right of the chips); Up from below comes back to the posters.
    Column(
        Modifier.focusProperties {
            onEnter = { if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Down) runCatching { chips.requestFocus() } }
        }.focusGroup(),
    ) {
        com.magstrem.core.designsystem.ProfileSectionTitle(row.title, Modifier.padding(start = 2.dp, top = 6.dp), note = current.mood.note)
        TvLazyRow(
            focusRequester = chips,
            contentPadding = PaddingValues(start = 6.dp, end = Spacing.SafeHorizontal, top = 10.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            atScreenEdge = false,
        ) {
            items(moods, key = { it.mood.id }) { m ->
                com.magstrem.core.designsystem.MagChip(
                    m.mood.label, selected = m.mood.id == current.mood.id, onClick = { onSelect(m.mood.id) },
                    modifier = Modifier.onFocusChanged { if (it.hasFocus && m.mood.id != current.mood.id) onSelect(m.mood.id) },
                )
            }
        }
        posters(row.copy(items = current.items, note = current.mood.note))
    }
}

/** Poster that grows (1.12) when focused while its row's other posters dim to 75%; both read in the draw phase. */
@Composable
private fun BrowseCard(item: MediaItem, rowHasFocus: State<Boolean>, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit, onActions: () -> Unit = {}) {
    val source = remember { MutableInteractionSource() }
    val isFocused = source.collectIsFocusedAsState()
    LaunchedEffect(isFocused.value) { if (isFocused.value) onFocused() }
    Column(modifier.width(112.dp).graphicsLayer { alpha = if (rowHasFocus.value && !isFocused.value) 0.75f else 1f }) {
        // Hold OK, or the Menu key, opens the card's quick menu (My list, watched, Continue watching).
        MagFocusSurface(
            onClick = onClick, onLongClick = onActions, interactionSource = source, focusedScale = FocusSpec.SELECTED_SCALE, shape = RoundedCornerShape(4.dp),
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).semantics { contentDescription = item.title }
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onActions(); true } else false },
        ) {
            Box(Modifier.fillMaxSize().background(MagColors.SurfaceRaised)) {
                if (item.posterUrl != null) AsyncImage(model = com.magstrem.core.designsystem.rememberPosterModel(item.posterUrl, item.posterRef()), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(item.title, Modifier.align(Alignment.Center).padding(8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                item.quality?.takeIf { it.uhd }?.let { Tag("4K", Modifier.align(Alignment.TopEnd).padding(6.dp).background(MagColors.scrim(0.8f), RoundedCornerShape(2.dp)).padding(horizontal = 4.dp, vertical = 1.dp), color = Color.White) }
                item.serverRating?.takeIf { it > 0 }?.let { com.magstrem.core.designsystem.RatingBadge(it, Modifier.align(Alignment.BottomEnd).padding(6.dp)) }
                item.progress?.takeIf { !it.completed && it.fraction > 0f }?.let { p ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).drawBehind {
                        drawRect(MagColors.scrim(0.33f))
                        drawRect(MagColors.Sky, size = Size(size.width * p.fraction, size.height))
                    })
                }
            }
        }
        // As on the profiles: the title, then its year and kind, quieter.
        Text(item.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(item.year?.toString(), if (item.type == MediaType.SERIES) "Series" else "Film").metaLine(),
            style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1,
        )
    }
}
