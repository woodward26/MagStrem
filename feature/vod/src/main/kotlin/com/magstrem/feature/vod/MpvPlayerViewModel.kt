package com.magstrem.feature.vod

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.model.frameRate
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.WatchHistoryRepository
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.MpvPicture
import com.magstrem.core.model.MpvScaling
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.PassthroughFormat
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.mpv.MpvConfig
import com.magstrem.core.mpv.MpvPlayer
import com.magstrem.core.mpv.MpvState
import com.magstrem.core.player.AudioOutputPolicy
import com.magstrem.core.player.AudioRoute
import com.magstrem.data.mediaservers.PlaybackState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

data class MpvUiState(
    val item: MediaItem? = null,
    /** Why nothing can play (the title could not be opened, or mpv cannot run on this TV). */
    val error: String? = null,
    /** mpv cannot play this one: the screen offers the standard player instead. */
    val offerStandard: Boolean = false,
    val notice: String? = null,
    val next: MediaItem? = null,
    val nextCountdown: Int? = null,
    val scrubTargetMs: Long? = null,
    /** What the file was made from ("WEB-DL"), when its name says so. */
    val release: String? = null,
    val settings: MpvSettings = MpvSettings(),
    val afr: com.magstrem.core.model.FrameRatePrefs = com.magstrem.core.model.FrameRatePrefs(),
)

/**
 * On-demand playback through mpv. Same bookkeeping as the standard player: resume, position saved every 10 s,
 * on pause and on leaving, reported to the item's server, the next episode offered at the end.
 */
@HiltViewModel
class MpvPlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val library: LibraryRepository,
    private val resolver: com.magstrem.core.data.media.SourceResolver,
    private val progress: ProgressRepository,
    private val settings: SettingsRepository,
    private val gate: PlaybackGate,
    private val audioPolicy: AudioOutputPolicy,
    private val watchHistory: WatchHistoryRepository,
    remoteCommands: com.magstrem.core.data.RemoteCommands,
    @param:ApplicationScope private val appScope: CoroutineScope,
    private val weTrakr: com.magstrem.core.data.wetrakr.WeTrakrRepository,
) : ViewModel() {
    /** WeTrakr scrobbling for the title playing (see the standard player). */
    private var scrobble: com.magstrem.core.data.wetrakr.WeTrakrRepository.ScrobbleSession? = null
    /** Remapped remote buttons pressed while this player is on screen. */
    val remoteActions = remoteCommands.actions
    private val _player = MutableStateFlow<MpvPlayer?>(null)
    val player: StateFlow<MpvPlayer?> = _player.asStateFlow()
    val state: StateFlow<MpvState> = _player.flatMapLatest { it?.state ?: flowOf(MpvState()) }.stateIn(viewModelScope, SharingStarted.Eagerly, MpvState())

    private val _ui = MutableStateFlow(MpvUiState())
    val ui: StateFlow<MpvUiState> = _ui.asStateFlow()

    private var started = false
    private var playedMs = 0L
    private var sessionStart = 0L

    private var pendingSource: String? = null

    init {
        gate.acquire()
        val key = savedState.get<String>("key")?.let(MediaKey::decode)
        val fromStart = savedState.get<Boolean>("fromStart") ?: false
        // A stream picked in the sources list plays instead of the item's own, for the first title only.
        pendingSource = savedState.get<String>("source")
        viewModelScope.launch {
            val s = settings.current()
            _ui.update { it.copy(settings = s.mpv, afr = s.frameRate(live = false)) }
            // Bluetooth headphones take decoded sound only; otherwise the formats the viewer has not switched off.
            val passthrough = if (audioPolicy.route() == AudioRoute.BLUETOOTH) emptySet() else PassthroughFormat.entries.toSet() - s.passthroughOff
            // The upscaler shader (if any) is read from assets and written to the app's folder off the main thread.
            val shader = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.magstrem.core.mpv.MpvShaders.prepare(context, s.mpv, com.magstrem.core.mpv.MpvShaders.mpvDir(context))
            }
            val p = MpvPlayer.create(context, s.mpv, passthrough, s.subtitleStyle, shader, stereo = s.stereoDownmix)
            if (p == null) {
                _ui.update { it.copy(error = "mpv can't run on this TV.", offerStandard = true) }
                return@launch
            }
            _player.value = p
            if (key == null) { _ui.update { it.copy(error = "Unknown item") }; return@launch }
            runCatching { library.item(key) }.onSuccess { play(it, fromStart) }.onFailure { e -> _ui.update { it.copy(error = e.message ?: "Cannot open this item") } }
        }
        viewModelScope.launch {
            while (true) {
                delay(10_000)
                if (state.value.let { !it.paused && !it.buffering && it.positionMs > 0 }) save(PlaybackState.PROGRESS)
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(1_000)
                if (state.value.let { !it.paused && !it.buffering }) playedMs += 1_000
                state.value.let { st -> scrobble?.tick(!st.paused && !st.buffering && !st.ended, st.positionMs, st.durationMs) }
            }
        }
        viewModelScope.launch {
            state.distinctUntilChangedBy { Triple(it.paused, it.ended, it.positionMs > 0) }.collect { st ->
                when {
                    st.ended -> onEnded()
                    st.paused && started -> save(PlaybackState.PAUSED)
                    !st.paused && st.positionMs > 0 && !started -> { started = true; save(PlaybackState.STARTED) }
                }
            }
        }
        viewModelScope.launch {
            state.distinctUntilChangedBy { it.error }.collect { st -> st.error?.let { e -> _ui.update { it.copy(error = e, offerStandard = true) } } }
        }
    }

    private suspend fun play(item: MediaItem, fromStart: Boolean) {
        flushHistory()
        state.value.let { st -> scrobble?.stop(st.positionMs, st.durationMs) }
        val show = if (item.type == MediaType.EPISODE) item.seriesKey?.let { k -> runCatching { library.item(k) }.getOrNull() } else null
        scrobble = weTrakr.session(item, show)
        sessionStart = System.currentTimeMillis()
        started = false
        _ui.update { it.copy(item = item, error = null, next = null, nextCountdown = null, release = null) }
        val chosen = pendingSource?.also { pendingSource = null }
        val request = runCatching { chosen?.let { resolver.request(it, item, fromStart) } ?: library.playback(item, fromStart) }.getOrElse { e ->
            _ui.update { it.copy(error = e.message ?: "Cannot open this item") }
            return
        }
        if (!canPlay(request)) {
            _ui.update { it.copy(error = "mpv can't open this source (network share or protected stream).", offerStandard = true) }
            return
        }
        _ui.update { it.copy(release = request.release ?: com.magstrem.core.playback.ReleaseName.of(null, request.url)) }
        _player.value?.play(request)
        if (item.type == MediaType.EPISODE) viewModelScope.launch { _ui.update { it.copy(next = nextEpisode(item)) } }
    }

    private fun canPlay(r: PlaybackRequest) = r.drm == null && MpvConfig.canOpen(r.url)

    private suspend fun nextEpisode(item: MediaItem): MediaItem? {
        val season = item.parentKey?.let { MediaItem(it, MediaType.SEASON, "", seriesKey = item.seriesKey) } ?: return null
        val episodes = runCatching { library.children(season) }.getOrDefault(emptyList()).sortedBy { it.episodeNumber ?: 0 }
        return episodes.getOrNull(episodes.indexOfFirst { it.key == item.key } + 1)
    }

    private fun onEnded() {
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        state.value.let { st -> scrobble?.stop(st.durationMs ?: st.positionMs, st.durationMs) }
        if (_ui.value.next == null) return
        viewModelScope.launch {
            for (s in 10 downTo 1) {
                _ui.update { it.copy(nextCountdown = s) }
                delay(1_000)
                if (_ui.value.nextCountdown == null) return@launch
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
        val st = this.state.value
        if (st.positionMs <= 0 && state != PlaybackState.STOPPED) return
        runCatching { progress.save(item, st.positionMs, st.durationMs ?: item.runtimeMs, state) }
    }

    private fun flushHistory() {
        val item = _ui.value.item ?: return
        val played = playedMs
        playedMs = 0
        if (played > 0) appScope.launch { runCatching { watchHistory.recordMedia(item, sessionStart, played) } }
    }

    private var scrubJob: Job? = null

    /** Each press moves a target; the seek happens once presses stop, so holding a key does not re-buffer at every step. */
    fun scrub(deltaMs: Long) {
        val p = _player.value ?: return
        val st = state.value
        val target = ((_ui.value.scrubTargetMs ?: st.positionMs) + deltaMs).coerceIn(0, st.durationMs ?: Long.MAX_VALUE)
        _ui.update { it.copy(scrubTargetMs = target) }
        scrubJob?.cancel()
        scrubJob = viewModelScope.launch {
            delay(SCRUB_COMMIT_MS)
            p.seekTo(target)
            _ui.update { it.copy(scrubTargetMs = null) }
        }
    }

    fun togglePause() = _player.value?.togglePause()
    fun seekBy(ms: Long) = _player.value?.seekBy(ms)
    fun seekTo(ms: Long) = _player.value?.seekTo(ms)
    fun restart() = _player.value?.seekTo(0)
    fun selectAudio(id: Int) = _player.value?.selectAudio(id)
    fun selectSubtitle(id: Int?) = _player.value?.selectSubtitle(id)
    fun cycleSpeed() = _player.value?.let { it.setSpeed(com.magstrem.core.playback.PlaybackSpeeds.next(state.value.speed.toFloat()).toDouble()) }
    fun nudgeSubtitles(ms: Long) = _player.value?.let { it.setSubtitleDelayMs(if (ms == 0L) 0 else state.value.subtitleDelayMs + ms) }
    fun nudgeAudio(ms: Long) = _player.value?.let { it.setAudioDelayMs(if (ms == 0L) 0 else state.value.audioDelayMs + ms) }

    /** Debanding on/off, remembered for next time (GPU mode only). */
    fun toggleDeband() = updateSettings { it.copy(deband = !it.deband) }.also { _player.value?.setDeband(_ui.value.settings.deband) }

    fun cycleScaling() = updateSettings { it.copy(scaling = if (it.scaling == MpvScaling.FAST) MpvScaling.HIGH else MpvScaling.FAST) }
        .also { _player.value?.setScaling(_ui.value.settings.scaling) }

    private fun updateSettings(change: (MpvSettings) -> MpvSettings) {
        val next = change(_ui.value.settings)
        _ui.update { it.copy(settings = next) }
        viewModelScope.launch { settings.setMpvSettings(next) }
    }

    val enhanced: Boolean get() = _ui.value.settings.picture == MpvPicture.ENHANCED

    fun clearNotice() = _ui.update { it.copy(notice = null) }

    fun onStop() {
        flushHistory()
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        _player.value?.pause()
    }

    override fun onCleared() {
        flushHistory()
        val item = _ui.value.item
        val st = state.value
        scrobble?.stop(st.positionMs, st.durationMs)
        if (item != null && st.positionMs > 0) appScope.launch { runCatching { progress.save(item, st.positionMs, st.durationMs ?: item.runtimeMs, PlaybackState.STOPPED) } }
        gate.release()
        _player.value?.release()
        _player.value = null
    }

    private companion object { const val SCRUB_COMMIT_MS = 900L }
}
