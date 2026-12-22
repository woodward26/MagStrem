package com.magstrem.feature.livetv

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import com.magstrem.core.designsystem.MagType
import androidx.compose.ui.unit.sp
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIconButton
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.MediaKey
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerOptions
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.PlayerVideoSurface
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

/** A programme from a channel's catch-up archive. [key]: the encoded catch-up media key (playlist, start, stop, channel). */
@Serializable data class CatchupRoute(val key: String)

/**
 * The archive of one programme on the programme's own clock.
 *
 * [archiveStartMs] is where the stream being played really begins (archive addresses name their start to the
 * minute or the second), so a position in the stream maps to `archiveStartMs + streamPosition` on the clock.
 * [availableUntilMs] is the end of what can be played: the programme's end, or now while it is still on air.
 */
data class ArchiveTimeline(val startMs: Long, val stopMs: Long, val archiveStartMs: Long, val nowMs: Long) {
    val lengthMs: Long get() = (stopMs - startMs).coerceAtLeast(1)
    val availableUntilMs: Long get() = minOf(stopMs, nowMs)
    val onAir: Boolean get() = nowMs in startMs until stopMs

    /** Clock time of a stream position. */
    fun clockAt(streamPositionMs: Long): Long = (archiveStartMs + streamPositionMs).coerceIn(startMs, stopMs)

    /** Where a jump to clock time [targetMs] may land: inside the programme and a little short of the live edge. */
    fun clamp(targetMs: Long): Long = targetMs.coerceIn(startMs, maxOf(startMs, availableUntilMs - LIVE_GUARD_MS))

    /**
     * The stream position for clock time [targetMs] when the current stream can seek there itself (it starts at or
     * before the target and is long enough), or null when the archive must be asked again from the new time.
     */
    fun inStream(targetMs: Long, streamDurationMs: Long?): Long? {
        val pos = targetMs - archiveStartMs
        if (pos < 0 || streamDurationMs == null) return null
        return pos.takeIf { it <= streamDurationMs - END_GUARD_MS }
    }

    companion object {
        /** Jumps stop this far behind the live edge, so the archive has something to serve. */
        const val LIVE_GUARD_MS = 15_000L
        private const val END_GUARD_MS = 2_000L
    }
}

/**
 * What the catch-up controls say about a position on the programme's clock: elapsed / length ("19:34 / 30:00"),
 * time left, how far behind live the picture is, and whether it is at the live edge (then "Jump to live" is hidden).
 */
object CatchupClock {
    /** Within this of the live edge of a programme still on air, the picture counts as live. */
    const val LIVE_EDGE_MS = 30_000L

    fun elapsedMs(t: ArchiveTimeline, shownMs: Long): Long = (shownMs - t.startMs).coerceIn(0, t.lengthMs)
    fun remainingMs(t: ArchiveTimeline, shownMs: Long): Long = (t.stopMs - shownMs).coerceIn(0, t.lengthMs)

    /** "19:34 / 30:00": elapsed over the programme's length. */
    fun elapsedOfLength(t: ArchiveTimeline, shownMs: Long): String = "${duration(elapsedMs(t, shownMs))} / ${duration(t.lengthMs)}"

    /** Whether the picture is at the live edge of a programme that is still on air. */
    fun atLiveEdge(t: ArchiveTimeline, shownMs: Long): Boolean = t.onAir && t.nowMs - shownMs <= LIVE_EDGE_MS

    /** "−1h 12m from live", "−8m from live"; null at the live edge of a programme still on air. */
    fun behindLive(t: ArchiveTimeline, shownMs: Long): String? {
        if (atLiveEdge(t, shownMs)) return null
        val minutes = ((t.nowMs - shownMs) / 60_000).coerceAtLeast(1)
        val h = minutes / 60; val m = minutes % 60
        return "−" + (if (h > 0) "${h}h ${m}m" else "${m}m") + " from live"
    }

    /** "19:34", "1:05:09". */
    fun duration(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

data class CatchupUi(
    val title: String = "",
    val description: String? = null,
    val channelName: String = "",
    val channelLogo: String? = null,
    /** The live channel, for "Watch live". */
    val channelId: Long? = null,
    val timeline: ArchiveTimeline? = null,
    /** A jump being chosen (clock time); committed when the remote goes quiet. */
    val scrubTargetMs: Long? = null,
    val error: String? = null,
    val reopening: Boolean = false,
    /** The programme played to its end (it has finished airing): the picture is paused on its last frame. */
    val ended: Boolean = false,
    /** Other versions of the channel whose archive covers this programme, when the one playing failed. */
    val otherVersions: Int = 0,
    /** Which version of the channel the archive comes from, when there are several ("2 of 3"). */
    val versionLabel: String? = null,
)

@HiltViewModel
class CatchupPlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val settings: SettingsRepository,
    private val factory: LivePlayerFactory,
    private val gate: PlaybackGate,
) : ViewModel() {
    private val _controller = MutableStateFlow<LivePlayerController?>(null)
    val controller: StateFlow<LivePlayerController?> = _controller.asStateFlow()
    val playerState: StateFlow<PlayerState> = _controller.flatMapLatest { it?.state ?: flowOf(PlayerState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerState())

    private val _ui = MutableStateFlow(CatchupUi())
    val ui: StateFlow<CatchupUi> = _ui.asStateFlow()

    /** Clock time of the picture, updated twice a second; read by the scrubber in its draw phase only. */
    private val _clockMs = MutableStateFlow(0L)
    val clockMs: StateFlow<Long> = _clockMs.asStateFlow()

    private val parts: Parts?
    private var scrubJob: Job? = null
    private var reopenJob: Job? = null

    private class Parts(val playlistId: Long, val startMs: Long, val stopMs: Long, val remoteId: String)

    /** The channel version the archive is asked from: the programme's own, or another one after a failure. */
    private var remoteId: String? = null
    /** Versions of the channel that keep this programme in their archive (filled when one fails). */
    private var versions: List<com.magstrem.core.model.Channel> = emptyList()

    init {
        gate.acquire()
        parts = runCatching {
            val p = MediaKey.decode(savedState.get<String>("key")!!)!!.itemId.split(':', limit = 4)
            Parts(p[0].toLong(), p[1].toLong(), p[2].toLong(), p[3])
        }.getOrNull()
        viewModelScope.launch {
            val p = parts ?: run { _ui.update { it.copy(error = "This programme can't be found") }; return@launch }
            remoteId = p.remoteId
            val s = settings.current()
            _controller.value = factory.create(viewModelScope, s.bufferProfile, PlayerOptions(s.frameRateMode, vodDiskCache = false, tunneling = s.tunneledPlayback, softwareAudio = s.softwareAudioDecoder)).also {
                it.setAudioDelayMs(s.audioDelayMs)
                it.setLanguagePreferences(s.preferredAudioLanguage, s.preferredSubtitleLanguage)
            }
            val channel = runCatching { channels.channelByRemoteId(p.playlistId, p.remoteId) }.getOrNull()
            val programme = runCatching { epg.guide(p.playlistId, listOf(p.remoteId), p.startMs, p.startMs + 1)[p.remoteId]?.firstOrNull { it.startMillis == p.startMs } }.getOrNull()
            _ui.update {
                it.copy(
                    title = programme?.title ?: channel?.name ?: "Catch-up", description = programme?.description,
                    channelName = channel?.name.orEmpty(), channelLogo = channel?.logoUrl, channelId = channel?.id,
                )
            }
            open(p.startMs)
        }
        viewModelScope.launch {
            while (true) {
                delay(500)
                val c = _controller.value ?: continue
                val t = _ui.value.timeline ?: continue
                val now = System.currentTimeMillis()
                if (now - t.nowMs > 30_000) _ui.update { u -> u.copy(timeline = u.timeline?.copy(nowMs = now)) }
                if (!_ui.value.reopening) _clockMs.value = t.clockAt(c.positionMs)
                // A finished programme stops at its own end, even when the archive stream runs on into the next one
                // (Flussonic's timeshift_abs and some Xtream archives do), or when the stream itself has ended.
                val atEnd = !t.onAir && !_ui.value.reopening && !_ui.value.ended &&
                    (c.state.value.phase == com.magstrem.core.player.PlaybackPhase.ENDED ||
                        (c.state.value.phase == com.magstrem.core.player.PlaybackPhase.PLAYING && c.positionMs + t.archiveStartMs >= t.stopMs - END_STOP_MS))
                if (atEnd) {
                    if (c.state.value.phase == com.magstrem.core.player.PlaybackPhase.PLAYING) c.togglePause()
                    _ui.update { it.copy(ended = true) }
                }
            }
        }
    }

    /** Asks the archive for the programme from clock time [fromMs] and plays it. */
    private fun open(fromMs: Long) {
        val p = parts ?: return
        val rid = remoteId ?: p.remoteId
        reopenJob?.cancel()
        reopenJob = viewModelScope.launch {
            _ui.update { it.copy(reopening = true, error = null, ended = false) }
            val stream = runCatching { channels.catchupStream(p.playlistId, rid, p.startMs, p.stopMs, fromMs) }.getOrElse { e ->
                _ui.update { it.copy(reopening = false, error = e.message ?: "The archive could not be opened") }
                findOtherVersions()
                return@launch
            }
            val timeline = ArchiveTimeline(p.startMs, p.stopMs, stream.archiveStartMs, System.currentTimeMillis())
            _ui.update { it.copy(timeline = timeline, reopening = false) }
            _clockMs.value = maxOf(fromMs, stream.archiveStartMs)
            // The stream starts on the minute (or second) at or before the jump; start the picture at the jump itself.
            _controller.value?.play(stream.request.copy(startPositionMs = (fromMs - stream.archiveStartMs).coerceAtLeast(0)))
        }
    }

    /** Jumps to clock time [targetMs]: inside the current stream when it can seek there, else from the archive again. */
    fun jumpTo(targetMs: Long) {
        val t = _ui.value.timeline ?: return
        val c = _controller.value ?: return
        val target = t.clamp(targetMs)
        _clockMs.value = target
        val pos = t.inStream(target, c.durationMs)
        if (pos != null) c.seekTo(pos) else open(target)
    }

    /**
     * Moves the jump marker by [deltaMs]; the jump itself happens when presses stop for a moment, so holding the
     * key does not re-open the archive at every step.
     */
    fun scrub(deltaMs: Long) {
        val t = _ui.value.timeline ?: return
        val base = _ui.value.scrubTargetMs ?: _clockMs.value
        val target = t.clamp(base + deltaMs)
        _ui.update { it.copy(scrubTargetMs = target) }
        scrubJob?.cancel()
        scrubJob = viewModelScope.launch {
            delay(SCRUB_COMMIT_MS)
            _ui.update { it.copy(scrubTargetMs = null) }
            jumpTo(target)
        }
    }

    /** Drops a pending jump; true when there was one. */
    fun cancelScrub(): Boolean {
        if (_ui.value.scrubTargetMs == null) return false
        scrubJob?.cancel()
        _ui.update { it.copy(scrubTargetMs = null) }
        return true
    }

    fun startOver() {
        cancelScrub()
        val p = parts ?: return
        if (_ui.value.ended) { _ui.update { it.copy(ended = false) }; open(p.startMs) } else jumpTo(p.startMs)
    }
    fun retry() { open(_clockMs.value.takeIf { it > 0 } ?: parts?.startMs ?: return) }

    /** The player reported a failure: look for other versions of the channel that keep this programme. */
    fun onPlaybackFailed() { viewModelScope.launch { findOtherVersions() } }

    private suspend fun findOtherVersions() {
        val p = parts ?: return
        if (versions.isEmpty()) versions = runCatching { channels.catchupVersions(p.playlistId, p.remoteId, p.startMs) }.getOrDefault(emptyList())
        val current = remoteId ?: p.remoteId
        _ui.update { it.copy(otherVersions = versions.count { v -> v.remoteId != current }) }
    }

    /** Plays the same moment from the next version of the channel (HD, FHD, backup …) whose archive covers it. */
    fun tryOtherVersion() {
        val p = parts ?: return
        if (versions.size < 2) return
        val i = versions.indexOfFirst { it.remoteId == (remoteId ?: p.remoteId) }
        val next = versions[(i + 1).mod(versions.size)]
        remoteId = next.remoteId
        _ui.update { it.copy(versionLabel = "${next.name} (version ${versions.indexOf(next) + 1} of ${versions.size})", otherVersions = 0) }
        retry()
    }
    fun togglePause() = _controller.value?.togglePause()

    fun onStart() = _controller.value?.resumePlayback()
    fun onStop() = _controller.value?.suspendPlayback()

    override fun onCleared() {
        gate.release()
        _controller.value?.release()
        _controller.value = null
    }

    private companion object {
        const val SCRUB_COMMIT_MS = 800L
        /** A finished programme is stopped this close to its end (the twice-a-second clock would overshoot otherwise). */
        const val END_STOP_MS = 500L
    }
}

/**
 * Catch-up: a past (or the current) programme from the channel's archive, with its own scrubber on the
 * programme's clock: the long skip back and forward, start over, and Watch live to go back to the channel as it airs.
 *
 * Remote: Left/Right jump the short skip (held: keeps going, the jump happens when released), Rewind/Fast-forward the long one,
 * OK or Play/Pause pauses, Up/Down show the controls. Back cancels a pending jump, hides the controls, then
 * leaves.
 */
@Composable
fun CatchupPlayerScreen(onExit: () -> Unit, onWatchLive: (Long) -> Unit, viewModel: CatchupPlayerViewModel = hiltViewModel()) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    var controls by remember { mutableStateOf(true) }
    var lastKey by remember { mutableLongStateOf(0L) }
    var barFocused by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }
    val failed = ui.error != null || (player.error != null && player.phase == PlaybackPhase.ERROR)
    LaunchedEffect(player.phase == PlaybackPhase.ERROR) { if (player.phase == PlaybackPhase.ERROR) viewModel.onPlaybackFailed() }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }
    LaunchedEffect(controls, lastKey, player.phase, ui.scrubTargetMs) {
        if (controls && ui.scrubTargetMs == null && player.phase == PlaybackPhase.PLAYING) { delay(5_000); controls = false }
    }
    LaunchedEffect(controls, failed) {
        when {
            failed -> errorFocus.requestWhenReady()
            controls -> barFocus.requestWhenReady()
            else -> rootFocus.requestWhenReady()
        }
    }

    fun onBack(): Boolean {
        when {
            viewModel.cancelScrub() -> Unit
            controls && !failed -> controls = false
            else -> onExit()
        }
        return true
    }
    BackHandler { onBack() }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onBackKey(::onBack)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || failed || ui.ended) return@onPreviewKeyEvent false
                lastKey = System.nanoTime()
                when (e.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { viewModel.togglePause(); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { viewModel.scrub(-skip.longMs); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { viewModel.scrub(skip.longMs); controls = true; true }
                    // Left/Right jump while the picture is clean or the cursor is on the bar; on the buttons they move between them.
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (!controls || barFocused) { viewModel.scrub(-skip.shortMs); controls = true; true } else false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (!controls || barFocused) { viewModel.scrub(skip.shortMs); controls = true; true } else false
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> when {
                        !controls -> { controls = true; true }
                        barFocused -> { viewModel.togglePause(); true }
                        else -> false
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO -> if (!controls) { controls = true; true } else false
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable(),
    ) {
        controller?.let { PlayerVideoSurface(it.player, Modifier.fillMaxSize()) }
        if (!failed && (ui.reopening || player.phase == PlaybackPhase.LOADING || player.phase == PlaybackPhase.BUFFERING || player.phase == PlaybackPhase.RECOVERING)) {
            LoadingSpinner(Modifier.align(Alignment.Center))
        }

        if (failed) {
            GlassPanel(Modifier.align(Alignment.Center).width(600.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Can't play this from the archive", style = MaterialTheme.typography.headlineSmall)
                    Text(ui.error ?: player.error.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                    if (ui.otherVersions > 0) Text(
                        "Another version of this channel keeps its own archive of this programme.",
                        style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                    )
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (ui.otherVersions > 0) MagButton("Other version", viewModel::tryOtherVersion, Modifier.focusRequester(errorFocus))
                        MagButton("Try again", viewModel::retry, if (ui.otherVersions > 0) Modifier else Modifier.focusRequester(errorFocus))
                        ui.channelId?.let { id -> MagButton("Jump to live", { onWatchLive(id) }, live = true) }
                        MagButton("Back", onExit)
                    }
                }
            }
            return@Box
        }

        if (ui.ended) {
            val endFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { endFocus.requestWhenReady() }
            GlassPanel(Modifier.align(Alignment.Center).width(600.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("End of the programme", style = MaterialTheme.typography.headlineSmall)
                    Text(ui.title, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ui.channelId?.let { id -> MagButton("Jump to live", { onWatchLive(id) }, Modifier.focusRequester(endFocus), live = true) }
                        MagButton("Start over", viewModel::startOver, if (ui.channelId == null) Modifier.focusRequester(endFocus) else Modifier, icon = MagIcons.Restart)
                        MagButton("Back", onExit)
                    }
                }
            }
            return@Box
        }

        AnimatedVisibility(
            visible = controls, modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 },
        ) {
            ArchiveHud(
                ui = ui, clock = viewModel.clockMs, paused = player.phase == PlaybackPhase.PAUSED,
                barFocus = barFocus, onBarFocus = { barFocused = it },
                onSkipBack = { viewModel.scrub(-skip.longMs) }, onSkipForward = { viewModel.scrub(skip.longMs) },
                onPlayPause = viewModel::togglePause, onStartOver = viewModel::startOver,
                onWatchLive = { ui.channelId?.let(onWatchLive) },
            )
        }
    }
}

@Composable
private fun ArchiveHud(
    ui: CatchupUi,
    clock: StateFlow<Long>,
    paused: Boolean,
    barFocus: FocusRequester,
    onBarFocus: (Boolean) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPlayPause: () -> Unit,
    onStartOver: () -> Unit,
    onWatchLive: () -> Unit,
) {
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val t = ui.timeline
    // The clock is read by the labels that show it; the rest of the HUD recomposes only when these two flip.
    val clockState = clock.collectAsStateWithLifecycle()
    val behind by remember(t, ui.scrubTargetMs) { androidx.compose.runtime.derivedStateOf { t?.let { CatchupClock.behindLive(it, ui.scrubTargetMs ?: clockState.value) } } }
    val atLive by remember(t, ui.scrubTargetMs) { androidx.compose.runtime.derivedStateOf { t != null && CatchupClock.atLiveEdge(t, ui.scrubTargetMs ?: clockState.value) } }
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.92f))))
            .padding(start = 48.dp, end = 48.dp, top = 72.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChannelLogo(ui.channelLogo, ui.channelName, size = 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Amber: not live. The delay badge says how far behind the channel as it airs.
                    Text(
                        "Catch-up", style = MagType.Badge.copy(fontWeight = FontWeight.Bold), color = Color.Black,
                        modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(MagColors.Amber).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    behind?.let {
                        Text(
                            it, style = MagType.Badge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = MagColors.Amber,
                            modifier = Modifier.border(1.dp, MagColors.Amber.copy(alpha = 0.7f), RoundedCornerShape(2.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(ui.versionLabel ?: ui.channelName, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1)
                    if (t != null) Text("${fmt.format(Date(t.startMs))} – ${fmt.format(Date(t.stopMs))}", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
                }
                Text(ui.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Elapsed over the programme's length, in tabular figures so it does not jitter as it counts.
            if (t != null) ClockLabel(clock, ui.scrubTargetMs, Modifier, style = MagType.Score.copy(fontSize = 24.sp, fontFeatureSettings = "tnum")) {
                CatchupClock.elapsedOfLength(t, it)
            }
        }
        if (t != null) {
            ArchiveBar(
                t, clock, ui.scrubTargetMs, fmt,
                Modifier.fillMaxWidth().focusRequester(barFocus).onFocusChanged { onBarFocus(it.isFocused) }.focusable(),
            )
            // The programme's start and end on the clock under the ends of the bar, and the time left between them.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fmt.format(Date(t.startMs)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
                Spacer(Modifier.weight(1f))
                ClockLabel(clock, ui.scrubTargetMs, Modifier, MagColors.TextSecondary, MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")) {
                    "−" + CatchupClock.duration(CatchupClock.remainingMs(t, it)) + " left"
                }
                Spacer(Modifier.weight(1f))
                Text(fmt.format(Date(t.stopMs)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
            }
        }
        // What the programme is, under the timeline.
        ui.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 980.dp))
        }
        Row(Modifier.fillMaxWidth().tvRowGroup(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { MagButton("Start over", onStartOver, icon = MagIcons.Restart) }
            // The transport in the middle: back, play/pause, forward.
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                MagIconButton(MagIcons.Back10, "Back " + com.magstrem.core.model.SkipSteps.spoken(skip.longSeconds), onSkipBack)
                MagIconButton(if (paused) MagIcons.Play else MagIcons.Pause, if (paused) "Play" else "Pause", onPlayPause)
                MagIconButton(MagIcons.Forward10, "Forward " + com.magstrem.core.model.SkipSteps.spoken(skip.longSeconds), onSkipForward)
            }
            // "Jump to live" on the far right; hidden while the picture is already at the live edge of a programme still on air.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (ui.channelId != null && !atLive) MagButton("Jump to live", onWatchLive, live = true)
            }
        }
    }
}

/**
 * The programme on a 4 dp bar: what has aired (archive), the live edge while it is still on air, the picture's
 * position as a glowing thumb, and while a jump is being chosen, its time in a tooltip above the target.
 * Positions are read in the draw phase, so ticking time never recomposes the HUD.
 */
@Composable
private fun ArchiveBar(t: ArchiveTimeline, clock: StateFlow<Long>, scrubTargetMs: Long?, fmt: DateFormat, modifier: Modifier) {
    val accent = LocalMagAccent.current.color
    var focused by remember { mutableStateOf(false) }
    val clockState = clock.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier.height(48.dp).onFocusChanged { focused = it.isFocused }) {
        val width = maxWidth
        Box(
            Modifier.fillMaxWidth().height(24.dp).align(Alignment.BottomStart).drawWithCache {
                val trackH = 4.dp.toPx()
                val y = (size.height - trackH) / 2
                val r = CornerRadius(trackH / 2)
                fun x(clockMs: Long) = ((clockMs - t.startMs).toFloat() / t.lengthMs).coerceIn(0f, 1f) * size.width
                onDrawBehind {
                    drawRoundRect(MagColors.overlay(0.2f), Offset(0f, y), Size(size.width, trackH), r)
                    drawRoundRect(MagColors.overlay(0.35f), Offset(0f, y), Size(x(t.availableUntilMs), trackH), r)
                    val pos = x(scrubTargetMs ?: clockState.value)
                    drawRoundRect(accent, Offset(0f, y), Size(x(clockState.value), trackH), r)
                    if (t.onAir) drawRect(MagColors.Live, Offset(x(t.availableUntilMs) - 1.5.dp.toPx(), y - 4.dp.toPx()), Size(3.dp.toPx(), trackH + 8.dp.toPx()))
                    // A glowing thumb: a soft halo under a solid dot, larger while the bar has the cursor.
                    val dot = if (focused || scrubTargetMs != null) 8.dp.toPx() else 6.dp.toPx()
                    drawCircle(accent.copy(alpha = 0.28f), radius = dot * 2f, center = Offset(pos, size.height / 2))
                    drawCircle(Color.White, radius = dot, center = Offset(pos, size.height / 2))
                }
            },
        )
        // The time a jump will land on, above its target, while it is being chosen.
        if (scrubTargetMs != null) {
            val f = ((scrubTargetMs - t.startMs).toFloat() / t.lengthMs).coerceIn(0f, 1f)
            Text(
                fmt.format(Date(scrubTargetMs)),
                Modifier.align(Alignment.TopStart).layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0))
                    val cx = (width.toPx() * f).toInt()
                    layout(p.width, p.height) { p.place((cx - p.width / 2).coerceIn(0, (width.toPx().toInt() - p.width).coerceAtLeast(0)), 0) }
                }.clip(RoundedCornerShape(3.dp)).background(Color.White).padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = Color.Black, maxLines = 1,
            )
        }
    }
}

@Composable
private fun ClockLabel(
    clock: StateFlow<Long>, scrubTargetMs: Long?, modifier: Modifier, color: Color = MagColors.TextPrimary,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium, text: (Long) -> String,
) {
    val now by clock.collectAsStateWithLifecycle()
    Text(text(scrubTargetMs ?: now), style = style, color = color, modifier = modifier, maxLines = 1)
}
