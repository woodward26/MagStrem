package com.magstrem.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class HomeUiState(
    val loading: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    val recent: List<Channel> = emptyList(),
    val favorites: List<Channel> = emptyList(),
    val categories: List<ChannelCategory> = emptyList(),
    val refreshing: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    playlists: PlaylistRepository,
    channels: ChannelRepository,
    scheduler: RefreshScheduler,
) : ViewModel() {
    private val playlistFlow = playlists.observe()
    private val categories = playlistFlow.map { it.firstOrNull()?.id }.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else channels.observeCategories(id)
    }

    val state: StateFlow<HomeUiState> = combine(
        playlistFlow, channels.observeRecent(15), channels.observeFavorites(), categories, scheduler.isRefreshing,
    ) { pl, recent, fav, cats, refreshing -> HomeUiState(false, pl, recent, fav, cats, refreshing) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())
}
