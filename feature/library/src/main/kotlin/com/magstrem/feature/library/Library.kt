@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.magstrem.feature.library

import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.Spacing
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.OutlineBadge
import com.magstrem.core.designsystem.MagMotion
import coil3.compose.AsyncImage
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.animation.Crossfade
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.focus.focusRequester
import com.magstrem.core.designsystem.requestWhenReady
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MediaSourceRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.PosterCard
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaSourceInfo
import com.magstrem.core.model.MediaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject
import com.magstrem.core.model.metaLine

/**
 * The two on-demand tabs. Separate route classes, so each tab keeps its own back stack (and its own view models:
 * rows, focus memory and the title opened last) when the rail switches between them.
 */
@Serializable data object MoviesRoute

@Serializable data object TvShowsRoute

/** The route of a tab. */
fun LibraryKind.route(): Any = if (this == LibraryKind.SERIES) TvShowsRoute else MoviesRoute

/**
 * The tab the remote's on-demand button opens: [landing] is MOVIE, SERIES or LAST (the tab used last, [last],
 * which is kept across restarts). Anything unknown opens Movies.
 */
fun vodLandingKind(landing: String, last: String): LibraryKind = when (if (landing == "LAST") last else landing) {
    "SERIES" -> LibraryKind.SERIES
    else -> LibraryKind.MOVIES
}

fun NavGraphBuilder.libraryScreen(onOpen: (MediaItem) -> Unit, onAddSource: () -> Unit, onPlay: (MediaItem) -> Unit = {}, onAddTmdbKey: () -> Unit = {}) {
    composable<MoviesRoute> { LibraryScreen(LibraryKind.MOVIES, onOpen, onAddSource, onPlay, onAddTmdbKey) }
    composable<TvShowsRoute> { LibraryScreen(LibraryKind.SERIES, onOpen, onAddSource, onPlay, onAddTmdbKey) }
}

data class LibraryUiState(
    val sources: List<MediaSourceInfo>? = null,
    /** Some source exists, even if none has anything for this tab (or all are switched off for it). */
    val anySources: Boolean = false,
    val sourceId: Long? = null,
    val libraries: List<MediaLibrary> = emptyList(),
    val libraryId: String? = null,
    /** Folder navigation inside a library (network shares, home videos). */
    val folders: List<MediaItem> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    val nextOffset: Int? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** Upcoming-episodes calendar; null until loaded. */
    val calendar: List<MediaItem>? = null,
    val showCalendar: Boolean = false,
    /** What this profile watched, most recent first; null until loaded. */
    val history: List<com.magstrem.core.model.ResumeEntry>? = null,
    val showHistory: Boolean = false,
    val filter: LibraryFilter = LibraryFilter.ALL,
    /** Movies or TV Shows (fixed per tab): which collections and titles the screen shows. */
    val kind: LibraryKind = LibraryKind.MOVIES,
    /** The browse page (hero and shelves across every source) rather than one collection's wall. */
    val browse: Boolean = true,
    /** Search in this tab (films in Movies, series in TV Shows) across every source. */
    val showSearch: Boolean = false,
    val query: String = "",
    /** Titles found for [query]; null before two letters are typed. */
    val results: List<MediaItem>? = null,
    val searching: Boolean = false,
) {
    /** The open source's collections of the chosen [kind]. */
    val kindLibraries: List<MediaLibrary> get() = libraries.filter { kind.holds(it.kind) }

    /** Calendar and History replace the title wall. */
    val special: Boolean get() = showCalendar || showHistory || showSearch

    val browsing: Boolean get() = browse && !special

    /** The titles of the open collection that pass [filter]. Folders always show, so they stay browsable. */
    val shown: List<MediaItem>
        get() = items.filter { it.type == MediaType.FOLDER || kind.holds(it) }.let { list ->
            when (filter) {
                LibraryFilter.ALL -> list
                LibraryFilter.UNWATCHED -> list.filter { it.type == MediaType.FOLDER || (it.progress == null && !it.serverCompleted && (it.serverPositionMs ?: 0) == 0L) }
                LibraryFilter.STARTED -> list.filter { it.type == MediaType.FOLDER || it.progress?.completed == false }
            }
        }
}

enum class LibraryKind(val label: String, val noun: String) {
    MOVIES("Movies", "movies"),
    SERIES("TV Shows", "TV shows");

    fun holds(type: MediaType): Boolean = when (this) {
        SERIES -> type == MediaType.SERIES || type == MediaType.SEASON || type == MediaType.EPISODE
        MOVIES -> type != MediaType.SERIES && type != MediaType.SEASON && type != MediaType.EPISODE
    }

    /** Whether a title belongs in this tab: decided by its content type, set when the source was read. */
    fun holds(item: MediaItem): Boolean = item.type != MediaType.FOLDER && item.contentType == contentType

    val contentType: com.magstrem.core.model.VodContentType
        get() = if (this == SERIES) com.magstrem.core.model.VodContentType.SERIES else com.magstrem.core.model.VodContentType.MOVIE
}

/** Which titles of a collection the wall shows. Applies to what has been loaded; more loads as you scroll. */
enum class LibraryFilter(val label: String, val empty: String) {
    ALL("Everything", "Nothing playable here."),
    UNWATCHED("Not watched yet", "Everything loaded so far has been started or watched."),
    STARTED("Started", "Nothing in progress here."),
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val sources: MediaSourceRepository,
    private val library: LibraryRepository,
    private val progress: com.magstrem.core.data.media.ProgressRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    private val boundKind = kotlinx.coroutines.CompletableDeferred<LibraryKind>()

    /** Which tab this is; fixed for the life of the view model (one per tab). Nothing loads until it is known. */
    fun bind(kind: LibraryKind) {
        if (boundKind.complete(kind)) _state.update { it.copy(kind = kind) }
    }

    init {
        viewModelScope.launch {
            val kind = boundKind.await()
            runCatching { sources.ensureXtreamSources() }
            // In the viewer's order of sources (Settings → Add-ons), only those with something for this tab; the
            // tab opens on the first.
            kotlinx.coroutines.flow.combine(library.tabSources(kind.contentType), sources.observe()) { tab, all -> tab to all.isNotEmpty() }.collect { (list, any) ->
                _state.update { it.copy(sources = list, anySources = any) }
                if (_state.value.sourceId == null || list.none { it.id == _state.value.sourceId }) list.firstOrNull()?.let { selectSource(it.id) }
            }
        }
    }

    private var historyJob: Job? = null

    fun showHistory() {
        _state.update { it.copy(showHistory = true, showCalendar = false, showSearch = false, sourceId = null, libraryId = null) }
        if (historyJob?.isActive == true) return
        historyJob = viewModelScope.launch { progress.observeHistory().collect { list -> _state.update { it.copy(history = list) } } }
    }

    fun setFilter(filter: LibraryFilter) = _state.update { it.copy(filter = filter) }

    /** The title opened last from the wall, so coming back lands on it. */
    var lastOpened: String? = null

    fun setBrowse(on: Boolean) = _state.update {
        it.copy(browse = on, showCalendar = if (on) false else it.showCalendar, showHistory = if (on) false else it.showHistory, showSearch = if (on) false else it.showSearch)
    }

    private var searchJob: kotlinx.coroutines.Job? = null

    /** Search in this tab: the field takes the cursor; what was typed before is kept. */
    fun showSearch() = _state.update { it.copy(showSearch = true, showHistory = false, showCalendar = false, browse = false) }

    /** Searches this tab's titles (films or series) from every source once typing pauses. */
    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        val text = query.trim()
        if (text.length < 2) { _state.update { it.copy(results = null, searching = false) }; return }
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SEARCH_SETTLE_MS)
            _state.update { it.copy(searching = true) }
            val kind = _state.value.kind
            // The titles the sources already listed, matched here (many sources cannot search), then what sources that
            // can search answer; each title once.
            val listed = runCatching { library.vodPool(kind.contentType) }.getOrNull()?.all.orEmpty()
            val local = TitleSearch.find(text, listed)
            val remote = runCatching { library.search(text) }.getOrDefault(emptyList()).filter { kind.holds(it) }
            val found = (local + remote).distinctBy { it.key }
            _state.update { if (it.query.trim() == text) it.copy(results = found, searching = false) else it }
        }
    }

    fun showCalendar() {
        _state.update { it.copy(showCalendar = true, showHistory = false, showSearch = false, sourceId = null, libraryId = null) }
        viewModelScope.launch {
            val list = runCatching { library.upcoming() }.getOrDefault(emptyList())
            _state.update { it.copy(calendar = list) }
        }
    }

    fun selectSource(id: Long) {
        _state.update { LibraryUiState(sources = it.sources, sourceId = id, loading = true, calendar = it.calendar, history = it.history, filter = it.filter, kind = it.kind, browse = it.browse) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runCatching { library.libraries(id) }
                .onSuccess { libs ->
                    _state.update { it.copy(libraries = libs, loading = false) }
                    _state.value.kindLibraries.firstOrNull()?.let { selectLibrary(it.id) }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Source unavailable") } }
        }
    }

    fun selectLibrary(libraryId: String) {
        val sid = _state.value.sourceId ?: return
        _state.update { it.copy(libraryId = libraryId, folders = emptyList(), items = emptyList(), nextOffset = null, loading = true, error = null, showCalendar = false, showHistory = false, showSearch = false) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runCatching { library.page(sid, libraryId, 0) }
                .onSuccess { p -> _state.update { it.copy(items = p.items, nextOffset = p.nextOffset, loading = false) } }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Could not load the library") } }
        }
    }

    /** Called when focus nears the end of the grid. */
    fun loadMore() {
        val s = _state.value
        val sid = s.sourceId ?: return
        val lib = s.libraryId ?: return
        val offset = s.nextOffset ?: return
        if (s.loading || s.folders.isNotEmpty()) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            runCatching { library.page(sid, lib, offset) }
                .onSuccess { p -> _state.update { it.copy(items = it.items + p.items, nextOffset = p.nextOffset, loading = false) } }
                .onFailure { _state.update { it.copy(loading = false) } }
        }
    }

    fun openFolder(folder: MediaItem) {
        _state.update { it.copy(folders = it.folders + folder, items = emptyList(), loading = true) }
        viewModelScope.launch {
            runCatching { library.children(folder) }
                .onSuccess { list -> _state.update { it.copy(items = list, nextOffset = null, loading = false) } }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message) } }
        }
    }

    fun upFolder() {
        val folders = _state.value.folders
        if (folders.isEmpty()) return
        if (folders.size == 1) { _state.value.libraryId?.let(::selectLibrary); return }
        val parent = folders[folders.size - 2]
        _state.update { it.copy(folders = folders.dropLast(2)) }
        openFolder(parent)
    }
}

@Composable
fun LibraryScreen(kind: LibraryKind, onOpen: (MediaItem) -> Unit, onAddSource: () -> Unit, onPlay: (MediaItem) -> Unit = {}, onAddTmdbKey: () -> Unit = {}, viewModel: LibraryViewModel = hiltViewModel()) {
    LaunchedEffect(viewModel, kind) { viewModel.bind(kind) } // the view model waits for this before loading
    val s by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = s.folders.isNotEmpty()) { viewModel.upFolder() }
    AmbientBackground {
        val sources = s.sources
        when {
            sources == null -> LoadingSpinner(Modifier.align(Alignment.Center))
            sources.isEmpty() && s.anySources -> StateMessage(
                "No ${kind.noun} in your sources",
                "None of your sources has ${kind.noun} for this tab, or they are switched off for it. Settings → Add-ons turns each source on or off per tab and sets their order.",
                Modifier.align(Alignment.Center), actionLabel = "Manage sources", onAction = onAddSource,
            )
            sources.isEmpty() -> StateMessage(
                "No media sources", "Connect Jellyfin, Emby, Plex or a network share, or add an Xtream Codes playlist for its movies and series.",
                Modifier.align(Alignment.Center), actionLabel = "Add media server", onAction = onAddSource,
            )
            else -> {
                // The title under the cursor fills the top of the screen: artwork behind, what it is in front.
                // The cursor's title is written on every D-pad step but only read by the flow below, so moving
                // through the wall recomposes nothing; the header follows once the cursor rests (HERO_SETTLE_MS).
                val focusedItem = remember { mutableStateOf<MediaItem?>(null) }
                var heroItem by remember { mutableStateOf<MediaItem?>(null) }
                LaunchedEffect(Unit) { snapshotFlow { focusedItem.value }.debounce(HERO_SETTLE_MS).collect { heroItem = it } }
                val shown = s.shown
                // Coming back from a title's page lands on its poster, not at the top of the wall.
                val wallRestore = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(viewModel.lastOpened, shown.isNotEmpty(), s.browsing) {
                    if (viewModel.lastOpened != null && shown.isNotEmpty() && !s.browsing) wallRestore.requestWhenReady()
                }
                val hero = remember(heroItem, shown) { heroItem?.takeIf { f -> shown.any { it.key == f.key } } ?: shown.firstOrNull() }
                // A filter can leave few of the loaded titles: fetch on until the wall has something to show.
                LaunchedEffect(s.filter, shown.size, s.nextOffset, s.loading) { if (s.filter != LibraryFilter.ALL && shown.size < 24 && !s.loading) viewModel.loadMore() }
                // The title under the cursor fills the screen behind the glass panels, on the browse page and on a wall alike.
                var browseHero by remember { mutableStateOf<MediaItem?>(null) }
                val art = when { s.special -> null; s.browsing -> browseHero; else -> hero }
                Crossfade(art?.backdropUrl ?: art?.posterUrl, animationSpec = MagMotion.slow(), label = "backdrop", modifier = Modifier.fillMaxWidth().fillMaxHeight(0.74f)) { url ->
                    if (url != null) Box(Modifier.fillMaxSize()) {
                        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to MagColors.Night.copy(alpha = 0.9f), 0.34f to MagColors.Night.copy(alpha = 0.72f), 0.72f to MagColors.Night.copy(alpha = 0.12f), 1f to Color.Transparent)))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to MagColors.Night)))
                    }
                }
                Row(Modifier.fillMaxSize().padding(start = Spacing.ContentStart, end = 0.dp)) {
                    // Groups on a glass panel (the player's glass), the open one a tonal pill; the focused one lifts into a white pill.
                    Column(
                        Modifier.width(220.dp).fillMaxHeight().padding(top = 14.dp, bottom = 14.dp)
                            .background(LibraryGlass, LibraryGlassShape).border(1.dp, MagColors.Line, LibraryGlassShape)
                            .padding(horizontal = 6.dp),
                    ) {
                        Tag(kind.label, Modifier.padding(start = 14.dp, top = 16.dp, bottom = 4.dp))
                        Text(sources.joinToString(com.magstrem.core.model.MetaLine.GAP) { it.name }, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, bottom = 22.dp))
                        LazyColumn(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp), contentPadding = PaddingValues(bottom = 24.dp, end = 6.dp)) {
                            // This tab's own home (hero and shelves); Movies and TV Shows are separate tabs on the rail.
                            item(key = "search") { Pick("Search", if (kind == LibraryKind.SERIES) "Find a show" else "Find a film", s.showSearch) { viewModel.showSearch() } }
                            item(key = "browse") { Pick("Browse", "Every source", s.browsing) { viewModel.setBrowse(true) } }
                            item(key = "sources") { Tag("Sources", Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp)) }
                            items(sources, key = { "s${it.id}" }) { src ->
                                Pick(src.name, src.type.label + (src.lastError?.let { "\u2003offline" } ?: ""), src.id == s.sourceId && !s.special && !s.browsing) { viewModel.setBrowse(false); viewModel.selectSource(src.id) }
                            }
                            if (s.kindLibraries.isNotEmpty()) item(key = "libs") { Tag(if (s.kind == LibraryKind.SERIES) "Series collections" else "Movie collections", Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp)) }
                            items(s.kindLibraries, key = { "l${it.id}" }) { lib -> Pick(lib.name, null, lib.id == s.libraryId && !s.special && !s.browsing) { viewModel.setBrowse(false); viewModel.selectLibrary(lib.id) } }
                            if (!s.special && !s.browsing) {
                                item(key = "show") { Tag("Show", Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp)) }
                                items(LibraryFilter.entries.toList(), key = { "f${it.name}" }) { f -> Pick(f.label, null, f == s.filter) { viewModel.setFilter(f) } }
                            }
                            item(key = "yours") { Tag("Yours", Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp)) }
                            item(key = "history") { Pick("History", "What you watched", s.showHistory) { viewModel.showHistory() } }
                            item(key = "calendar") { Pick("Calendar", "Upcoming episodes", s.showCalendar) { viewModel.showCalendar() } }
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    if (s.browsing) Box(Modifier.weight(1f).fillMaxHeight().padding(end = 24.dp, top = 18.dp)) {
                        VodBrowse(kind, onOpen = onOpen, onPlay = onPlay, onManageSources = onAddSource, onAddTmdbKey = onAddTmdbKey, onHero = { browseHero = it }, artBehind = true)
                    } else Column(Modifier.weight(1f)) {
                        if (!s.special) {
                            Box(Modifier.fillMaxWidth().height(192.dp).padding(top = 22.dp, end = 60.dp)) {
                                Crossfade(hero, animationSpec = MagMotion.quick(), label = "hero") { m -> if (m != null) TitleHeader(m) }
                            }
                        }
                        if (s.folders.isNotEmpty()) Text(s.folders.joinToString(" › ") { it.title }, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
                        else if (!s.special) s.libraries.firstOrNull { it.id == s.libraryId }?.let {
                            SectionTitle(if (s.filter == LibraryFilter.ALL) it.name else "${it.name}\u2003${s.filter.label}", Modifier.padding(start = 2.dp))
                        }
                        when {
                            s.showSearch -> SearchPane(s, viewModel::setQuery, onOpen)
                            s.showCalendar -> Box(Modifier.padding(top = 24.dp, end = 24.dp)) { Calendar(s.calendar, onOpen) }
                            s.showHistory -> Box(Modifier.padding(top = 24.dp, end = 24.dp)) { History(s.history, onOpen) }
                            s.error != null && s.items.isEmpty() -> StateMessage("Source unavailable", s.error)
                            !s.loading && s.libraries.isNotEmpty() && s.kindLibraries.isEmpty() -> StateMessage(
                                "No ${s.kind.noun} here",
                                "${sources.firstOrNull { it.id == s.sourceId }?.name ?: "This source"} has no ${s.kind.noun}. Pick another source on the left.",
                            )
                            (s.loading || (s.filter != LibraryFilter.ALL && s.nextOffset != null)) && shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
                            shown.isEmpty() -> StateMessage(if (s.filter == LibraryFilter.ALL) "Empty" else s.filter.label, s.filter.empty)
                            else -> PosterWall(shown, restoreKey = viewModel.lastOpened, restore = wallRestore, onNearEnd = viewModel::loadMore, onFocused = { focusedItem.value = it }) { item ->
                                if (item.type == MediaType.FOLDER) viewModel.openFolder(item) else { viewModel.lastOpened = item.key.encode(); onOpen(item) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One wall row: a 118 dp poster (2:3), its two-line title and the year, with a little air. */
private val WallRowHeight = 118.dp * 1.5f + 80.dp

/**
 * A poster wall on a glass panel. The focused row rides at the top of the wall, so the titles under its posters are
 * never cut off and the row before leaves no stray captions; the next row's posters show below it.
 */
@Composable
private fun PosterWall(
    items: List<MediaItem>,
    restoreKey: String? = null,
    restore: androidx.compose.ui.focus.FocusRequester? = null,
    onNearEnd: () -> Unit = {},
    onFocused: (MediaItem) -> Unit = {},
    onClick: (MediaItem) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().padding(top = 6.dp, end = Spacing.SafeHorizontal, bottom = 10.dp)
            .background(LibraryGlass, LibraryGlassShape).border(1.dp, MagColors.Line, LibraryGlassShape),
    ) {
        // Room under the last row so it, too, can ride at the top: without it a short wall cannot scroll that far,
        // and the row before is left cut to a sliver of poster above its captions.
        val tail = (maxHeight - WallRowHeight).coerceAtLeast(30.dp)
        com.magstrem.core.designsystem.ProvideTvScroll(remember { com.magstrem.core.designsystem.TvScroll.anchored(0f) }) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(118.dp),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = tail),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(items, key = { _, it -> it.key.encode() }, contentType = { _, _ -> "poster" }) { index, item ->
                    if (index >= items.size - 12) LaunchedEffect(items.size) { onNearEnd() }
                    com.magstrem.core.designsystem.ComposedPoster(
                        title = item.title,
                        imageUrl = item.posterUrl,
                        art = item.posterRef(),
                        badges = item.quality?.badges.orEmpty().take(1),
                        rating = item.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                        subtitle = listOfNotNull(when (item.type) { MediaType.FOLDER -> "Folder"; MediaType.SERIES -> "Series"; else -> item.year?.toString() }, "Watched".takeIf { item.progress?.completed == true }).metaLine(),
                        progress = item.progress?.takeIf { !it.completed }?.fraction,
                        width = 118.dp,
                        onClick = { onClick(item) },
                        modifier = (if (restore != null && item.key.encode() == restoreKey) Modifier.focusRequester(restore) else Modifier)
                            .onFocusChanged { if (it.hasFocus) onFocused(item) },
                    )
                }
            }
        }
    }
}

/** Search in this tab: a field (OK opens the keyboard), what is happening, and the titles found as a wall. */
@Composable
private fun SearchPane(s: LibraryUiState, onQuery: (String) -> Unit, onOpen: (MediaItem) -> Unit) {
    val field = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { field.requestWhenReady() }
    Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
        Text(
            if (s.kind == LibraryKind.SERIES) "Search TV shows" else "Search movies",
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp, lineHeight = 34.sp), color = MagColors.Text,
        )
        com.magstrem.core.designsystem.TvTextField(
            s.query, onQuery, "Title", Modifier.width(520.dp).padding(top = 12.dp).focusRequester(field),
            placeholder = if (s.kind == LibraryKind.SERIES) "A show's name" else "A film's name",
            imeAction = androidx.compose.ui.text.input.ImeAction.Search,
        )
        val text = s.query.trim()
        val results = s.results
        Text(
            when {
                text.length < 2 -> "Type at least two letters; every source is searched."
                s.searching || results == null -> "Searching…"
                results.isEmpty() -> "Nothing found for \u201c$text\u201d."
                else -> "${results.size} found for \u201c$text\u201d"
            },
            style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
        )
        if (!results.isNullOrEmpty()) PosterWall(results, onClick = onOpen)
    }
}

/** What the focused title is: name, rating, year, length, genres and the start of the plot. */
@Composable
private fun TitleHeader(m: MediaItem) {
    Column(Modifier.widthIn(max = 640.dp)) {
        Text(
            listOfNotNull(m.title, m.year?.takeIf { y -> !m.title.contains(y.toString()) }?.let { "($it)" }).joinToString(" "), style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
            color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        MetaChips(m, Modifier.padding(top = 10.dp))
        m.overview?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, lineHeight = 19.sp), color = MagColors.TextOnArt, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * What this profile watched on demand, most recent first: finished titles and those still in progress. Kept
 * on this TV (and on the media server where it tracks progress); nothing is listed while Private viewing is on.
 */
@Composable
private fun History(entries: List<com.magstrem.core.model.ResumeEntry>?, onOpen: (MediaItem) -> Unit) {
    when {
        entries == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
        entries.isEmpty() -> StateMessage("Nothing watched yet", "Films and episodes you start appear here, most recent first.")
        else -> {
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val day = androidx.compose.runtime.remember(locale) { java.text.SimpleDateFormat("EEEE d MMMM", locale) }
            val groups = entries.groupBy { day.format(java.util.Date(it.progress.updatedAt)) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(12.dp)) {
                groups.forEach { (label, list) ->
                    item(key = "d$label") { Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp)) }
                    items(list, key = { "h" + it.key.encode() }) { e ->
                        val episode = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber}\u2003${e.title}" else e.title
                        Pick(
                            listOfNotNull(e.seriesTitle, episode).metaLine(),
                            if (e.progress.completed) "Watched" else "${(e.progress.fraction * 100).toInt()}% watched",
                            selected = false,
                        ) { onOpen(MediaItem(e.key, e.type, e.title, posterUrl = e.posterUrl, backdropUrl = e.backdropUrl, seriesTitle = e.seriesTitle, seasonNumber = e.seasonNumber, episodeNumber = e.episodeNumber)) }
                    }
                }
            }
        }
    }
}

/** Upcoming episodes grouped by day (Jellyfin/Emby "Upcoming"; other sources do not publish air dates). */
@Composable
private fun Calendar(items: List<MediaItem>?, onOpen: (MediaItem) -> Unit) {
    when {
        items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
        items.isEmpty() -> StateMessage("Nothing scheduled", "Upcoming episodes appear here for series in your Jellyfin or Emby library when the server has air dates for them.")
        else -> {
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val day = androidx.compose.runtime.remember(locale) { java.text.SimpleDateFormat("EEEE d MMMM", locale) }
            val time = androidx.compose.runtime.remember(locale) { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale) }
            val groups = items.groupBy { day.format(java.util.Date(it.premiereAt!!)) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(12.dp)) {
                groups.forEach { (label, list) ->
                    item(key = "d$label") { Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp)) }
                    items(list, key = { "u" + it.key.encode() }) { ep ->
                        Pick(
                            listOfNotNull(ep.seriesTitle, ep.displayTitle).metaLine(),
                            time.format(java.util.Date(ep.premiereAt!!)),
                            selected = false,
                        ) { ep.seriesKey?.let { k -> onOpen(MediaItem(k, MediaType.SERIES, ep.seriesTitle ?: ep.title)) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Pick(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    // Glass style: the chosen entry is a tonal pill in the accent; the focused one is the usual white pill.
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f, shape = RoundedCornerShape(6.dp), border = null,
        container = if (selected) MagColors.Sky.copy(alpha = 0.18f) else Color.Transparent, interactionSource = source,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (subtitle != null) 7.dp else 9.dp)) {
            Text(
                title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = when { focused -> MagColors.FocusText; selected -> MagColors.Sky; else -> MagColors.TextPrimary }, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = if (focused) MagColors.FocusText.copy(alpha = 0.7f) else MagColors.TextSecondary, maxLines = 1)
        }
    }
}

/** The glass panels of the Movies and TV Shows tabs (the player's glass), a little lighter so the artwork reads through. */
private val LibraryGlassShape = RoundedCornerShape(6.dp)
private val LibraryGlass get() = MagColors.Glass.copy(alpha = 0.78f)

/** How long typing pauses before a search goes out. */
private const val SEARCH_SETTLE_MS = 350L

/** How long the cursor rests on a title before the header and backdrop change to it. */
private const val HERO_SETTLE_MS = 130L
