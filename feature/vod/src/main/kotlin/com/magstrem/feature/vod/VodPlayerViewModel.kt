package com.magstrem.feature.vod

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.TrackOption
import com.magstrem.data.mediaservers.PlaybackState
import dagger.hilt.android.lifecycle.HiltViewModel
import com.magstrem.core.common.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VodUiState(
    val item: MediaItem? = null,
    val error: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val next: MediaItem? = null,
    /** Seconds left before the next episode starts automatically; null when not counting down. */
    val nextCountdown: Int? = null,
)

/**
 * On-demand playback with progress persistence: position is saved locally every 10 s, on pause and on
 * exit, and reported to the item's server (Jellyfin/Emby/Plex). Episodes roll into the next episode.
 */
@HiltViewModel
class VodPlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val progress: ProgressRepository,
    private val settings: SettingsRepository,
    private val factory: LivePlayerFactory,
    private val gate: PlaybackGate,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {
    private val _controller = MutableStateFlow<LivePlayerController?>(null)
    val controller: StateFlow<LivePlayerController?> = _controller.asStateFlow()
    val playerState: StateFlow<PlayerState> = _controller.flatMapLatest { it?.state ?: flowOf(PlayerState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerState())

    private val _ui = MutableStateFlow(VodUiState())
    val ui: StateFlow<VodUiState> = _ui.asStateFlow()
    private var started = false

    init {
        gate.acquire()
        val key = savedState.get<String>("key")?.let(MediaKey::decode)
        val fromStart = savedState.get<Boolean>("fromStart") ?: false
        viewModelScope.launch {
            _controller.value = factory.create(viewModelScope, settings.current().bufferProfile)
            if (key == null) { _ui.update { it.copy(error = "Unknown item") }; return@launch }
            runCatching { library.item(key) }.onSuccess { play(it, fromStart) }.onFailure { e -> _ui.update { it.copy(error = e.message ?: "Cannot open this item") } }
        }
        viewModelScope.launch {
            while (true) {
                delay(1_000)
                val c = _controller.value ?: continue
                _ui.update { it.copy(positionMs = c.positionMs, durationMs = c.durationMs) }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(10_000)
                if (_controller.value?.isPlaying == true) save(PlaybackState.PROGRESS)
            }
        }
        viewModelScope.launch {
            playerState.distinctUntilChangedBy { it.phase }.collect { s ->
                when (s.phase) {
                    PlaybackPhase.PLAYING -> if (!started) { started = true; save(PlaybackState.STARTED) }
                    PlaybackPhase.PAUSED -> save(PlaybackState.PAUSED)
                    PlaybackPhase.ENDED -> onEnded()
                    else -> Unit
                }
            }
        }
    }

    private suspend fun play(item: MediaItem, fromStart: Boolean) {
        started = false
        _ui.update { VodUiState(item = item) }
        val request = runCatching { library.playback(item, fromStart) }.getOrElse { e ->
            _ui.update { it.copy(error = e.message ?: "Cannot open this item") }
            return
        }
        _controller.value?.play(request)
        if (item.type == MediaType.EPISODE) viewModelScope.launch { _ui.update { it.copy(next = nextEpisode(item)) } }
    }

    private suspend fun nextEpisode(item: MediaItem): MediaItem? {
        val season = item.parentKey?.let { MediaItem(it, MediaType.SEASON, "", seriesKey = item.seriesKey) } ?: return null
        val episodes = runCatching { library.children(season) }.getOrDefault(emptyList()).sortedBy { it.episodeNumber ?: 0 }
        val i = episodes.indexOfFirst { it.key == item.key }
        return episodes.getOrNull(i + 1)
    }

    private fun onEnded() {
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        val next = _ui.value.next ?: return
        viewModelScope.launch {
            for (s in 10 downTo 1) {
                _ui.update { it.copy(nextCountdown = s) }
                delay(1_000)
                if (_ui.value.nextCountdown == null) return@launch // cancelled by the user
            }
            playNext()
        }
    }

    fun playNext() {
        val next = _ui.value.next ?: return
        _ui.update { it.copy(nextCountdown = null) }
        viewModelScope.launch { play(next, fromStart = false) }
    }

    fun cancelAutoplay() = _ui.update { it.copy(nextCountdown = null) }

    private suspend fun save(state: PlaybackState) {
        val item = _ui.value.item ?: return
        val c = _controller.value ?: return
        val position = c.positionMs
        if (position <= 0 && state != PlaybackState.STOPPED) return
        runCatching { progress.save(item, position, c.durationMs ?: item.runtimeMs, state) }
    }

    fun togglePause() = _controller.value?.togglePause()
    fun seekBy(ms: Long) = _controller.value?.seekBy(ms)
    fun seekTo(ms: Long) = _controller.value?.seekTo(ms)
    fun restart() = _controller.value?.seekTo(0)
    fun selectAudio(o: TrackOption) = _controller.value?.selectAudio(o)
    fun selectSubtitle(o: TrackOption?) = _controller.value?.selectSubtitle(o)

    fun onStart() = _controller.value?.resumePlayback()
    fun onStop() {
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        _controller.value?.suspendPlayback()
    }

    override fun onCleared() {
        val item = _ui.value.item
        val c = _controller.value
        if (item != null && c != null) {
            val pos = c.positionMs
            val dur = c.durationMs ?: item.runtimeMs
            // viewModelScope is already cancelled here: persist on the application scope.
            appScope.launch { runCatching { progress.save(item, pos, dur, PlaybackState.STOPPED) } }
        }
        gate.release()
        c?.release()
        _controller.value = null
    }
}
