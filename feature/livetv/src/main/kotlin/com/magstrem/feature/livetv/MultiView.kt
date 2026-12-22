package com.magstrem.feature.livetv

import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.designsystem.requestWhenReady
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.data.media.WindowLink
import com.magstrem.core.data.media.WindowLinkFinder
import com.magstrem.core.playback.MultiViewAccounts
import com.magstrem.core.playback.MultiViewTitles
import com.magstrem.core.playback.WindowKind
import com.magstrem.data.mediaservers.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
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

/**
 * [channelId]: the channel for the first window (-1 for none). [more]: further channels to open in the next windows,
 * comma-separated ids (live games picked together). [title]: a film or episode for the first window instead (an encoded
 * MediaKey), started at [titleAtMs] when that is 0 or more, else at its saved place.
 */
@Serializable data class MultiViewRoute(val channelId: Long = -1, val more: String = "", val title: String = "", val titleAtMs: Long = -1)

/** What one window plays. */
sealed interface WindowContent {
    val kind: WindowKind
    val name: String

    data class Live(val channel: Channel) : WindowContent {
        override val kind get() = WindowKind.LIVE
        override val name get() = channel.name
    }

    data class Title(val item: MediaItem) : WindowContent {
        override val kind get() = WindowKind.TITLE
        override val name get() = MultiViewPicking.titleLine(item)
    }
}

/**
 * One window. A title's [link] is the copy playing and [spare] the ones still to fall back on, in order; while
 * [opening] is not 0 the window is looking for a link (and has no player yet).
 */
data class MultiViewWindow(
    val content: WindowContent?,
    val controller: LivePlayerController?,
    val heightCap: Int,
    val link: WindowLink? = null,
    val spare: List<WindowLink> = emptyList(),
    val opening: Long = 0,
) {
    val channel: Channel? get() = (content as? WindowContent.Live)?.channel
    val item: MediaItem? get() = (content as? WindowContent.Title)?.item

    /** The IPTV account (playlist) this window holds a stream of, or null. */
    val account: Long? get() = channel?.playlistId ?: (link as? WindowLink.Own)?.account
}

data class MultiViewUiState(
    val plan: MultiViewPlan? = null,
    val layout: MultiViewLayout = MultiViewLayout.SPLIT_2,
    val windows: List<MultiViewWindow> = emptyList(),
    val audioWindow: Int = 0,
    val channels: List<Channel> = emptyList(),
    val notice: String? = null,
)

/** The picker's films-and-series side: what is in progress, one search over channels and titles, and a series opened up. */
data class PickerTitles(
    val inProgress: List<ResumeEntry> = emptyList(),
    val query: String = "",
    val searching: Boolean = false,
    val channelHits: List<Channel> = emptyList(),
    val titleHits: List<MediaItem> = emptyList(),
    /** The series, then season, opened from a result; [children] are the last one's. Empty when nothing is open. */
    val path: List<MediaItem> = emptyList(),
    val children: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
)

/**
 * MultiView: up to the planner's ceiling of simultaneous windows, each a live channel or a film or episode. Every window
 * is a separate [LivePlayerController] (its own decoder and connection) with a resolution cap; only the audio window is
 * unmuted. A once-a-second check feeds [MultiViewFallback]: struggling windows step down in resolution, windows whose
 * decoder cannot start are closed (the player already tried FFmpeg first). Titles keep their place: it is saved to
 * Continue Watching every 10 s while they play, on pause, and when their window is changed, closed or left.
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
    private val library: LibraryRepository,
    private val progress: ProgressRepository,
    private val playlists: com.magstrem.core.data.PlaylistRepository,
    @param:ApplicationScope private val appScope: CoroutineScope,
    private val links: WindowLinkFinder,
) : ViewModel() {
    private val _state = MutableStateFlow(MultiViewUiState())
    val state: StateFlow<MultiViewUiState> = _state.asStateFlow()

    private val _titles = MutableStateFlow(PickerTitles())
    val titles: StateFlow<PickerTitles> = _titles.asStateFlow()
    private val searchQuery = MutableStateFlow("")

    /** Channels watched lately, most recent first, for the picker's Recent filter. */
    val recentIds: StateFlow<List<Long>> = channels.observeRecentChannels().map { list -> list.map { it.id } }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Channels with a live game on now (the sports matcher's board), for the Sports filter. */
    val liveSportIds: StateFlow<Set<Long>> = liveScoreboard.board.map { it.byChannel.keys }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptySet())
    private val fallback = MultiViewFallback()
    private val lastCounters = HashMap<Int, Pair<Int, Int>>()
    /** When each title player's place was last saved, and the ones already saved as finished. */
    private val savedAt = HashMap<LivePlayerController, Long>()
    private val finished = HashSet<LivePlayerController>()

    init {
        gate.acquire()
        val first = savedState.get<Long>("channelId") ?: -1
        val title = savedState.get<String>("title").orEmpty().let(MediaKey::decode)
        val titleAt = savedState.get<Long>("titleAtMs") ?: -1
        viewModelScope.launch {
            val start = channels.channel(first)
            // Opened from a film: the channels come from the playlist watched last (else the first one).
            val playlistId = start?.playlistId ?: runCatching { channels.observeRecentChannels().first().firstOrNull()?.playlistId ?: playlists.observe().first().firstOrNull()?.id }.getOrNull()
            if (start == null && title == null) return@launch
            val limit = playlistId?.let { limitOf(it) }
            // Films and series from add-ons and servers use none of the account's streams, so when there are any the
            // account's limit is checked window by window instead of capping the number of windows.
            val beyond = limit != null && runCatching { links.videoBeyondAccounts() }.getOrDefault(false)
            val profile = capabilities.read(runCatching { streamChoice.estimateKbps() }.getOrNull(), limit.takeUnless { beyond })
            val plan = MultiViewPlanner.plan(MultiViewPlanner.MAX_EXPERIMENTAL, profile)
            // Start at 2×2 when allowed; 3×3 is one Layout press away on capable devices.
            val layout = if (plan.windows >= 4) MultiViewLayout.GRID_4 else MultiViewLayout.SPLIT_2
            val list = playlistId?.let { runCatching { channels.zapList(it) }.getOrNull() }.orEmpty()
            _state.update {
                it.copy(plan = plan, layout = layout, channels = list, windows = List(minOf(layout.windows, plan.windows)) { MultiViewWindow(null, null, plan.maxHeightPerWindow) },
                    notice = plan.limits.firstOrNull()?.let { l -> "MultiView limited to ${plan.windows}: $l" }
                        ?: limit?.takeIf { beyond && it < minOf(layout.windows, plan.windows) }?.let(MultiViewAccounts::fewerStreams))
            }
            if (title != null) {
                runCatching { library.item(title) }.onSuccess { assignTitle(0, it, titleAt.takeIf { at -> at >= 0 }) }
                    .onFailure { _state.update { it.copy(notice = "That title could not be opened here") } }
            } else if (start != null) assign(0, start)
            // Games chosen together fill the next windows, as many as the plan allows.
            val more = savedState.get<String>("more").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
            more.take(_state.value.windows.size - 1).forEachIndexed { i, id -> channels.channel(id)?.let { assign(i + 1, it) } }
            monitor()
        }
        viewModelScope.launch {
            progress.observeContinueWatching(20).collect { list -> _titles.update { it.copy(inProgress = list) } }
        }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        viewModelScope.launch {
            // collectLatest drops a search still running when the viewer keeps typing.
            searchQuery.debounce(350).collectLatest { q ->
                if (q.trim().length < 2) {
                    _titles.update { it.copy(searching = false, channelHits = emptyList(), titleHits = emptyList()) }
                    return@collectLatest
                }
                _titles.update { it.copy(searching = true) }
                val ch = runCatching { channels.search(q, 20) }.getOrDefault(emptyList())
                _titles.update { it.copy(channelHits = ch) }
                // Media sources can be slow: channels show first, titles follow.
                val found = runCatching { library.search(q) }.getOrDefault(emptyList()).filter(MultiViewPicking::offered).take(40)
                _titles.update { it.copy(searching = false, titleHits = found) }
            }
        }
    }

    /** Opens [channel] in [index], replacing what was there. */
    fun assign(index: Int, channel: Channel) = viewModelScope.launch {
        val limit = limitOf(channel.playlistId)
        val s = _state.value
        val w = s.windows.getOrNull(index) ?: return@launch
        if (!MultiViewAccounts.roomFor(s.windows.map { it.account }, channel.playlistId, index, limit)) {
            _state.update { it.copy(notice = MultiViewAccounts.full(limit ?: 0)) }
            return@launch
        }
        persist(w, PlaybackState.STOPPED)
        w.controller?.release()
        // A title still looking for a link in this window stops looking.
        replace(index) { it.copy(opening = 0) }
        val c = newPlayer(index, w)
        val request = runCatching { channels.playbackRequest(channel.id) }.getOrElse { e ->
            _state.update { it.copy(notice = e.message ?: "Cannot open ${channel.name}") }
            c.release()
            replace(index) { it.copy(content = null, controller = null, link = null, spare = emptyList(), opening = 0) }
            return@launch
        }
        c.play(request)
        lastCounters.remove(index)
        replace(index) { it.copy(content = WindowContent.Live(channel), controller = c, link = null, spare = emptyList(), opening = 0) }
    }

    /**
     * Opens a film or episode in [index], at [startAtMs] when given, else where it was left (Continue Watching). The
     * copies to try come from [WindowLinkFinder]: for a title from the IPTV provider, an add-on link first, so the
     * account's streams stay free for live windows. [known]: copies already found (a refresh), tried in order.
     */
    fun assignTitle(index: Int, item: MediaItem, startAtMs: Long? = null, known: List<WindowLink>? = null) = viewModelScope.launch {
        val w = _state.value.windows.getOrNull(index) ?: return@launch
        persist(w, PlaybackState.STOPPED)
        w.controller?.release()
        val id = ++opened
        replace(index) { it.copy(content = WindowContent.Title(item), controller = null, link = null, spare = emptyList(), opening = id) }
        val candidates = known ?: runCatching { links.candidates(item) }.getOrNull()
        openFrom(id, item, candidates.orEmpty(), startAtMs, lookedUp = candidates != null)
    }

    /** Counts the windows' opening attempts; a window's [MultiViewWindow.opening] names the one it waits for. */
    private var opened = 0L

    /**
     * Plays the first of [candidates] that opens in the window waiting for [id] (wherever it has moved meanwhile), and
     * keeps the rest to fall back on. A provider copy is skipped while its account's streams are all in use.
     */
    private suspend fun openFrom(id: Long, item: MediaItem, candidates: List<WindowLink>, startAtMs: Long?, lookedUp: Boolean = true) {
        // Found nothing at all: only add-on links are wanted (Settings → Add-ons) and none plays here.
        var why: String? = if (candidates.isEmpty() && lookedUp) "No add-on link for ${item.title} plays here (links are set to add-ons only)" else null
        for ((n, link) in candidates.withIndex()) {
            val index = indexOfOpening(id) ?: return
            val account = (link as? WindowLink.Own)?.account
            if (account != null) {
                val limit = limitOf(account)
                if (!MultiViewAccounts.roomFor(_state.value.windows.map { it.account }, account, index, limit)) { why = MultiViewAccounts.full(limit ?: 0); continue }
            }
            val request = runCatching { links.request(link, item) }.getOrElse { e -> why = e.message ?: "Cannot open ${item.title}"; continue }
            val c = newPlayer(indexOfOpening(id) ?: return, _state.value.windows[indexOfOpening(id) ?: return])
            // The window may have moved (Make main window) or been given something else while the player was made.
            val at = indexOfOpening(id) ?: run { c.release(); return }
            c.setMaxVideoHeight(_state.value.windows[at].heightCap)
            c.setMuted(at != _state.value.audioWindow)
            c.play(if (startAtMs != null) request.copy(startPositionMs = startAtMs) else request)
            savedAt[c] = System.currentTimeMillis()
            lastCounters.remove(at)
            replace(at) { it.copy(controller = c, link = link, spare = candidates.drop(n + 1), opening = 0) }
            return
        }
        indexOfOpening(id)?.let { at -> replace(at) { it.copy(content = null, controller = null, link = null, spare = emptyList(), opening = 0) } }
        _state.update { it.copy(notice = why ?: "Cannot open ${item.title}") }
    }

    private fun indexOfOpening(id: Long): Int? = _state.value.windows.indexOfFirst { it.opening == id }.takeIf { it >= 0 }

    /** A title window moves on to its next copy (its link failed, or the viewer asked), keeping its place. */
    fun nextLink(index: Int) {
        val w = _state.value.windows.getOrNull(index) ?: return
        val item = w.item ?: return
        if (w.spare.isEmpty()) return
        val at = w.controller?.positionMs?.takeIf { it > 0 }
        assignTitle(index, item, at, w.spare)
    }

    /** Simultaneous streams each IPTV account allows, asked once per account (null: not known). */
    private val accountLimits = HashMap<Long, Int?>()

    private suspend fun limitOf(playlistId: Long): Int? {
        if (playlistId in accountLimits) return accountLimits[playlistId]
        return runCatching { channels.connectionLimit(playlistId) }.getOrNull().also { accountLimits[playlistId] = it }
    }

    /** A Continue Watching entry: the source's full item is fetched first (its stream needs more than the summary). */
    fun assignResume(index: Int, entry: ResumeEntry) = viewModelScope.launch {
        val item = runCatching { library.item(entry.key) }.getOrElse {
            _state.update { it.copy(notice = "Cannot open ${entry.title}") }
            return@launch
        }
        assignTitle(index, item)
    }

    private suspend fun newPlayer(index: Int, w: MultiViewWindow): LivePlayerController {
        val s = _state.value
        val c = factory.create(viewModelScope, settings.current().bufferProfile, PlayerOptions(FrameRateMode.OFF, vodDiskCache = false, audioFocus = false, memoryShare = s.windows.size))
        c.setMaxVideoHeight(w.heightCap)
        c.setMuted(index != s.audioWindow)
        return c
    }

    fun setAudio(index: Int) {
        _state.update { it.copy(audioWindow = index) }
        _state.value.windows.forEachIndexed { i, w -> w.controller?.setMuted(i != index) }
    }

    /** Pauses or plays a title window; a pause saves its place. Live windows do not pause. */
    fun togglePause(index: Int) {
        val w = _state.value.windows.getOrNull(index) ?: return
        val c = w.controller ?: return
        if (w.item == null) return
        val wasPlaying = c.isPlaying
        c.togglePause()
        if (wasPlaying) persist(w, PlaybackState.PAUSED)
    }

    /** Moves a title window's playhead; live windows do not seek. */
    fun seekBy(index: Int, deltaMs: Long) {
        val w = _state.value.windows.getOrNull(index) ?: return
        val c = w.controller ?: return
        if (w.item == null) return
        c.seekTo(MultiViewTitles.seekTarget(c.positionMs, deltaMs, c.durationMs))
    }

    /** Reopens a window: a channel reconnects, a title picks up where it was. */
    fun refresh(index: Int) {
        val w = _state.value.windows.getOrNull(index) ?: return
        when (val content = w.content) {
            is WindowContent.Live -> assign(index, content.channel)
            // The copy playing is opened again (then the rest); nothing is searched anew.
            is WindowContent.Title -> assignTitle(index, content.item, MultiViewTitles.refreshAt(w.controller?.positionMs ?: 0), listOfNotNull(w.link) + w.spare)
            null -> Unit
        }
    }

    /** Reconnects every live window; films and episodes keep playing untouched. */
    fun refreshLive() = MultiViewTitles.liveToRefresh(_state.value.windows.map { it.content?.kind }).forEach(::refresh)

    /** Swaps a window with the primary (largest) position, players and all; no re-tune needed. */
    fun makePrimary(index: Int) {
        if (index == 0) return
        _state.update { s ->
            val list = s.windows.toMutableList()
            val a = list[0]; list[0] = list[index]; list[index] = a
            s.copy(windows = list, audioWindow = when (s.audioWindow) { 0 -> index; index -> 0; else -> s.audioWindow })
        }
    }

    fun close(index: Int) = replace(index) { w ->
        persist(w, PlaybackState.STOPPED); w.controller?.release()
        w.copy(content = null, controller = null, link = null, spare = emptyList(), opening = 0)
    }

    fun cycleLayout() {
        val s = _state.value
        val plan = s.plan ?: return
        val options = MultiViewLayout.forWindows(plan.windows)
        val next = options[(options.indexOf(s.layout) + 1) % options.size]
        val count = minOf(next.windows, plan.windows)
        // Fewer windows than the plan's maximum can each use more resolution, within the device's decode limit.
        val height = minOf(MultiViewPlanner.heightFor(count), maxOf(plan.maxHeightPerWindow, MultiViewPlanner.heightFor(plan.windows)))
        val windows = s.windows.toMutableList()
        while (windows.size > count) windows.removeAt(windows.lastIndex).let { persist(it, PlaybackState.STOPPED); it.controller?.release() }
        while (windows.size < count) windows += MultiViewWindow(null, null, height)
        windows.forEachIndexed { i, w -> w.controller?.setMaxVideoHeight(height); windows[i] = w.copy(heightCap = height) }
        _state.update { it.copy(layout = next, windows = windows, audioWindow = it.audioWindow.coerceAtMost(count - 1)) }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    // ---- The picker's films and series ----

    fun search(query: String) {
        _titles.update { it.copy(query = query) }
        searchQuery.value = query
    }

    private val childrenOf = HashMap<MediaKey, List<MediaItem>>()

    /** Opens a series to its seasons, or a season to its episodes. */
    fun open(item: MediaItem) {
        _titles.update { it.copy(path = it.path + item, children = childrenOf[item.key].orEmpty(), loading = item.key !in childrenOf) }
        if (item.key in childrenOf) return
        viewModelScope.launch {
            val kids = MultiViewPicking.ordered(runCatching { library.children(item) }.getOrDefault(emptyList()).filter(MultiViewPicking::offered))
            childrenOf[item.key] = kids
            _titles.update { if (it.path.lastOrNull()?.key == item.key) it.copy(children = kids, loading = false) else it }
        }
    }

    /** One level up from an opened series or season; false when nothing is open. */
    fun browseUp(): Boolean {
        val path = _titles.value.path
        if (path.isEmpty()) return false
        val up = path.dropLast(1)
        _titles.update { it.copy(path = up, children = up.lastOrNull()?.let { p -> childrenOf[p.key] }.orEmpty(), loading = false) }
        return true
    }

    fun closeBrowse() = _titles.update { it.copy(path = emptyList(), children = emptyList(), loading = false) }

    /**
     * Saves a title window's place, on the application scope so it lands even as the window or the screen closes. Read
     * before the player is released; nothing is saved before the title has started (that would wipe its old place).
     */
    private fun persist(w: MultiViewWindow, state: PlaybackState) {
        val item = w.item ?: return
        val c = w.controller ?: return
        val position = c.positionMs
        if (position <= 0) return
        val duration = c.durationMs ?: item.runtimeMs
        savedAt[c] = System.currentTimeMillis()
        appScope.launch { runCatching { progress.save(item, position, duration, state) } }
    }

    private fun replace(index: Int, f: (MultiViewWindow) -> MultiViewWindow) =
        _state.update { s -> s.copy(windows = s.windows.mapIndexed { i, w -> if (i == index) f(w) else w }) }

    private suspend fun monitor() {
        while (true) {
            delay(1_000)
            val windows = _state.value.windows
            val now = System.currentTimeMillis()
            windows.forEach { w ->
                val c = w.controller ?: return@forEach
                if (w.item == null) return@forEach
                if (c.isPlaying && MultiViewTitles.dueForSave(savedAt[c] ?: 0, now)) persist(w, PlaybackState.PROGRESS)
                if (c.state.value.phase == PlaybackPhase.ENDED && finished.add(c)) persist(w, PlaybackState.STOPPED)
            }
            // A title whose link failed moves on to its next copy (another add-on link, then the provider's).
            windows.forEachIndexed { i, w ->
                if (w.item != null && w.spare.isNotEmpty() && w.controller?.state?.value?.phase == PlaybackPhase.ERROR) nextLink(i)
            }
            val stats = _state.value.windows.mapIndexedNotNull { i, w ->
                val c = w.controller ?: return@mapIndexedNotNull null
                val (rendered, dropped) = c.videoFrameCounters()
                val (pr, pd) = lastCounters[i] ?: (rendered to dropped)
                lastCounters[i] = rendered to dropped
                val st = c.state.value
                MultiViewFallback.WindowStats(i, st.phase == PlaybackPhase.ERROR && st.errorKind == PlaybackErrorKind.UNSUPPORTED_FORMAT, dropped - pd, rendered - pr, w.heightCap)
            }
            for (a in fallback.onTick(stats)) when (a) {
                is MultiViewFallback.Action.LowerResolution -> {
                    _state.value.windows.getOrNull(a.window)?.controller?.setMaxVideoHeight(a.height)
                    replace(a.window) { it.copy(heightCap = a.height) }
                }
                is MultiViewFallback.Action.CloseWindow -> { close(a.window); _state.update { it.copy(notice = a.reason) } }
            }
        }
    }

    override fun onCleared() {
        _state.value.windows.forEach { persist(it, PlaybackState.STOPPED); it.controller?.release() }
        gate.release()
    }
}

/** A title window's playhead, read from its player a few times a second while this is on screen. */
private data class Playhead(val positionMs: Long = 0, val durationMs: Long? = null, val playing: Boolean = false)

@Composable
private fun rememberPlayhead(controller: LivePlayerController?, listedMs: Long? = null): Playhead {
    var head by remember(controller) { mutableStateOf(Playhead()) }
    LaunchedEffect(controller, listedMs) {
        while (controller != null) {
            // Until the file's own length is known (still loading), the title's listed runtime stands in.
            head = Playhead(controller.positionMs, controller.durationMs ?: listedMs, controller.isPlaying)
            delay(250)
        }
    }
    return head
}

@Composable
fun MultiViewScreen(onExit: () -> Unit, viewModel: MultiViewViewModel = hiltViewModel()) {
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    val s by viewModel.state.collectAsStateWithLifecycle()
    val titles by viewModel.titles.collectAsStateWithLifecycle()
    val recentIds by viewModel.recentIds.collectAsStateWithLifecycle()
    val liveIds by viewModel.liveSportIds.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<Int?>(null) }
    var actionsFor by remember { mutableStateOf<Int?>(null) }
    var focused by remember { mutableIntStateOf(0) }
    val cellFocus = remember(s.windows.size) { List(s.windows.size) { FocusRequester() } }
    // Focus goes back to the window last on (after the picker or a window's menu closes).
    fun focusWindow() { runCatching { cellFocus.getOrNull(focused.coerceAtMost(cellFocus.lastIndex))?.requestFocus() } }
    fun closePicker() { picking = null; viewModel.closeBrowse() }
    // The buttons (Layout, Refresh live, Exit) sit in a bar over the top of the windows. Floating inside a window's area,
    // the remote could never reach them (nothing lies "above" the top windows), so the bar opens on demand: Up from a
    // window in the top row, or the remote's Menu key, opens it with the cursor on Layout; Down or Back closes it and
    // the cursor returns to the window. It also shows for a few seconds on opening MultiView, so it is found.
    // A held OK opens a window's options (long press), and the cursor moves onto their first button while the key is
    // still down: the remote's repeats and the release would press "Change channel" at once. Until OK is let go,
    // OK is ignored. (Only when OK is really held: a long press from accessibility services sends no key at all.)
    var holdingOk by remember { mutableStateOf(false) }
    val okDown = remember { booleanArrayOf(false) }
    var barOpen by remember { mutableStateOf(false) }
    var barPeek by remember { mutableStateOf(true) }
    var barHadFocus by remember { mutableStateOf(false) }
    val barFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(BAR_PEEK_MS); barPeek = false }
    LaunchedEffect(barOpen) { if (barOpen) barFocus.requestWhenReady() }
    fun closeBar() { barOpen = false; barPeek = false; focusWindow() }
    // Back closes one layer at a time, on the key path ahead of navigation (see BackKey.kt): an opened series first.
    fun onBack(): Boolean {
        when {
            picking != null -> if (!viewModel.browseUp()) closePicker()
            actionsFor != null -> actionsFor = null
            barOpen -> closeBar()
            else -> onExit()
        }
        return true
    }
    BackHandler { onBack() }
    // A new layout can add or remove windows: the cursor goes to a window, unless it is on the bar (Layout pressed again
    // and again, watching the windows change under it).
    LaunchedEffect(s.windows.size) { if (!barOpen) focusWindow() }
    // Closing the picker (pick, Left, Back) or a window's menu gives focus back to that window.
    LaunchedEffect(picking, actionsFor) { if (picking == null && actionsFor == null) focusWindow() }
    Box(
        Modifier.fillMaxSize().background(Color.Black).onBackKey(::onBack)
            .onPreviewKeyEvent { e ->
                if (!e.isOk()) return@onPreviewKeyEvent false
                val up = e.type == KeyEventType.KeyUp
                if (holdingOk) { if (up) { holdingOk = false; okDown[0] = false }; return@onPreviewKeyEvent true }
                okDown[0] = !up
                false
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cells = s.layout.cells()
            s.windows.forEachIndexed { i, w ->
                val cell = cells.getOrNull(i) ?: return@forEachIndexed
                // The highest windows (side by side sit mid-screen, so not only those at the very top).
                val topRow = cell.y <= cells.take(s.windows.size).minOf { it.y } + 0.01f
                Box(Modifier.offset(maxWidth * cell.x, maxHeight * cell.y).size(maxWidth * cell.w, maxHeight * cell.h).padding(2.dp)) {
                    w.controller?.let { c -> PlayerVideoSurface(c.player, Modifier.fillMaxSize(), overlay = s.layout == MultiViewLayout.PIP_2 && i == 1) }
                    val accent = LocalMagAccent.current.color
                    androidx.tv.material3.Surface(
                        onClick = { if (w.content == null) picking = i else viewModel.setAudio(i) },
                        onLongClick = { holdingOk = okDown[0]; actionsFor = i },
                        modifier = Modifier.fillMaxSize().then(cellFocus.getOrNull(i)?.let { Modifier.focusRequester(it) } ?: Modifier)
                            .onFocusChanged { if (it.isFocused) focused = i }
                            // A film or episode answers the remote's play keys while its window has focus.
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown && ((e.key == Key.DirectionUp && topRow) || e.key == Key.Menu)) { barOpen = true; true }
                                else if (e.type != KeyEventType.KeyDown || w.item == null) false
                                else when (e.key) {
                                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { viewModel.togglePause(i); true }
                                    Key.MediaFastForward -> { viewModel.seekBy(i, skip.longMs); true }
                                    Key.MediaRewind -> { viewModel.seekBy(i, -skip.longMs); true }
                                    else -> false
                                }
                            }
                            .border(if (i == s.audioWindow && w.content != null) 2.dp else 0.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(3.dp)),
                        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(3.dp)),
                        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
                            containerColor = if (w.content == null) MagColors.Surface else Color.Transparent,
                            focusedContainerColor = if (w.content == null) MagColors.SurfaceRaised else Color.Transparent,
                        ),
                        border = androidx.tv.material3.ClickableSurfaceDefaults.border(
                            focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(4.dp, accent)),
                        ),
                        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    ) {
                        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = if (w.content == null) Arrangement.Center else Arrangement.Bottom, horizontalAlignment = if (w.content == null) Alignment.CenterHorizontally else Alignment.Start) {
                            if (w.content == null) {
                                Text("+ Add a channel or film", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                                if (focused == i && topRow && !barOpen) Text(BAR_HINT, style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 6.dp))
                            }
                            else if (w.opening != 0L) Text(
                                "Finding a link for ${w.content.name}…", style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.background(MagColors.scrim(0.67f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            else if (focused == i) {
                                if (topRow && !barOpen) Text(
                                    BAR_HINT, style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(bottom = 6.dp).background(MagColors.scrim(0.67f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                Row(
                                    Modifier.background(MagColors.scrim(0.67f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (i == s.audioWindow) androidx.tv.material3.Icon(MagIcons.Speaker, contentDescription = "Sound on", tint = MagColors.Text, modifier = Modifier.size(16.dp))
                                    Text(
                                        w.content.name + ". OK: sound, hold OK: options",
                                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                // A title shows how far through it is, under its name.
                                w.item?.let { title ->
                                    val head = rememberPlayhead(w.controller, title.runtimeMs)
                                    ProgressLine(MultiViewTitles.fraction(head.positionMs, head.durationMs), Modifier.padding(top = 6.dp), height = 4.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
        // The bar of buttons, top centre on a dark band so it reads over any picture. It gives way to the picker and a
        // window's menu.
        if (picking == null && actionsFor == null && (barOpen || barPeek)) Row(
            Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                .background(MagColors.scrim(0.8f), RoundedCornerShape(4.dp)).padding(horizontal = 14.dp, vertical = 10.dp)
                .onFocusChanged { f -> if (f.hasFocus) barHadFocus = true else if (barHadFocus) { barHadFocus = false; barOpen = false; barPeek = false } }
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { closeBar(); true } else false }
                .tvRowGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            MagButton("Layout: ${s.layout.label}", viewModel::cycleLayout, Modifier.focusRequester(barFocus))
            // Live windows reconnect; films and episodes are not touched.
            if (s.windows.any { it.content is WindowContent.Live }) MagButton("Refresh live", { viewModel.refreshLive() })
            MagButton("Exit", onExit)
            if (!barOpen) Text(BAR_HINT, style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
        }
        picking?.let { index ->
            MultiViewPicker(
                s.channels, onPick = { ch -> viewModel.assign(index, ch); closePicker() }, onClose = ::closePicker,
                modifier = Modifier.align(Alignment.CenterEnd),
                recentIds = recentIds, liveSportIds = liveIds,
                titles = titles,
                onPickTitle = { item -> viewModel.assignTitle(index, item); closePicker() },
                onResume = { entry -> viewModel.assignResume(index, entry); closePicker() },
                onOpen = viewModel::open, onUp = { if (!viewModel.browseUp()) closePicker() }, onSearch = viewModel::search,
            )
        }
        actionsFor?.let { index ->
            val w = s.windows.getOrNull(index)
            GlassPanel(Modifier.align(Alignment.Center).width(520.dp)) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(w?.content?.name ?: "Window ${index + 1}", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    when (w?.content) {
                        is WindowContent.Title -> {
                            TitleControls(
                                w.controller, w.item?.runtimeMs, focus,
                                onSeek = { viewModel.seekBy(index, it) }, onToggle = { viewModel.togglePause(index) },
                            )
                            // Which copy plays: an add-on link leaves the IPTV account's streams to the live windows.
                            Text(w.link?.label ?: "Finding a link…", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                        }
                        is WindowContent.Live -> Text("Live, seeking is off", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                        null -> Unit
                    }
                    val title = w?.content is WindowContent.Title
                    MagButton(if (title) "Change title" else "Change channel", { picking = index; actionsFor = null }, Modifier.fillMaxWidth().then(if (title) Modifier else Modifier.focusRequester(focus)))
                    if (w?.content != null) MagButton(
                        if (title) "Refresh (keeps your place)" else "Refresh window", { viewModel.refresh(index); actionsFor = null }, Modifier.fillMaxWidth(),
                    )
                    // The next copy found for the title (another add-on link, or the provider's), at the same place.
                    if (title && w.spare.isNotEmpty()) MagButton(
                        "Try another link (${w.spare.size} more)", { viewModel.nextLink(index); actionsFor = null }, Modifier.fillMaxWidth(),
                    )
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

/** OK on a remote: the centre key, Enter or the number pad's Enter. */
private fun androidx.compose.ui.input.key.KeyEvent.isOk(): Boolean = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

/** How the bar of buttons is reached, shown on a focused top-row window (and on the bar while it shows by itself). */
private const val BAR_HINT = "Up: layout, refresh, exit"

/** How long the bar shows by itself when MultiView opens, so the viewer sees it exists. */
private const val BAR_PEEK_MS = 6_000L

/** A film or episode in the window menu: how far through it is, then the short skip back, Pause / Play and the short skip forward. */
@Composable
private fun TitleControls(controller: LivePlayerController?, listedMs: Long?, playFocus: FocusRequester, onSeek: (Long) -> Unit, onToggle: () -> Unit) {
    val head = rememberPlayhead(controller, listedMs)
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ProgressLine(MultiViewTitles.fraction(head.positionMs, head.durationMs), height = 5.dp)
        Row(Modifier.fillMaxWidth()) {
            Text(MultiViewTitles.clock(head.positionMs), style = MaterialTheme.typography.labelLarge, color = MagColors.Text)
            Box(Modifier.weight(1f))
            Text(head.durationMs?.let(MultiViewTitles::clock).orEmpty(), style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
        }
        // A plain row (no focus restorer): the menu opens on Pause / Play, not on the row's first button.
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MagButton("−" + com.magstrem.core.model.SkipSteps.label(skip.shortSeconds), { onSeek(-skip.shortMs) })
            MagButton(if (head.playing) "Pause" else "Play", onToggle, Modifier.focusRequester(playFocus))
            MagButton("+" + com.magstrem.core.model.SkipSteps.label(skip.shortSeconds), { onSeek(skip.shortMs) })
        }
    }
}
