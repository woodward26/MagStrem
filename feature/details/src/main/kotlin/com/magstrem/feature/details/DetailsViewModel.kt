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
) {
    val visibleEpisodes: List<MediaItem> get() = com.magstrem.core.playback.EpisodeNavigator.apply(episodes, episodeQuery, episodeSort, unwatchedOnly)
}

@HiltViewModel
class DetailsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val metadata: MetadataRepository,
    private val progress: ProgressRepository,
) : ViewModel() {
    private val key = savedState.get<String>("key")?.let(MediaKey::decode)
    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    init { reload() }

    /** Called on (re)entry so progress from a playback session shows immediately. */
    fun reload() {
        val k = key ?: run { _state.update { it.copy(error = "Unknown item") }; return }
        viewModelScope.launch {
            val item = runCatching { library.item(k) }.getOrElse { e -> _state.update { it.copy(error = e.message ?: "Unavailable") }; return@launch }
            _state.update { it.copy(item = item, error = null) }
            launch {
                metadata.refreshKeyState()
                _state.update { it.copy(details = metadata.details(item)) }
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
