package com.magstrem.feature.livetv

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.common.ChannelZapper
import com.magstrem.core.common.NumericChannelInput
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.NowNext
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.TrackOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LiveUiState(
    val channel: Channel? = null,
    val nowNext: NowNext = NowNext(null, null),
    val numericPending: String? = null,
    val numericNotFound: Int? = null,
    val message: String? = null,
    val showStreamInfo: Boolean = true,
    /** Increments on every tune so the UI can show the zap banner. */
    val tuneCount: Int = 0,
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val settings: SettingsRepository,
    private val factory: LivePlayerFactory,
) : ViewModel() {

    private val _controller = MutableStateFlow<LivePlayerController?>(null)
    val controller: StateFlow<LivePlayerController?> = _controller.asStateFlow()

    val playerState: StateFlow<PlayerState> = _controller
        .flatMapLatest { it?.state ?: flowOf(PlayerState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerState())

    private val _ui = MutableStateFlow(LiveUiState())
    val ui: StateFlow<LiveUiState> = _ui.asStateFlow()

    private var zapList: List<Channel> = emptyList()
    private val numeric = NumericChannelInput(maxDigits = 4)
    private var numericJob: Job? = null
    private var tuneJob: Job? = null
    private var guideJob: Job? = null
    private var numericTimeoutMs = 1_500L

    init {
        val channelId = savedState.get<Long>("channelId") ?: -1L
        viewModelScope.launch {
            val prefs = settings.current()
            numericTimeoutMs = prefs.numericEntryTimeoutMs
            _ui.update { it.copy(showStreamInfo = prefs.showStreamInfo) }
            _controller.value = factory.create(viewModelScope, prefs.bufferProfile)
            val channel = channels.channel(channelId)
            if (channel == null) {
                _ui.update { it.copy(message = "This channel is no longer available.") }
                return@launch
            }
            zapList = channels.zapList(channel.playlistId)
            tune(channel)
        }
    }

    fun channelUp() = step(+1)
    fun channelDown() = step(-1)

    private fun step(delta: Int) {
        val target = ChannelZapper.step(zapList, _ui.value.channel?.let { c -> zapList.firstOrNull { it.id == c.id } }, delta) ?: return
        tune(target)
    }

    private fun tune(channel: Channel) {
        tuneJob?.cancel()
        _ui.update { it.copy(channel = channel, nowNext = NowNext(null, null), message = null, tuneCount = it.tuneCount + 1) }
        tuneJob = viewModelScope.launch {
            val request = runCatching { channels.playbackRequest(channel.id) }.getOrElse { e ->
                _ui.update { it.copy(message = e.message ?: "Cannot open this channel.") }
                return@launch
            }
            _controller.value?.play(request)
            launch { channels.markWatched(channel) }
            launch { settings.setLastChannel(channel.id) }
        }
        guideJob?.cancel()
        guideJob = viewModelScope.launch {
            while (true) {
                val nn = runCatching { epg.nowNext(channel.playlistId, channel.remoteId) }.getOrDefault(NowNext(null, null))
                _ui.update { if (it.channel?.id == channel.id) it.copy(nowNext = nn) else it }
                val until = nn.now?.stopMillis?.minus(System.currentTimeMillis())?.coerceIn(5_000, 60_000) ?: 60_000
                delay(until)
            }
        }
    }

    /** Returns true if the digit was consumed. */
    fun onDigit(digit: Int): Boolean = handleNumeric(numeric.onDigit(digit))

    /** OK while digits are pending commits immediately. Returns true if consumed. */
    fun confirmNumeric(): Boolean = numeric.isActive && handleNumeric(numeric.onConfirm())

    fun cancelNumeric(): Boolean {
        if (!numeric.isActive) return false
        numeric.cancel()
        numericJob?.cancel()
        _ui.update { it.copy(numericPending = null) }
        return true
    }

    private fun handleNumeric(result: NumericChannelInput.Result): Boolean {
        numericJob?.cancel()
        when (result) {
            is NumericChannelInput.Result.Pending -> {
                _ui.update { it.copy(numericPending = result.display, numericNotFound = null) }
                numericJob = viewModelScope.launch {
                    delay(numericTimeoutMs)
                    handleNumeric(numeric.onTimeout())
                }
            }
            is NumericChannelInput.Result.Commit -> {
                _ui.update { it.copy(numericPending = null) }
                val target = zapList.firstOrNull { it.number == result.number }
                if (target != null) tune(target) else {
                    _ui.update { it.copy(numericNotFound = result.number) }
                    numericJob = viewModelScope.launch { delay(2_000); _ui.update { it.copy(numericNotFound = null) } }
                }
            }
            NumericChannelInput.Result.Ignored -> return false
        }
        return true
    }

    fun toggleFavorite() {
        val ch = _ui.value.channel ?: return
        viewModelScope.launch {
            val fav = channels.toggleFavorite(ch)
            _ui.update { if (it.channel?.id == ch.id) it.copy(channel = ch.copy(isFavorite = fav)) else it }
            zapList = zapList.map { if (it.id == ch.id) it.copy(isFavorite = fav) else it }
        }
    }

    fun retry() {
        _ui.value.channel?.let(::tune)
    }

    fun selectAudio(option: TrackOption) = _controller.value?.selectAudio(option)
    fun selectSubtitle(option: TrackOption?) = _controller.value?.selectSubtitle(option)
    fun togglePause() = _controller.value?.togglePause()

    fun onStart() = _controller.value?.resumePlayback()
    fun onStop() = _controller.value?.suspendPlayback()

    override fun onCleared() {
        _controller.value?.release()
        _controller.value = null
    }
}
