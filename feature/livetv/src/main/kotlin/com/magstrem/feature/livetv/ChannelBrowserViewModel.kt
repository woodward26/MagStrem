package com.magstrem.feature.livetv

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProbeProgress
import com.magstrem.core.data.StreamProbe
import kotlinx.coroutines.Job
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@androidx.compose.runtime.Immutable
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
    val channels: List<LogicalChannel> = emptyList(),
    val nowPlaying: Map<String, EpgProgramme> = emptyMap(),
    /** Channel whose action menu is open. */
    val menuFor: LogicalChannel? = null,
    /** Non-null while a stream check runs (or briefly after it finishes). */
    val probe: ProbeProgress? = null,
    /** Channel under the cursor: shown in the header and played behind the interface. */
    val focused: LogicalChannel? = null,
    /** Its current programme (full details) followed by what comes next. */
    val schedule: List<EpgProgramme> = emptyList(),
    val previewChannelId: Long? = null,
)

@HiltViewModel
class ChannelBrowserViewModel @Inject constructor(
    savedState: SavedStateHandle,
    playlistRepository: PlaylistRepository,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val settings: SettingsRepository,
    private val streamProbe: StreamProbe,
    private val playerFactory: com.magstrem.core.player.LivePlayerFactory,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
) : ViewModel() {
    private val focused = MutableStateFlow<LogicalChannel?>(null)
    private val schedule = MutableStateFlow<List<EpgProgramme>>(emptyList())
    private val previewChannel = MutableStateFlow<Long?>(null)
    private val _preview = MutableStateFlow<com.magstrem.core.player.LivePlayerController?>(null)
    /** The focused channel, playing behind the interface (stopped before full-screen playback). */
    val preview: StateFlow<com.magstrem.core.player.LivePlayerController?> = _preview
    private var focusJob: Job? = null
    private var previewActive = false
    private val probe = MutableStateFlow<ProbeProgress?>(null)
    private var probeJob: Job? = null

    private val selectedPlaylist = MutableStateFlow(savedState.get<Long>("playlistId")?.takeIf { it >= 0 })
    private val filter = MutableStateFlow<CategoryFilter>(
        savedState.get<Long>("categoryId")?.takeIf { it >= 0 }?.let { CategoryFilter.Category(it) } ?: CategoryFilter.All,
    )
    private val nowPlaying = MutableStateFlow<Map<String, EpgProgramme>>(emptyMap())
    private val menu = MutableStateFlow<LogicalChannel?>(null)
    private val playlists = playlistRepository.observe()
    private val grouped = settings.settings.map { it.groupVariants to it.hideDeadChannels }.distinctUntilChanged()

    init {
        viewModelScope.launch {
            playlists.collect { list ->
                val current = selectedPlaylist.value
                if (current == null || list.none { it.id == current }) selectedPlaylist.value = list.firstOrNull()?.id
            }
        }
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

    private val channelList = combine(selectedPlaylist, filter, grouped) { id, f, g -> Triple(id, f, g) }.flatMapLatest { (id, f, g) ->
        when {
            id == null -> flowOf(emptyList())
            // Favourites are specific streams the user chose, in the user's order: never regrouped.
            f is CategoryFilter.Favorites -> channels.observeFavorites().map { list -> list.filter { it.playlistId == id }.map { LogicalChannel(it, listOf(it)) } }
            f is CategoryFilter.Category -> channels.observeLogical(id, f.id, g.first, g.second)
            else -> channels.observeLogical(id, null, g.first, g.second)
        }
    }

    val state: StateFlow<BrowserUiState> = combine(playlists, selectedPlaylist, categories, filter, channelList) { pl, sel, cats, f, ch ->
        BrowserUiState(false, pl, sel, cats, f, ch)
    }.combine(nowPlaying) { s, now -> s.copy(nowPlaying = now) }
        .combine(menu) { s, m -> s.copy(menuFor = m) }
        .combine(probe) { s, p -> s.copy(probe = p) }
        .combine(focused) { s, f -> s.copy(focused = f ?: s.channels.firstOrNull()) }
        .combine(schedule) { s, sc -> s.copy(schedule = sc) }
        .combine(previewChannel) { s, c -> s.copy(previewChannelId = c) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowserUiState())

    /** The cursor moved to [channel]: load its schedule now, tune it behind the interface after a pause. */
    fun focus(channel: LogicalChannel) {
        if (focused.value?.primary?.id == channel.primary.id && focusJob?.isActive == true) return
        focused.value = channel
        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            val c = channel.primary
            // Holding a direction moves the cursor every ~50 ms: read the guide once the cursor rests, not per row.
            delay(FOCUS_SETTLE_MS)
            schedule.value = runCatching { epg.upcoming(c.playlistId, c.remoteId, 6) }.getOrDefault(emptyList())
            if (!previewActive || c.id == previewChannel.value) return@launch
            delay(PREVIEW_DELAY_MS - FOCUS_SETTLE_MS)
            if (!settings.current().livePreviews) return@launch
            val request = runCatching { channels.playbackRequest(c.id) }.getOrNull() ?: return@launch
            val player = _preview.value ?: playerFactory.createPreview(settings.current().bufferProfile).also { _preview.value = it }
            player.play(request)
            previewChannel.value = c.id
        }
    }

    fun startPreview() { previewActive = true; state.value.focused?.let { focusJob?.cancel(); focus(it) } }

    fun stopPreview() {
        previewActive = false
        focusJob?.cancel()
        _preview.value?.release()
        _preview.value = null
        previewChannel.value = null
    }

    /** Before opening [channelId] full screen: hand over the picture behind the screen when it is that channel. */
    fun handOffPreview(channelId: Long) {
        val p = _preview.value
        if (p != null && previewChannel.value == channelId) {
            previewActive = false
            focusJob?.cancel()
            _preview.value = null
            previewChannel.value = null
            handoff.park(p)
        } else stopPreview()
    }

    override fun onCleared() { stopPreview() }

    fun selectPlaylist(id: Long) {
        selectedPlaylist.value = id
        filter.value = CategoryFilter.All
    }

    fun selectFilter(f: CategoryFilter) {
        filter.value = f
    }

    /** Checks every stream (all versions) in the current list, one at a time. */
    fun checkStreams() {
        if (probeJob?.isActive == true) return
        val ids = state.value.channels.flatMap { lc -> lc.variants.map { it.id } }
        if (ids.isEmpty()) return
        probe.value = ProbeProgress(0, ids.size, 0)
        probeJob = viewModelScope.launch {
            try {
                streamProbe.probeAll(ids) { probe.value = it }
                delay(5_000)
            } finally {
                probe.value = null
            }
        }
    }

    fun cancelProbe() {
        probeJob?.cancel()
    }

    fun openMenu(channel: LogicalChannel) { menu.value = channel }
    fun closeMenu() { menu.value = null }

    fun toggleFavorite(channel: Channel) = act { channels.toggleFavorite(channel) }
    fun hide(channel: Channel) = act { channels.setHidden(channel, true) }
    fun moveFavorite(channel: Channel, delta: Int) = viewModelScope.launch { channels.moveFavorite(channel, delta) }

    private companion object { const val PREVIEW_DELAY_MS = 900L; const val FOCUS_SETTLE_MS = 130L }

    private fun act(block: suspend () -> Unit) = viewModelScope.launch {
        block()
        menu.value = null
    }
}
