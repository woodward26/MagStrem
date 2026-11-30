package com.magstrem.feature.livetv

import com.magstrem.core.designsystem.tvRowGroup
import androidx.activity.compose.BackHandler
import com.magstrem.core.designsystem.onBackKey
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.StreamChoice
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.model.Channel
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.playback.MultiViewFallback
import com.magstrem.core.playback.MultiViewLayout
import com.magstrem.core.playback.MultiViewPlan
import com.magstrem.core.playback.MultiViewPlanner
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import com.magstrem.core.player.MultiViewCapabilities
import com.magstrem.core.player.PlaybackErrorKind
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerOptions
import com.magstrem.core.player.PlayerVideoSurface
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** [more]: further channels to open in the next windows, comma-separated ids (live games picked together). */
@Serializable data class MultiViewRoute(val channelId: Long, val more: String = "")

data class MultiViewWindow(val channel: Channel?, val controller: LivePlayerController?, val heightCap: Int)

data class MultiViewUiState(
    val plan: MultiViewPlan? = null,
    val layout: MultiViewLayout = MultiViewLayout.SPLIT_2,
    val windows: List<MultiViewWindow> = emptyList(),
    val audioWindow: Int = 0,
    val channels: List<Channel> = emptyList(),
    val notice: String? = null,
)

/**
 * MultiView: up to the planner's ceiling of simultaneous live channels. Every window is a separate
 * [LivePlayerController] (its own decoder and connection) with a resolution cap; only the audio window is
 * unmuted. A once-a-second check feeds [MultiViewFallback]: struggling windows step down in resolution,
 * windows whose decoder cannot start are closed (the player already tried FFmpeg first).
 */
@HiltViewModel
class MultiViewViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val factory: LivePlayerFactory,
    private val capabilities: MultiViewCapabilities,
    private val streamChoice: StreamChoice,
    private val settings: SettingsRepository,
    private val gate: PlaybackGate,
    liveScoreboard: com.magstrem.core.data.sports.LiveScoreboard,
) : ViewModel() {
    private val _state = MutableStateFlow(MultiViewUiState())
    val state: StateFlow<MultiViewUiState> = _state.asStateFlow()

    /** Channels watched lately, most recent first, for the picker's Recent filter. */
    val recentIds: StateFlow<List<Long>> = channels.observeRecentChannels().map { list -> list.map { it.id } }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Channels with a live game on now (the sports matcher's board), for the Sports filter. */
    val liveSportIds: StateFlow<Set<Long>> = liveScoreboard.board.map { it.byChannel.keys }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptySet())
    private val fallback = MultiViewFallback()
    private val lastCounters = HashMap<Int, Pair<Int, Int>>()

    init {
        gate.acquire()
        val first = savedState.get<Long>("channelId") ?: -1
        viewModelScope.launch {
            val start = channels.channel(first) ?: return@launch
            val limit = channels.connectionLimit(start.playlistId)
            val profile = capabilities.read(runCatching { streamChoice.estimateKbps() }.getOrNull(), limit)
            val plan = MultiViewPlanner.plan(MultiViewPlanner.MAX_EXPERIMENTAL, profile)
            // Start at 2×2 when allowed; 3×3 is one Layout press away on capable devices.
            val layout = if (plan.windows >= 4) MultiViewLayout.GRID_4 else MultiViewLayout.SPLIT_2
            val list = channels.zapList(start.playlistId)
            _state.update {
                it.copy(plan = plan, layout = layout, channels = list, windows = List(minOf(layout.windows, plan.windows)) { MultiViewWindow(null, null, plan.maxHeightPerWindow) },
                    notice = plan.limits.firstOrNull()?.let { l -> "MultiView limited to ${plan.windows}: $l" })
            }
            assign(0, start)
            // Games chosen together fill the next windows, as many as the plan allows.
            val more = savedState.get<String>("more").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
            more.take(_state.value.windows.size - 1).forEachIndexed { i, id -> channels.channel(id)?.let { assign(i + 1, it) } }
            monitor()
        }
    }

    /** Opens [channel] in [index], replacing what was there. */
    fun assign(index: Int, channel: Channel) = viewModelScope.launch {
        val s = _state.value
        val w = s.windows.getOrNull(index) ?: return@launch
        w.controller?.release()
        val c = factory.create(viewModelScope, settings.current().bufferProfile, PlayerOptions(FrameRateMode.OFF, vodDiskCache = false, audioFocus = false, memoryShare = s.windows.size))
        c.setMaxVideoHeight(w.heightCap)
        c.setMuted(index != s.audioWindow)
        val request = runCatching { channels.playbackRequest(channel.id) }.getOrElse { e ->
            _state.update { it.copy(notice = e.message ?: "Cannot open ${channel.name}") }
            c.release()
            return@launch
        }
        c.play(request)
        lastCounters.remove(index)
        replace(index) { it.copy(channel = channel, controller = c) }
    }

    fun setAudio(index: Int) {
        _state.update { it.copy(audioWindow = index) }
        _state.value.windows.forEachIndexed { i, w -> w.controller?.setMuted(i != index) }
    }

    /** Swaps a window with the primary (largest) position, players and all; no re-tune needed. */
    fun makePrimary(index: Int) {
        if (index == 0) return
        _state.update { s ->
            val list = s.windows.toMutableList()
            val a = list[0]; list[0] = list[index]; list[index] = a
            s.copy(windows = list, audioWindow = when (s.audioWindow) { 0 -> index; index -> 0; else -> s.audioWindow })
        }
    }

    fun close(index: Int) = replace(index) { w -> w.controller?.release(); w.copy(channel = null, controller = null) }

    fun cycleLayout() {
        val s = _state.value
        val plan = s.plan ?: return
        val options = MultiViewLayout.forWindows(plan.windows)
        val next = options[(options.indexOf(s.layout) + 1) % options.size]
        val count = minOf(next.windows, plan.windows)
        // Fewer windows than the plan's maximum can each use more resolution, within the device's decode limit.
        val height = minOf(MultiViewPlanner.heightFor(count), maxOf(plan.maxHeightPerWindow, MultiViewPlanner.heightFor(plan.windows)))
        val windows = s.windows.toMutableList()
        while (windows.size > count) windows.removeAt(windows.lastIndex).controller?.release()
        while (windows.size < count) windows += MultiViewWindow(null, null, height)
        windows.forEachIndexed { i, w -> w.controller?.setMaxVideoHeight(height); windows[i] = w.copy(heightCap = height) }
        _state.update { it.copy(layout = next, windows = windows, audioWindow = it.audioWindow.coerceAtMost(count - 1)) }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    private fun replace(index: Int, f: (MultiViewWindow) -> MultiViewWindow) =
        _state.update { s -> s.copy(windows = s.windows.mapIndexed { i, w -> if (i == index) f(w) else w }) }

    private suspend fun monitor() {
        while (true) {
            delay(1_000)
            val windows = _state.value.windows
            val stats = windows.mapIndexedNotNull { i, w ->
                val c = w.controller ?: return@mapIndexedNotNull null
                val (rendered, dropped) = c.videoFrameCounters()
                val (pr, pd) = lastCounters[i] ?: (rendered to dropped)
                lastCounters[i] = rendered to dropped
                val st = c.state.value
                MultiViewFallback.WindowStats(i, st.phase == PlaybackPhase.ERROR && st.errorKind == PlaybackErrorKind.UNSUPPORTED_FORMAT, dropped - pd, rendered - pr, w.heightCap)
            }
            for (a in fallback.onTick(stats)) when (a) {
                is MultiViewFallback.Action.LowerResolution -> {
                    windows.getOrNull(a.window)?.controller?.setMaxVideoHeight(a.height)
                    replace(a.window) { it.copy(heightCap = a.height) }
                }
                is MultiViewFallback.Action.CloseWindow -> { close(a.window); _state.update { it.copy(notice = a.reason) } }
            }
        }
    }

    override fun onCleared() {
        _state.value.windows.forEach { it.controller?.release() }
        gate.release()
    }
}

@Composable
fun MultiViewScreen(onExit: () -> Unit, viewModel: MultiViewViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val recentIds by viewModel.recentIds.collectAsStateWithLifecycle()
    val liveIds by viewModel.liveSportIds.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<Int?>(null) }
    var actionsFor by remember { mutableStateOf<Int?>(null) }
    var focused by remember { mutableIntStateOf(0) }
    val firstCell = remember { FocusRequester() }
    // Back closes one layer at a time, on the key path ahead of navigation (see BackKey.kt).
    fun onBack(): Boolean {
        when {
            picking != null -> picking = null
            actionsFor != null -> actionsFor = null
            else -> onExit()
        }
        return true
    }
    BackHandler { onBack() }
    LaunchedEffect(s.windows.size) { runCatching { firstCell.requestFocus() } }
    // Closing the picker (pick, Left, Back) gives focus back to the windows.
    LaunchedEffect(picking) { if (picking == null) runCatching { firstCell.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color.Black).onBackKey(::onBack)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cells = s.layout.cells()
            s.windows.forEachIndexed { i, w ->
                val cell = cells.getOrNull(i) ?: return@forEachIndexed
                Box(Modifier.offset(maxWidth * cell.x, maxHeight * cell.y).size(maxWidth * cell.w, maxHeight * cell.h).padding(2.dp)) {
                    w.controller?.let { c -> PlayerVideoSurface(c.player, Modifier.fillMaxSize(), overlay = s.layout == MultiViewLayout.PIP_2 && i == 1) }
                    val accent = LocalMagAccent.current.color
                    androidx.tv.material3.Surface(
                        onClick = { if (w.channel == null) picking = i else viewModel.setAudio(i) },
                        onLongClick = { actionsFor = i },
                        modifier = Modifier.fillMaxSize().then(if (i == 0) Modifier.focusRequester(firstCell) else Modifier)
                            .onFocusChanged { if (it.isFocused) focused = i }
                            .border(if (i == s.audioWindow && w.channel != null) 2.dp else 0.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(6.dp)),
                        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
                        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
                            containerColor = if (w.channel == null) MagColors.Surface else Color.Transparent,
                            focusedContainerColor = if (w.channel == null) MagColors.SurfaceRaised else Color.Transparent,
                        ),
                        border = androidx.tv.material3.ClickableSurfaceDefaults.border(
                            focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(4.dp, accent)),
                        ),
                        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    ) {
                        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = if (w.channel == null) Arrangement.Center else Arrangement.Bottom, horizontalAlignment = if (w.channel == null) Alignment.CenterHorizontally else Alignment.Start) {
                            if (w.channel == null) Text("+ Add a channel", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                            else if (focused == i) Row(
                                Modifier.background(MagColors.scrim(0.67f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (i == s.audioWindow) androidx.tv.material3.Icon(MagIcons.Speaker, contentDescription = "Sound on", tint = MagColors.Text, modifier = Modifier.size(16.dp))
                                Text(
                                    w.channel.name + " · OK: sound · long-press: options",
                                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        // The window buttons give way to the picker (it covers that corner).
        if (picking == null) Row(Modifier.tvRowGroup().align(Alignment.TopEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MagButton("Layout: ${s.layout.label}", viewModel::cycleLayout)
            MagButton("Exit", onExit)
        }
        picking?.let { index ->
            MultiViewPicker(
                s.channels, onPick = { ch -> viewModel.assign(index, ch); picking = null }, onClose = { picking = null },
                modifier = Modifier.align(Alignment.CenterEnd),
                recentIds = recentIds, liveSportIds = liveIds,
            )
        }
        actionsFor?.let { index ->
            GlassPanel(Modifier.align(Alignment.Center).width(420.dp)) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(s.windows.getOrNull(index)?.channel?.name ?: "Window ${index + 1}", style = MaterialTheme.typography.titleLarge)
                    MagButton("Change channel", { picking = index; actionsFor = null }, Modifier.fillMaxWidth().focusRequester(focus))
                    if (index != 0) MagButton("Make main window", { viewModel.makePrimary(index); actionsFor = null }, Modifier.fillMaxWidth())
                    MagButton("Sound from this window", { viewModel.setAudio(index); actionsFor = null }, Modifier.fillMaxWidth())
                    if (index != 0) MagButton("Close window", { viewModel.close(index); actionsFor = null }, Modifier.fillMaxWidth())
                }
            }
        }
        s.notice?.let { msg ->
            LaunchedEffect(msg) { delay(6_000); viewModel.clearNotice() }
            GlassPanel(Modifier.align(Alignment.BottomCenter).padding(24.dp).width(760.dp)) { Text(msg, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}
