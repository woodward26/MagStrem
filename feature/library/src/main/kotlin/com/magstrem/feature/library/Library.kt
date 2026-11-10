package com.magstrem.feature.library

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
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data object LibraryRoute

fun NavGraphBuilder.libraryScreen(onOpen: (MediaItem) -> Unit, onAddSource: () -> Unit) {
    composable<LibraryRoute> { LibraryScreen(onOpen, onAddSource) }
}

data class LibraryUiState(
    val sources: List<MediaSourceInfo>? = null,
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
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val sources: MediaSourceRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching { sources.ensureXtreamSources() }
            sources.observe().collect { list ->
                _state.update { it.copy(sources = list) }
                if (_state.value.sourceId == null || list.none { it.id == _state.value.sourceId }) list.firstOrNull()?.let { selectSource(it.id) }
            }
        }
    }

    fun showCalendar() {
        _state.update { it.copy(showCalendar = true, sourceId = null, libraryId = null) }
        viewModelScope.launch {
            val list = runCatching { library.upcoming() }.getOrDefault(emptyList())
            _state.update { it.copy(calendar = list) }
        }
    }

    fun selectSource(id: Long) {
        _state.update { LibraryUiState(sources = it.sources, sourceId = id, loading = true, calendar = it.calendar) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runCatching { library.libraries(id) }
                .onSuccess { libs -> _state.update { it.copy(libraries = libs, loading = false) }; libs.firstOrNull()?.let { selectLibrary(it.id) } }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Source unavailable") } }
        }
    }

    fun selectLibrary(libraryId: String) {
        val sid = _state.value.sourceId ?: return
        _state.update { it.copy(libraryId = libraryId, folders = emptyList(), items = emptyList(), nextOffset = null, loading = true, error = null) }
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
fun LibraryScreen(onOpen: (MediaItem) -> Unit, onAddSource: () -> Unit, viewModel: LibraryViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = s.folders.isNotEmpty()) { viewModel.upFolder() }
    AmbientBackground {
        val sources = s.sources
        when {
            sources == null -> LoadingSpinner(Modifier.align(Alignment.Center))
            sources.isEmpty() -> StateMessage(
                "No media sources", "Connect Jellyfin, Emby, Plex or a network share, or add an Xtream Codes playlist for its movies and series.",
                Modifier.align(Alignment.Center), actionLabel = "Add media server", onAction = onAddSource,
            )
            else -> Column(Modifier.fillMaxSize().padding(start = 35.dp, top = 19.dp, end = 24.dp)) {
                com.magstrem.core.designsystem.ScreenHeader("On", accent = "demand", kicker = sources.joinToString(" · ") { it.name })
                Row(Modifier.fillMaxSize().padding(top = 10.dp)) {
                LazyColumn(Modifier.width(200.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp), contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp)) {
                    item(key = "calendar") { Pick("Calendar", "Upcoming episodes", s.showCalendar) { viewModel.showCalendar() } }
                    items(sources, key = { "s${it.id}" }) { src ->
                        Pick("${src.name}", src.type.label + (src.lastError?.let { " · offline" } ?: ""), src.id == s.sourceId) { viewModel.selectSource(src.id) }
                    }
                    item { Spacer(Modifier.padding(6.dp)) }
                    items(s.libraries, key = { "l${it.id}" }) { lib -> Pick(lib.name, null, lib.id == s.libraryId) { viewModel.selectLibrary(lib.id) } }
                }
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    if (s.folders.isNotEmpty()) Text(s.folders.joinToString(" › ") { it.title }, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 12.dp))
                    when {
                        s.showCalendar -> Calendar(s.calendar, onOpen)
                        s.error != null && s.items.isEmpty() -> StateMessage("Source unavailable", s.error)
                        s.loading && s.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner() }
                        s.items.isEmpty() -> StateMessage("Empty", "Nothing playable here.")
                        else -> LazyVerticalGrid(
                            columns = GridCells.Adaptive(104.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(s.items, key = { _, it -> it.key.encode() }) { index, item ->
                                if (index >= s.items.size - 12) LaunchedEffect(s.items.size) { viewModel.loadMore() }
                                com.magstrem.core.designsystem.ComposedPoster(
                                    title = item.title,
                                    imageUrl = item.posterUrl,
                                    badges = item.quality?.badges.orEmpty().take(1),
                                    rating = item.serverRating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                                    subtitle = listOfNotNull(when (item.type) { MediaType.FOLDER -> "Folder"; MediaType.SERIES -> "Series"; else -> item.year?.toString() }, "Watched".takeIf { item.progress?.completed == true }).joinToString(" · "),
                                    progress = item.progress?.takeIf { !it.completed }?.fraction,
                                    onClick = { if (item.type == MediaType.FOLDER) viewModel.openFolder(item) else onOpen(item) },
                                )
                            }
                        }
                    }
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
                            listOfNotNull(ep.seriesTitle, ep.displayTitle).joinToString(" — "),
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
    MagFocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.03f) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (selected) LocalMagAccent.current.color else MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
        }
    }
}
