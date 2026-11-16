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
    /** What the guide refresh is doing now ("Reading … 40,000 programmes"), null when idle. */
    val epgStatus: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val settingsRepo: SettingsRepository,
    private val scheduler: RefreshScheduler,
    private val watchHistory: com.magstrem.core.data.WatchHistoryRepository,
) : ViewModel() {
    private val _historyCleared = MutableStateFlow(false)
    val historyCleared: StateFlow<Boolean> = _historyCleared

    fun clearHistory() = viewModelScope.launch { watchHistory.clear(); _historyCleared.value = true }
    private val pendingDelete = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        playlists.observe(), epg.observeSourcesWithStats(), settingsRepo.settings, scheduler.isRefreshing,
        epg.observeSuggestions().map { it.size },
    ) { pl, src, s, refreshing, suggestions -> SettingsUiState(pl, src, s, refreshing, suggestions) }
        .combine(pendingDelete) { s, pending -> s.copy(pendingDelete = pending) }
        .combine(scheduler.epgStatus) { s, status -> s.copy(epgStatus = status) }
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

    fun cycleChannelListOk() = viewModelScope.launch {
        val all = com.magstrem.core.model.ChannelListOk.entries
        settingsRepo.setChannelListOk(all[(state.value.settings.channelListOk.ordinal + 1) % all.size])
    }

    fun cycleGroupsLeft() = viewModelScope.launch {
        val all = com.magstrem.core.model.GroupsLeft.entries
        settingsRepo.setGroupsLeft(all[(state.value.settings.groupsLeft.ordinal + 1) % all.size])
    }

    fun cycleFrameRateMode() = viewModelScope.launch {
        val all = com.magstrem.core.model.FrameRateMode.entries
        settingsRepo.setFrameRateMode(all[(state.value.settings.frameRateMode.ordinal + 1) % all.size])
    }

    fun cycleVodEngine() = viewModelScope.launch {
        settingsRepo.setVodEngine(next(com.magstrem.core.model.VodEngine.entries, state.value.settings.vodEngine))
    }
    fun cycleMpvPicture() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(picture = next(com.magstrem.core.model.MpvPicture.entries, m.picture)))
    }
    fun toggleMpvDeband() = viewModelScope.launch { state.value.settings.mpv.let { settingsRepo.setMpvSettings(it.copy(deband = !it.deband)) } }
    fun cycleMpvScaling() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(scaling = next(com.magstrem.core.model.MpvScaling.entries, m.scaling)))
    }

    private fun <E : Enum<E>> next(values: List<E>, current: E) = values[(current.ordinal + 1) % values.size]

    fun cycleSubtitleSize() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(size = next(com.magstrem.core.model.SubtitleSize.entries, st.size)))
    }

    fun cycleSubtitleBackground() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(background = next(com.magstrem.core.model.SubtitleBackground.entries, st.background)))
    }

    fun cycleSubtitleColor() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(color = next(com.magstrem.core.model.SubtitleColor.entries, st.color)))
    }

    fun cycleSubtitlePosition() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        val steps = listOf(2, 8, 14, 20)
        settingsRepo.setSubtitleStyle(st.copy(bottomPaddingPercent = steps.firstOrNull { it > st.bottomPaddingPercent } ?: steps.first()))
    }

    fun toggleVodDiskCache() = viewModelScope.launch { settingsRepo.setVodDiskCache(!state.value.settings.vodDiskCache) }
    fun toggleLivePreviews() = viewModelScope.launch { settingsRepo.setLivePreviews(!state.value.settings.livePreviews) }
    fun togglePictureInPicture() = viewModelScope.launch { settingsRepo.setPictureInPicture(!state.value.settings.pictureInPicture) }
    fun cyclePictureMode() = viewModelScope.launch { settingsRepo.setPictureMode(state.value.settings.pictureMode.next()) }
    fun resetAudioDelay() = viewModelScope.launch { settingsRepo.setAudioDelayMs(0) }
    fun setAudioLanguage(code: String?) = viewModelScope.launch { settingsRepo.setPreferredAudioLanguage(code) }
    fun setSubtitleLanguage(code: String?) = viewModelScope.launch { settingsRepo.setPreferredSubtitleLanguage(code) }
    fun toggleHideScores() = viewModelScope.launch { settingsRepo.setHideScores(!state.value.settings.hideScores) }
    fun togglePassthrough(format: com.magstrem.core.model.PassthroughFormat) = viewModelScope.launch {
        val off = state.value.settings.passthroughOff
        settingsRepo.setPassthroughOff(if (format in off) off - format else off + format)
    }
    fun togglePosterDepth() = viewModelScope.launch { settingsRepo.setPosterDepth(!state.value.settings.posterDepth) }
    fun togglePrivateViewing() = viewModelScope.launch { settingsRepo.setPrivateViewing(!state.value.settings.privateViewing) }

    fun toggleGroupVariants() = viewModelScope.launch { settingsRepo.setGroupVariants(!state.value.settings.groupVariants) }
    fun toggleAutoFailover() = viewModelScope.launch { settingsRepo.setAutoFailover(!state.value.settings.autoFailover) }
    fun toggleAutoPlay() = viewModelScope.launch { settingsRepo.setAutoPlayLast(!state.value.settings.autoPlayLastChannel) }
}
