package com.magstrem.feature.livetv

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface CategoryFilter {
    data object All : CategoryFilter
    data object Favorites : CategoryFilter
    data class Category(val id: Long) : CategoryFilter
}

data class BrowserUiState(
    val loading: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    val playlistId: Long? = null,
    val categories: List<ChannelCategory> = emptyList(),
    val filter: CategoryFilter = CategoryFilter.All,
    val channels: List<Channel> = emptyList(),
    val nowPlaying: Map<String, EpgProgramme> = emptyMap(),
)

@HiltViewModel
class ChannelBrowserViewModel @Inject constructor(
    savedState: SavedStateHandle,
    playlistRepository: PlaylistRepository,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
) : ViewModel() {

    private val requestedPlaylist = savedState.get<Long>("playlistId")?.takeIf { it >= 0 }
    private val selectedPlaylist = MutableStateFlow(requestedPlaylist)
    private val filter = MutableStateFlow<CategoryFilter>(
        savedState.get<Long>("categoryId")?.takeIf { it >= 0 }?.let { CategoryFilter.Category(it) } ?: CategoryFilter.All,
    )
    private val nowPlaying = MutableStateFlow<Map<String, EpgProgramme>>(emptyMap())
    private val playlists = playlistRepository.observe()

    init {
        // Default to the first playlist once known.
        viewModelScope.launch {
            playlists.collect { list ->
                val current = selectedPlaylist.value
                if (current == null || list.none { it.id == current }) selectedPlaylist.value = list.firstOrNull()?.id
            }
        }
        // Refresh "now playing" titles every minute for the visible playlist.
        viewModelScope.launch {
            selectedPlaylist.filterNotNull().collectLatest { id ->
                while (true) {
                    nowPlaying.value = runCatching { epg.nowPlaying(id) }.getOrDefault(emptyMap())
                    delay(60_000)
                }
            }
        }
    }

    private val categories = selectedPlaylist.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else channels.observeCategories(id) }

    private val channelList = combine(selectedPlaylist, filter) { id, f -> id to f }.flatMapLatest { (id, f) ->
        when {
            id == null -> flowOf(emptyList())
            f is CategoryFilter.Favorites -> channels.observeFavorites().map { list -> list.filter { it.playlistId == id } }
            f is CategoryFilter.Category -> channels.observeChannels(id, f.id)
            else -> channels.observeChannels(id, null)
        }
    }

    val state: StateFlow<BrowserUiState> = combine(playlists, selectedPlaylist, categories, filter, channelList) { pl, sel, cats, f, ch ->
        BrowserUiState(false, pl, sel, cats, f, ch)
    }.combine(nowPlaying) { s, now -> s.copy(nowPlaying = now) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowserUiState())

    fun selectPlaylist(id: Long) {
        selectedPlaylist.value = id
        filter.value = CategoryFilter.All
    }

    fun selectFilter(f: CategoryFilter) {
        filter.value = f
    }

    fun toggleFavorite(channel: Channel) {
        viewModelScope.launch { channels.toggleFavorite(channel) }
    }
}
