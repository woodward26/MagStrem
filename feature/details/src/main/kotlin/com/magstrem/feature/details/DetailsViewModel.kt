package com.magstrem.feature.details

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.model.MediaDetails
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DetailsUiState(
    val item: MediaItem? = null,
    val details: MediaDetails? = null,
    val seasons: List<MediaItem> = emptyList(),
    val season: MediaItem? = null,
    val episodes: List<MediaItem> = emptyList(),
    /** First episode not yet finished, for the series "Play" button. */
    val upNext: MediaItem? = null,
    /** Other titles from the same source, closest in genre first. */
    val related: List<MediaItem> = emptyList(),
    val error: String? = null,
    /** Episode navigator: search text, order and unwatched-only filter. */
    val episodeQuery: String = "",
    val episodeSort: com.magstrem.core.playback.EpisodeNavigator.Sort = com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST,
    val unwatchedOnly: Boolean = false,
    /** Every way to play the title (movies), best first; null while the first answers are awaited. */
    val sources: List<com.magstrem.core.data.media.VodSource>? = null,
    /** The episode whose sources the drawer shows, and those sources (null while loading). */
    val sourcesFor: MediaItem? = null,
    val drawerSources: List<com.magstrem.core.data.media.VodSource>? = null,
) {
    val visibleEpisodes: List<MediaItem> get() = com.magstrem.core.playback.EpisodeNavigator.apply(episodes, episodeQuery, episodeSort, unwatchedOnly)
}

@HiltViewModel
class DetailsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val metadata: MetadataRepository,
    private val progress: ProgressRepository,
    private val resolver: com.magstrem.core.data.media.SourceResolver,
) : ViewModel() {
    private val key = savedState.get<String>("key")?.let(MediaKey::decode)
    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    private var sourcesJob: kotlinx.coroutines.Job? = null
    private var drawerJob: kotlinx.coroutines.Job? = null

    init { reload() }

    /** Called on (re)entry so progress from a playback session shows immediately. */
    fun reload() {
        val k = key ?: run { _state.update { it.copy(error = "Unknown item") }; return }
        viewModelScope.launch {
            val item = runCatching { library.item(k) }.getOrElse { e -> _state.update { it.copy(error = e.message ?: "Unavailable") }; return@launch }
            _state.update { it.copy(item = item, error = null) }
            launch {
                metadata.refreshKeyState()
                val details = metadata.details(item)
                _state.update { it.copy(details = details) }
                // Movies list their sources beside the details. Add-ons find streams by IMDb id, which the metadata
                // provider may know when the source does not; resolving waits for it (or for its absence).
                if (item.type == MediaType.MOVIE && sourcesJob == null) sourcesJob = launch {
                    resolver.resolve(item, details?.item?.imdbId).collect { list -> _state.update { it.copy(sources = list) } }
                }
            }
            if (_state.value.related.isEmpty() && (item.type == MediaType.MOVIE || item.type == MediaType.SERIES)) launch {
                _state.update { it.copy(related = library.related(item)) }
            }
            if (item.type == MediaType.SERIES) {
                val seasons = runCatching { library.children(item) }.getOrDefault(emptyList()).sortedBy { it.seasonNumber ?: 0 }
                _state.update { it.copy(seasons = seasons) }
                val current = _state.value.season?.let { s -> seasons.firstOrNull { it.key == s.key } } ?: seasons.firstOrNull()
                current?.let { selectSeason(it) }
            }
        }
    }

    /** Opens the sources drawer for [item] (an episode, or the movie itself). */
    fun showSources(item: MediaItem) {
        drawerJob?.cancel()
        _state.update { it.copy(sourcesFor = item, drawerSources = if (item.key == it.item?.key) it.sources else null) }
        if (item.key == _state.value.item?.key && _state.value.sources != null) return
        drawerJob = viewModelScope.launch {
            val seriesImdb = _state.value.details?.item?.imdbId.takeIf { item.type == MediaType.EPISODE }
            resolver.resolve(item, seriesImdb).collect { list -> _state.update { st -> if (st.sourcesFor?.key == item.key) st.copy(drawerSources = list) else st } }
        }
    }

    fun hideSources() {
        drawerJob?.cancel()
        _state.update { it.copy(sourcesFor = null, drawerSources = null) }
    }

    fun setEpisodeQuery(q: String) = _state.update { it.copy(episodeQuery = q) }
    fun toggleEpisodeSort() = _state.update {
        it.copy(episodeSort = if (it.episodeSort == com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST) com.magstrem.core.playback.EpisodeNavigator.Sort.NEWEST else com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST)
    }
    fun toggleUnwatchedOnly() = _state.update { it.copy(unwatchedOnly = !it.unwatchedOnly) }

    fun selectSeason(season: MediaItem) {
        _state.update { it.copy(season = season, episodes = emptyList()) }
        viewModelScope.launch {
            val eps = runCatching { library.children(season) }.getOrDefault(emptyList()).sortedBy { it.episodeNumber ?: 0 }
            _state.update { st ->
                st.copy(episodes = eps, upNext = eps.firstOrNull { e -> e.progress?.let { !it.completed && it.positionMs > 0 } == true }
                    ?: eps.firstOrNull { it.progress?.completed != true } ?: eps.firstOrNull())
            }
        }
    }

    fun toggleWatched(item: MediaItem) = viewModelScope.launch {
        progress.markWatched(item, watched = item.progress?.completed != true)
        reload()
    }
}
