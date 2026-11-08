package com.magstrem.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.AppSettings
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.EpgSource
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val playlists: List<Playlist> = emptyList(),
    val epgSources: List<EpgSource> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val refreshing: Boolean = false,
    val suggestionCount: Int = 0,
    /** Item awaiting a second press to confirm deletion ("p:<id>" or "e:<id>"). */
    val pendingDelete: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val settingsRepo: SettingsRepository,
    private val scheduler: RefreshScheduler,
) : ViewModel() {
    private val pendingDelete = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        playlists.observe(), epg.observeSources(), settingsRepo.settings, scheduler.isRefreshing,
        epg.observeSuggestions().map { it.size },
    ) { pl, src, s, refreshing, suggestions -> SettingsUiState(pl, src, s, refreshing, suggestions) }
        .combine(pendingDelete) { s, pending -> s.copy(pendingDelete = pending) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun refreshPlaylist(id: Long) = scheduler.refreshNow(id)
    fun refreshAll() = scheduler.refreshNow(null)
    fun refreshEpg() = scheduler.refreshEpgNow()

    /** Deletion is irreversible: first press arms, second press on the same item deletes. */
    fun deletePlaylist(id: Long) = confirmThen("p:$id") { playlists.delete(id) }
    fun deleteEpgSource(id: Long) = confirmThen("e:$id") { epg.deleteSource(id) }

    private fun confirmThen(key: String, action: suspend () -> Unit) {
        if (pendingDelete.value == key) {
            pendingDelete.value = null
            viewModelScope.launch { action() }
        } else pendingDelete.value = key
    }

    fun cycleBufferProfile() = viewModelScope.launch {
        val next = BufferProfile.entries[(state.value.settings.bufferProfile.ordinal + 1) % BufferProfile.entries.size]
        settingsRepo.setBufferProfile(next)
    }

    fun cycleNumericTimeout() = viewModelScope.launch {
        val options = listOf(1_000L, 1_500L, 2_000L, 3_000L)
        val i = options.indexOf(state.value.settings.numericEntryTimeoutMs)
        settingsRepo.setNumericTimeout(options[(i + 1) % options.size])
    }

    fun cycleEpgDays() = viewModelScope.launch {
        val options = listOf(1, 3, 5, 7)
        val i = options.indexOf(state.value.settings.epgDaysAhead)
        settingsRepo.setEpgDays(options[(i + 1) % options.size])
    }

    fun cycleEpgShift() = viewModelScope.launch {
        val current = state.value.settings.epgTimeShiftMinutes
        settingsRepo.setEpgShift(if (current >= 180) -180 else current + 30)
    }

    fun toggleStreamInfo() = viewModelScope.launch { settingsRepo.setShowStreamInfo(!state.value.settings.showStreamInfo) }
    fun cycleTimeshift() = viewModelScope.launch {
        val options = listOf(0, 15, 30, 60, 120)
        val i = options.indexOf(state.value.settings.timeshiftMinutes)
        settingsRepo.setTimeshiftMinutes(options[(i + 1) % options.size])
    }

    fun toggleGroupVariants() = viewModelScope.launch { settingsRepo.setGroupVariants(!state.value.settings.groupVariants) }
    fun toggleAutoFailover() = viewModelScope.launch { settingsRepo.setAutoFailover(!state.value.settings.autoFailover) }
    fun toggleAutoPlay() = viewModelScope.launch { settingsRepo.setAutoPlayLast(!state.value.settings.autoPlayLastChannel) }
}
