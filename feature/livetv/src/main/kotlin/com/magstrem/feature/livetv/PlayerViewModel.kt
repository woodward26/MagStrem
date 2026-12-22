package com.magstrem.feature.livetv

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.model.frameRate
import com.magstrem.core.common.ChannelZapper
import com.magstrem.core.common.NumericChannelInput
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.StreamHealthRepository
import com.magstrem.core.data.sports.SportsRepository
import com.magstrem.core.data.recording.TimeshiftSession
import com.magstrem.core.data.recording.TimeshiftState
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.NowNext
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.TrackOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LiveUiState(
    /** A locked channel waiting for the PIN (parental locks); null when nothing asks. */
    val lockedChannel: Channel? = null,
    /** What the PIN pad says after a wrong try. */
    val lockError: String? = null,
    val channel: Channel? = null,
    val variants: List<Channel> = emptyList(),
    /** The same channel in the viewer's other playlists, with each playlist's name (the Sources panel). */
    val otherSources: List<Pair<Channel, String>> = emptyList(),
    val nowNext: NowNext = NowNext(null, null),
    val numericPending: String? = null,
    val numericNotFound: Int? = null,
    val message: String? = null,
    /** Non-error notice, e.g. "Switched to backup version". */
    val notice: String? = null,
    val showStreamInfo: Boolean = true,
    /** Increments on every tune so the UI can show the zap banner. */
    val tuneCount: Int = 0,
    val subtitleStyle: com.magstrem.core.model.SubtitleStyle = com.magstrem.core.model.SubtitleStyle(),
    val afr: com.magstrem.core.model.FrameRatePrefs = com.magstrem.core.model.FrameRatePrefs(),
    val pictureMode: com.magstrem.core.model.PictureMode = com.magstrem.core.model.PictureMode.FIT,
    /** Spoiler-free: no score anywhere in the player. */
    val hideScores: Boolean = false,
    /** Pinned version (remote id) for the current logical channel, if any. */
    val pinnedRemoteId: String? = null,
    /** Learned throughput for the current network kind (kbit/s), null until measured. */
    val throughputKbps: Long? = null,
    val networkKind: String? = null,
)

/** A game on now and the channel it is on (null when none of the viewer's channels carries it). */
data class LiveGame(val fixture: com.magstrem.core.model.Fixture, val channel: com.magstrem.core.model.ChannelSuggestion?)

/** The game on the channel being watched, and the viewer's other channels showing it. */
data class ThisGame(val fixture: com.magstrem.core.model.Fixture, val others: List<com.magstrem.core.model.ChannelSuggestion>)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val health: StreamHealthRepository,
    private val settings: SettingsRepository,
    private val factory: LivePlayerFactory,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
    private val gate: PlaybackGate,
    private val sports: SportsRepository,
    private val timeshift: TimeshiftSession,
    private val recordings: com.magstrem.core.data.recording.RecordingRepository,
    private val recordingEngine: com.magstrem.core.data.recording.RecordingEngine,
    private val liveScoreboard: com.magstrem.core.data.sports.LiveScoreboard,
    private val streamChoice: com.magstrem.core.data.StreamChoice,
    private val failedVersions: com.magstrem.core.data.FailedVersions,
    private val watchHistory: com.magstrem.core.data.WatchHistoryRepository,
    private val captionProviders: com.magstrem.core.data.CaptionProviders,
    private val playlists: com.magstrem.core.data.PlaylistRepository,
    remoteCommands: com.magstrem.core.data.RemoteCommands,
    @param:com.magstrem.core.common.ApplicationScope private val appScope: kotlinx.coroutines.CoroutineScope,
    private val parental: com.magstrem.core.data.ParentalLocks,
    private val developer: com.magstrem.core.data.DeveloperOptions,
    private val logos: com.magstrem.core.data.sports.TeamLogoResolver,
) : ViewModel() {
    /** Current viewing session, for local recommendations (written when the channel changes or the player stops). */
    private var session: Pair<Channel, Long>? = null

    private fun flushSession() {
        val (ch, started) = session ?: return
        session = null
        val duration = System.currentTimeMillis() - started
        appScope.launch { runCatching { watchHistory.recordChannel(ch, started, duration) } }
    }
    private val _notice = MutableStateFlow<String?>(null)
    /** Short confirmation shown over the player (e.g. after pressing Record). */
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun clearNotice() { _notice.value = null }

    /** Records from the player's own connection (see [LiveTapRecorder]); app-scoped so the guide preview keeps it. */
    private val tapRecorder = LiveTapRecorder(recordings, appScope).also { r -> r.onEnded = { msg -> _notice.value = msg } }
    /** The recording being written from this player, for the REC indicator; null when none. */
    val recording: StateFlow<LiveTapRecorder.Active?> = tapRecorder.active

    /**
     * Record in the player. A direct stream (MPEG-TS) is recorded from the bytes the player already reads: no second
     * connection. Pressed again it stops. Streams the player cannot hand over (HLS, DASH, DRM) fall back to a DVR
     * recording on its own connection, with a warning.
     */
    fun recordCurrent() {
        val ch = _ui.value.channel ?: return
        val programme = _ui.value.nowNext.now
        viewModelScope.launch {
            if (tapRecorder.active.value != null) { tapRecorder.stop(); return@launch }
            val c = _controller.value
            if (c != null && c.request?.channelId == ch.id && !timeshiftSwitched) {
                tapRecorder.start(c, ch, programme)?.let { _notice.value = it; return@launch }
            }
            val result = if (programme != null) recordings.schedule(ch, programme) else recordings.recordNow(ch, null, minutes = 60)
            _notice.value = when (result) {
                is com.magstrem.core.model.ScheduleResult.Scheduled ->
                    "Recording \"${result.recording.title}\". This stream cannot be recorded from the player, so the recording opens its own connection; once it has the stream, the player watches from it and closes its own. If your provider allows only one stream, the recording may not start."
                is com.magstrem.core.model.ScheduleResult.AlreadyScheduled -> "Already recording"
                is com.magstrem.core.model.ScheduleResult.Rejected -> result.reason
            }
        }
    }

    val timeshiftState: StateFlow<TimeshiftState> = timeshift.state
    private var timeshiftMinutes = 0
    private var timeshiftSwitched = false
    private val _scoreboard = MutableStateFlow<FixtureDetail?>(null)
    /** Live score for the match the guide says is on this channel; null when none or disabled. */
    val scoreboard: StateFlow<FixtureDetail?> = _scoreboard.asStateFlow()
    /** The viewer pinned the score so it stays up while watching. Off by default: the picture comes first. */
    private val _scoresVisible = MutableStateFlow(false)
    val scoresVisible: StateFlow<Boolean> = _scoresVisible.asStateFlow()
    private var scoreJob: Job? = null

    private val _controller = MutableStateFlow<LivePlayerController?>(null)
    val controller: StateFlow<LivePlayerController?> = _controller.asStateFlow()

    /**
     * The player handed back to the guide (owned by the guide now, never released here). The full-screen picture
     * keeps showing it until this screen is gone, so the guide's window takes the decoder over directly.
     */
    private val _handedBack = MutableStateFlow<LivePlayerController?>(null)
    val handedBack: StateFlow<LivePlayerController?> = _handedBack.asStateFlow()

    val playerState: StateFlow<PlayerState> = _controller
        .flatMapLatest { it?.state ?: flowOf(PlayerState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerState())

    private val _ui = MutableStateFlow(LiveUiState())
    val ui: StateFlow<LiveUiState> = _ui.asStateFlow()

    /** Logical channels when variant grouping is on, otherwise one entry per stream. */
    private var zapList: List<LogicalChannel> = emptyList()
    private val numeric = NumericChannelInput(maxDigits = 4)
    private var numericJob: Job? = null
    private var tuneJob: Job? = null
    private var guideJob: Job? = null
    private var numericTimeoutMs = 1_500L
    private var autoFailover = true

    /** The player was taken over from a preview that is already playing the first channel. */
    private var adopted = false

    /** Variants already tried for the current logical channel (failover never loops). */
    private val triedVariants = mutableSetOf<Long>()

    /** Versions that failed since the viewer last picked a channel; remembered once another one plays ([failedVersions]). */
    private val failedHere = mutableSetOf<Long>()

    /** Moves to another of the playlist's servers since the viewer last picked a channel (each server tried once). */
    private var serverSwitches = 0
    private val prefetched = HashMap<Long, Pair<Long, PlaybackRequest>>()

    init {
        gate.acquire()
        val channelId = savedState.get<Long>("channelId") ?: -1L
        // OK on the channel already in a preview: keep that player and its connection instead of tuning again. Taken
        // here, before the first frame of this screen, so full screen claims the app's one picture with the very player
        // the window shows: the picture only grows, its surface stays, and it never stops.
        val taken = handoff.take(channelId)
        if (taken != null) { adopted = true; _controller.value = taken }
        // Dispatched, not run in place: when every read below answers at once (settings cached, the database quick) the
        // body would otherwise reach the fields declared further down this class before the constructor has set them.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val prefs = settings.current()
            lowLatencyChannels = settings.lowLatencyChannels.first()
            numericTimeoutMs = prefs.numericEntryTimeoutMs
            autoFailover = prefs.autoFailover
            timeshiftMinutes = prefs.timeshiftMinutes
            _ui.update { it.copy(showStreamInfo = prefs.showStreamInfo) }
            _ui.update { it.copy(subtitleStyle = prefs.subtitleStyle, afr = prefs.frameRate(live = true), pictureMode = prefs.pictureMode, hideScores = prefs.hideScores) }
            captionDelay = prefs.captions.delaySeconds * 1_000L
            _controller.value = (
                taken?.also { it.useFullScreen(prefs.frameRateMode, newSurface = !handoff.sharedSurface) }
                    ?: factory.createDetached(prefs.bufferProfile, com.magstrem.core.player.PlayerOptions(prefs.frameRateMode, vodDiskCache = false, tunneling = prefs.tunneledPlayback, softwareAudio = prefs.softwareAudioDecoder))
                ).also {
                    it.setAudioDelayMs(prefs.audioDelayMs)
                    it.setLanguagePreferences(prefs.preferredAudioLanguage, prefs.preferredSubtitleLanguage)
                }
            val channel = channels.channel(channelId)
            if (channel == null) {
                _ui.update { it.copy(message = "This channel is no longer available.") }
                return@launch
            }
            zapList = (if (prefs.groupVariants) channels.logicalZapList(channel.playlistId)
            else channels.zapList(channel.playlistId).map { LogicalChannel(it, listOf(it)) })
                // Zapping skips channels the background check found dead (the one asked for always stays).
                .filter { lc -> !prefs.hideDeadChannels || lc.variants.any { it.health?.offline != true || it.id == channel.id } }
            groupVariants = prefs.groupVariants
            hideOffline = prefs.hideDeadChannels
            playlistChannelIds.value = zapList.flatMapTo(HashSet()) { lc -> lc.variants.map { it.id } }
            tune(channel, userInitiated = true)
        }
        observePlayback()
        sampleThroughput()
    }

    private fun observePlayback() {
        viewModelScope.launch {
            playerState.distinctUntilChangedBy { it.decoderNotice }.collect { s -> s.decoderNotice?.let { _notice.value = it } }
        }
        viewModelScope.launch {
            // An error (404, 403, timeout …) or a stream that stops sending: a backup source, when there is one. The
            // stall wait restarts on every phase change, so a stream that recovers by itself is left alone.
            // Keyed on the channel too: a stream already failed when the player took it over (from the guide's preview)
            // is acted on once the channel is known.
            kotlinx.coroutines.flow.combine(playerState.map { it.phase }, _ui.map { it.channel?.id }) { phase, ch -> phase to ch }
                .distinctUntilChanged().collectLatest { (phase, ch) ->
                    if (!autoFailover || ch == null) return@collectLatest
                    if (phase == PlaybackPhase.ERROR) { failover(); return@collectLatest }
                    val wait = BackupSources.patience(phase) ?: return@collectLatest
                    delay(wait)
                    if (playerState.value.phase == phase && _ui.value.channel?.id == ch) failover()
                }
        }
        viewModelScope.launch {
            playerState.distinctUntilChangedBy { it.lastStartupMs to it.video?.shortLabel }.collect { s ->
                val ch = _ui.value.channel ?: return@collect
                if (s.channelId == ch.id && s.lastStartupMs != null) failedVersions.worked(ch.id, failedHere.toSet())
                if (s.channelId == ch.id && s.lastStartupMs != null) runCatching { health.recordPlayback(ch, s.video?.shortLabel, s.lastStartupMs) }
                if (s.channelId == ch.id && s.lastStartupMs != null) runCatching { sports.played(ch.id) }
            }
        }
    }

    fun channelUp() = step(+1)
    fun channelDown() = step(-1)

    private fun currentLogicalIndex(): Int {
        val id = _ui.value.channel?.id ?: return -1
        return zapList.indexOfFirst { lc -> lc.variants.any { it.id == id } }
    }

    private var lastStepAt = Long.MIN_VALUE / 2

    /**
     * CH+/CH−. A single press tunes at once. Presses that follow within [ZAP_BURST_MS] (a held or hammered
     * button) move the banner straight away but open the stream only once the presses stop for [ZAP_SETTLE_MS],
     * so surfing past ten channels opens one stream, not ten (which also matters to one-stream accounts).
     */
    private fun step(delta: Int) {
        if (zapList.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        val settle = now - lastStepAt < ZAP_BURST_MS
        lastStepAt = now
        val current = zapList.getOrNull(currentLogicalIndex())
        val target = ChannelZapper.step(zapList, current, delta) ?: return
        if (target.variants.size <= 1) { tune(target.primary, userInitiated = true, settle = settle); return }
        // Pinned version, else the best one the connection can carry.
        viewModelScope.launch { tune(runCatching { streamChoice.choose(target) }.getOrDefault(target.primary), userInitiated = true, settle = settle) }
    }

    /** Learns link throughput from segmented streams (HLS/DASH downloads burst at link speed). */
    private fun sampleThroughput() = viewModelScope.launch {
        while (true) {
            delay(30_000)
            val s = playerState.value
            val url = lastRequestUrl ?: continue
            val path = url.substringBefore('?').lowercase()
            if (s.phase == PlaybackPhase.PLAYING && (path.endsWith(".m3u8") || path.endsWith(".mpd"))) s.bandwidthKbps?.let { streamChoice.recordThroughput(it) }
        }
    }

    private var lastRequestUrl: String? = null
    /** Channels the viewer marked "low latency" (`playlistId:remoteId`). */
    private var lowLatencyChannels: Set<String> = emptySet()
    private fun lowLatencyKey(c: Channel) = "${c.playlistId}:${c.remoteId}"

    /** Pins (or unpins) a version so this channel always opens with it. */
    fun togglePin(variant: Channel) = viewModelScope.launch {
        val pinned = streamChoice.pinnedRemoteId(variant) == variant.remoteId
        streamChoice.setPinned(variant, !pinned)
        refreshVersionInfo(variant)
    }

    private suspend fun refreshVersionInfo(channel: Channel) {
        val pinned = streamChoice.pinnedRemoteId(channel)
        val estimate = streamChoice.estimateKbps()
        _ui.update { it.copy(pinnedRemoteId = pinned, throughputKbps = estimate, networkKind = streamChoice.networkKind()) }
    }

    /** Remapped remote buttons pressed while this player is on screen. */
    val remoteActions: kotlinx.coroutines.flow.SharedFlow<com.magstrem.core.model.RemoteAction> = remoteCommands.actions

    /** The programme on now from its start, as a catch-up item, when the channel's archive covers it. */
    fun startOverKey(): String? {
        val ch = _ui.value.channel ?: return null
        val now = _ui.value.nowNext.now ?: return null
        if (!com.magstrem.core.playback.Catchup.available(ch.catchupDays, now.startMillis, System.currentTimeMillis())) return null
        return com.magstrem.core.model.MediaKey.catchup(ch.playlistId, ch.remoteId, now.startMillis, now.stopMillis).encode()
    }

    /** The channel watched before the current one, for "previous channel". */
    private var previousChannel: Channel? = null

    /** Channels a spoken "play …" can tune to: this playlist's, by their shown name. */
    fun voiceChannels(): List<com.magstrem.core.model.VoiceChannel> = zapList.map { com.magstrem.core.model.VoiceChannel(it.primary.id, it.primary.name) }

    /** Tunes to a channel picked by voice (or from the "which one?" list). */
    fun tuneById(id: Long) {
        zapList.firstOrNull { lc -> lc.variants.any { it.id == id } }?.let { lc -> tune(lc.variants.firstOrNull { it.id == id } ?: lc.primary, userInitiated = true) }
    }

    /** A spoken player command. Stop is the screen's to do (it leaves the player). */
    fun voiceAction(a: com.magstrem.core.model.PlayerActionType) {
        val c = _controller.value
        when (a) {
            com.magstrem.core.model.PlayerActionType.PAUSE -> c?.pause()
            com.magstrem.core.model.PlayerActionType.PLAY -> if (c?.player?.isPlaying == false) c.togglePause()
            com.magstrem.core.model.PlayerActionType.NEXT_CHANNEL -> channelUp()
            com.magstrem.core.model.PlayerActionType.PREVIOUS_CHANNEL -> channelDown()
            com.magstrem.core.model.PlayerActionType.FORWARD_30 -> seekBy(30_000)
            com.magstrem.core.model.PlayerActionType.BACK_30 -> seekBy(-30_000)
            com.magstrem.core.model.PlayerActionType.GO_LIVE -> goLive()
            com.magstrem.core.model.PlayerActionType.STOP -> Unit
        }
    }

    /** Back to the channel watched before this one (and again to return): the classic "Last" button. */
    fun previousChannel() { previousChannel?.let { tune(it, userInitiated = true) } }

    private fun tune(channel: Channel, userInitiated: Boolean, notice: String? = null, settle: Boolean = false) {
        // For the crash log: what was playing (id only in the log; the name is shown only in the resume offer).
        com.magstrem.core.common.Breadcrumbs.playing = channel.id to channel.name
        com.magstrem.core.common.Breadcrumbs.add("tune channel=${channel.id}")
        _ui.value.channel?.takeIf { it.id != channel.id && userInitiated }?.let { previousChannel = it }
        handoff.noteFullScreenChannel(channel.id)
        tuneJob?.cancel()
        flushSession()
        session = channel to System.currentTimeMillis()
        if (userInitiated) { triedVariants.clear(); failedHere.clear(); serverSwitches = 0 }
        triedVariants += channel.id
        _ui.update { it.copy(channel = channel, nowNext = NowNext(null, null), message = null, notice = notice, tuneCount = it.tuneCount + 1) }
        tuneJob = viewModelScope.launch {
            if (settle) delay(ZAP_SETTLE_MS) // cancelled by the next press; the banner already shows this channel
            // A prefetched request was made before the lock check: locked channels always go through the repository.
            val request = ((if (parental.isLocked(channel)) null else cachedRequest(channel.id)) ?: runCatching { channels.playbackRequest(channel.id) }.getOrElse { e ->
                if (e is com.magstrem.core.data.ChannelLockedException) {
                    // Stop whatever played before: a locked channel shows nothing, not the previous picture.
                    _controller.value?.suspendPlayback()
                    _ui.update { it.copy(lockedChannel = channel, lockError = null, message = "${channel.name} is locked") }
                    return@launch
                }
                _ui.update { it.copy(message = e.message ?: "Cannot open this channel.") }
                if (autoFailover) failover()
                return@launch
            }).let { r -> if (lowLatencyKey(channel) in lowLatencyChannels) r.copy(lowLatency = true) else r }
            lastRequestUrl = request.url
            liveRequest = request
            // On the recent channels as soon as it opens (not after the lookups below): a channel left quickly still counts.
            launch { channels.markWatched(channel) }
            releaseShared()
            // Being recorded right now: watch from the recording's connection rather than open a second one.
            val shared = shareRecording(channel, request)
            if (shared != null) {
                adopted = false
                _controller.value?.timeshiftActive = true
                _controller.value?.play(shared)
            } else {
                val running = _controller.value?.request
                // The preview taken over keeps its stream only while it is still playing (or about to): one that has
                // ended or stopped since it was taken is opened again here, never left on a dead picture.
                val stillGoing = _controller.value?.state?.value?.phase?.let(com.magstrem.core.player.PlayerHandoff::adoptable) == true
                if (adopted && stillGoing && running?.channelId == request.channelId && running.url == request.url) adopted = false
                else { adopted = false; _controller.value?.play(request) }
                startTimeshift(request)
            }
            val variants = runCatching { channels.variants(channel) }.getOrDefault(listOf(channel))
            _ui.update { if (it.channel?.id == channel.id) it.copy(variants = variants) else it }
            // Other playlists that carry this channel: switching to one re-tunes in place (same player, no new screen).
            val others = runCatching {
                val names = playlistNames()
                channels.otherSources(channel).map { it to (names[it.playlistId] ?: "Playlist ${it.playlistId}") }
            }.getOrDefault(emptyList())
            _ui.update { if (it.channel?.id == channel.id) it.copy(otherSources = others) else it }
            if (variants.size > 1) launch { runCatching { refreshVersionInfo(channel) } }
            launch { if (!settings.current().privateViewing) settings.setLastChannel(channel.id) }
            launch { prefetchNeighbours() }
            launch { followRecording(channel) }
        }
        watchScores(channel)
        watchFanView(channel)
        guideJob?.cancel()
        guideJob = viewModelScope.launch {
            if (settle) delay(ZAP_SETTLE_MS)
            while (true) {
                val nn = runCatching { epg.nowNext(channel.playlistId, channel.remoteId) }.getOrDefault(NowNext(null, null))
                _ui.update { if (it.channel?.id == channel.id) it.copy(nowNext = nn) else it }
                val until = nn.now?.stopMillis?.minus(System.currentTimeMillis())?.coerceIn(5_000, 60_000) ?: 60_000
                delay(until)
            }
        }
    }

    /**
     * Timeshift: the buffer fills on its own connection from the first second; once it holds a few seconds
     * the player is moved onto the local playlist, so pause/rewind work and only one upstream connection
     * remains. Nothing happens when the setting is 0 or the stream is not MPEG-TS.
     */
    private fun startTimeshift(request: PlaybackRequest) {
        timeshift.stop()
        timeshiftJob?.cancel()
        timeshiftSwitched = false
        _controller.value?.timeshiftActive = false
        val minutes = effectiveTimeshiftMinutes()
        _timeshiftOn.value = minutes > 0
        if (minutes <= 0) return
        timeshift.start(viewModelScope, request, minutes)
        timeshiftJob = viewModelScope.launch {
            timeshift.state.collect { s ->
                if (s is TimeshiftState.Buffering && !timeshiftSwitched && playerState.value.phase == PlaybackPhase.PLAYING) {
                    timeshift.playableRequest(request)?.let { local ->
                        timeshiftSwitched = true
                        _controller.value?.timeshiftActive = true
                        _controller.value?.switchSource(local)
                    }
                }
                if (s is TimeshiftState.Failed && timeshiftSwitched) {
                    // Buffer died under us: go back to the upstream stream.
                    timeshiftSwitched = false
                    _controller.value?.timeshiftActive = false
                    _controller.value?.switchSource(request)
                    _ui.update { it.copy(notice = "Timeshift stopped (${s.message}); back to the live stream") }
                }
            }
        }
    }

    /** Watching a channel the DVR is recording, from the recording's connection (see [shareRecording]); null otherwise. */
    private var sharedWatch: com.magstrem.core.data.recording.SharedWatch? = null
    private var sharedJob: Job? = null
    /** Between ON_STOP and ON_START: a recording that ends meanwhile is followed up when the viewer is back. */
    private var stopped = false

    /**
     * The local copy of [request]'s channel when the DVR is recording it now and its window is ready (it starts with
     * the recording's last half minute, so this is quick); null when not recorded, or not ready in time. While it
     * plays, the provider sees one connection; pause and rewind work on the window. When the recording ends the
     * player goes back to the provider's stream.
     */
    private suspend fun shareRecording(channel: Channel, request: PlaybackRequest): PlaybackRequest? {
        val minutes = effectiveTimeshiftMinutes().takeIf { it > 0 } ?: SHARED_WINDOW_MINUTES
        val watch = recordingEngine.share(channel.playlistId, channel.remoteId, minutes * 60_000L) ?: return null
        val ready = kotlinx.coroutines.withTimeoutOrNull(SHARE_WAIT_MS) {
            watch.status.first { it is com.magstrem.core.data.recording.SharedWatchState.Ready && it.bufferedMs >= SHARE_MIN_BUFFER_MS || it is com.magstrem.core.data.recording.SharedWatchState.Ended }
        }
        if (ready !is com.magstrem.core.data.recording.SharedWatchState.Ready) {
            recordingEngine.unshare(watch)
            return null
        }
        sharedWatch = watch
        timeshift.stop()
        timeshiftJob?.cancel()
        timeshiftSwitched = true // playing from a local window: pause keeps its place, and the guide preview is not handed it
        _timeshiftOn.value = true
        sharedJob = viewModelScope.launch {
            watch.status.first { it == com.magstrem.core.data.recording.SharedWatchState.Ended }
            if (sharedWatch !== watch) return@launch
            if (stopped) return@launch // picked up in onStart
            backToProvider("The recording finished; ${channel.name} now plays from your provider again.")
        }
        return request.copy(url = watch.playlist.toURI().toString(), headers = emptyMap(), isLive = true)
    }

    /**
     * A recording of this channel starting while it is watched: once the recording has the stream, the player moves
     * onto its window and lets go of its own connection, so the provider is back to one.
     */
    private suspend fun followRecording(channel: Channel) {
        recordingEngine.active.collect { ids ->
            if (ids.isEmpty() || sharedWatch != null || stopped) return@collect
            val request = liveRequest?.takeIf { it.channelId == channel.id } ?: return@collect
            shareRecording(channel, request)?.let { local ->
                _controller.value?.timeshiftActive = true
                _controller.value?.switchSource(local)
                _notice.value = "Recording ${channel.name}: it now plays from the recording's connection, so only one is used."
            }
        }
    }

    /** Leaves a recording's window (channel change, player closed); the recording itself carries on. */
    private fun releaseShared() {
        sharedJob?.cancel()
        sharedJob = null
        sharedWatch?.let { recordingEngine.unshare(it) }
        sharedWatch = null
    }

    private fun backToProvider(notice: String?) {
        val request = liveRequest ?: return
        releaseShared()
        timeshiftSwitched = false
        _controller.value?.timeshiftActive = false
        _controller.value?.switchSource(request)
        startTimeshift(request)
        if (notice != null) _notice.value = notice
    }

    /** The upstream request now playing (not the local timeshift copy), to go back to when timeshift is turned off. */
    private var liveRequest: PlaybackRequest? = null
    private var timeshiftJob: Job? = null
    /** Set by the viewer for this visit to the player (the Timeshift button or pill): 0 off, else minutes; null follows Settings. */
    private var timeshiftOverride: Int? = null
    private val _timeshiftOn = MutableStateFlow(false)
    /** Whether timeshift runs for this channel now (the pill's state). */
    val timeshiftOn: StateFlow<Boolean> = _timeshiftOn.asStateFlow()
    /** Whether the pill is offered: timeshift is set up in Settings, or the viewer turned it on here. */
    val timeshiftOffered: Boolean get() = timeshiftMinutes > 0 || (timeshiftOverride ?: 0) > 0

    private fun effectiveTimeshiftMinutes(): Int = TimeshiftToggle.minutes(timeshiftMinutes, timeshiftOverride)

    /**
     * Timeshift on or off for the rest of this visit to the player (the remote's Timeshift button, or the pill).
     * Off stops the buffer and, when playing from it, goes back to the live stream on the provider's connection;
     * on starts the buffer, with the Settings length or [TimeshiftToggle.DEFAULT_MINUTES] when Settings has none.
     */
    fun toggleTimeshift() {
        val request = liveRequest ?: return
        if (sharedWatch != null) {
            // Turning it off would mean a second connection to the provider while the recording holds the first.
            _notice.value = "This channel plays from its recording's connection: pause and rewind stay on while it records."
            return
        }
        timeshiftOverride = TimeshiftToggle.toggled(timeshiftMinutes, timeshiftOverride)
        val wasSwitched = timeshiftSwitched
        if (effectiveTimeshiftMinutes() <= 0) {
            timeshift.stop()
            timeshiftJob?.cancel()
            timeshiftSwitched = false
            _controller.value?.timeshiftActive = false
            _timeshiftOn.value = false
            if (wasSwitched) _controller.value?.switchSource(request)
            _notice.value = "Timeshift off: live only, nothing is kept to rewind."
        } else {
            startTimeshift(request)
            _notice.value = (timeshift.state.value as? TimeshiftState.Unavailable)?.reason
                ?: "Timeshift on: pause and rewind up to ${effectiveTimeshiftMinutes()} minutes."
        }
    }

    private var pendingSeekMs = 0L
    private var seekJob: Job? = null

    /**
     * Timeshift skip. Presses add up and one seek runs once they stop for [ZAP_SETTLE_MS], so holding the
     * button does not restart buffering at every step.
     */
    fun seekBy(deltaMs: Long) {
        if (!timeshiftSwitched) return
        pendingSeekMs += deltaMs
        seekJob?.cancel()
        seekJob = viewModelScope.launch {
            delay(ZAP_SETTLE_MS)
            val d = pendingSeekMs
            pendingSeekMs = 0
            _controller.value?.seekBy(d)
        }
    }
    fun goLive() = _controller.value?.goLive()
    fun behindLiveMs(): Long = if (timeshiftSwitched) _controller.value?.behindLiveMs ?: 0 else 0
    val timeshiftActive: Boolean get() = timeshiftSwitched

    /**
     * Automatic failover ([BackupSources]): the next untried version of the same logical channel, else the same
     * channel from another of the viewer's playlists. The player, screen and controls stay; only the stream changes.
     * With nothing left to try, the current error (or the stall watchdog's own re-open) stands.
     */
    private suspend fun failover() {
        val current = _ui.value.channel ?: return
        val others = _ui.value.otherSources.map { it.first }.ifEmpty { runCatching { channels.otherSources(current) }.getOrDefault(emptyList()) }
        val next = BackupSources.next(_ui.value.variants, others, triedVariants)
        if (next == null) {
            // Every version failed here: the playlist's next server (a backup address), once per server, then stop.
            val count = runCatching { channels.serverCount(current.playlistId) }.getOrDefault(1)
            if (serverSwitches >= count - 1 || !runCatching { channels.switchServer(current.playlistId) }.getOrDefault(false)) return
            serverSwitches++
            prefetched.clear() // made on the previous server
            triedVariants.clear()
            failedHere.clear() // failed on the other server: says nothing about this one
            Log.i(TAG, "failover: channel ${current.id} on the playlist's next server")
            tune(current, userInitiated = false, notice = "Switched to the playlist's backup server")
            return
        }
        Log.i(TAG, "failover from channel ${current.id} to ${next.id}")
        failedHere += current.id
        tune(next, userInitiated = false, notice = "Switched to backup source")
    }

    /**
     * Resolving a playback request is a DB read (+ credential decrypt for Xtream). Doing it ahead of time
     * for the neighbours removes that from the zap path. Entries expire after 60 s (tokens may rotate).
     */
    private suspend fun prefetchNeighbours() {
        val index = currentLogicalIndex()
        if (index < 0) return
        val now = System.currentTimeMillis()
        prefetched.entries.removeAll { now - it.value.first > PREFETCH_TTL_MS }
        for (d in listOf(-1, 1)) {
            val target = ChannelZapper.step(zapList, zapList[index], d)?.primary ?: continue
            if (target.id !in prefetched) runCatching { channels.playbackRequest(target.id) }.onSuccess { prefetched[target.id] = now to it }
        }
    }

    private fun cachedRequest(id: Long): PlaybackRequest? =
        prefetched.remove(id)?.takeIf { System.currentTimeMillis() - it.first <= PREFETCH_TTL_MS }?.second

    /**
     * Finds a live fixture on this channel (guide/event-channel evidence only) and refreshes its score
     * every 30 s, re-checking which match is on every 2 minutes. Nothing runs when the overlay is off or
     * no sports provider is configured.
     */
    private fun watchScores(channel: Channel) {
        scoreJob?.cancel()
        _scoreboard.value = null
        scoreJob = viewModelScope.launch {
            if (!settings.sportsOverlay.first() || !sports.isConfigured()) return@launch
            while (true) {
                val fixture = runCatching { sports.liveFixtureOn(channel) }.getOrNull()
                if (fixture == null) { _scoreboard.value = null; delay(120_000); continue }
                // Team logos for the score bug, resolved once per game (the source's own, else TheSportsDB's).
                val withLogos = logos.withLogos(fixture)
                repeat(4) {
                    val d = runCatching { sports.detail(fixture.id) }.getOrNull() ?: FixtureDetail(fixture)
                    _scoreboard.value = d.copy(fixture = d.fixture.copy(
                        home = d.fixture.home.copy(badgeUrl = d.fixture.home.badgeUrl ?: withLogos.home.badgeUrl),
                        away = d.fixture.away.copy(badgeUrl = d.fixture.away.badgeUrl ?: withLogos.away.badgeUrl),
                    ))
                    delay(30_000)
                }
            }
        }
    }

    fun toggleScores() { _scoresVisible.value = !_scoresVisible.value }

    // ---- Fan View: the live game's stats beside the picture ----

    private var fanJob: Job? = null
    private val offeredFanView = mutableSetOf<String>()
    private val _fanViewGame = MutableStateFlow<com.magstrem.core.model.Fixture?>(null)
    /** The live game the programme on now is about, or null: then Fan View is not offered at all. */
    val fanViewGame: StateFlow<com.magstrem.core.model.Fixture?> = _fanViewGame.asStateFlow()
    private val _fanViewOpen = MutableStateFlow(false)
    val fanViewOpen: StateFlow<Boolean> = _fanViewOpen.asStateFlow()
    /** Picture width in Fan View (0.65 or 0.70 of the screen). */
    val fanViewSplit: StateFlow<Float> = settings.fanViewSplit.map { it / 100f }.stateIn(viewModelScope, SharingStarted.Eagerly, 0.65f)

    /** Opens or closes Fan View; it only opens for a matched game. */
    fun toggleFanView() {
        _fanViewOpen.value = !_fanViewOpen.value && _fanViewGame.value != null
        // The offer has been taken up: it goes.
        if (_fanViewOpen.value && _notice.value?.startsWith("Live stats for") == true) _notice.value = null
    }
    fun closeFanView() { _fanViewOpen.value = false }

    /**
     * Matches the programme on now to a live game (every 2 minutes, so a game that starts later is found). The first
     * time a game is found it is offered with a short notice, or opened when the viewer asked for that in Settings;
     * a channel without a game closes Fan View.
     */
    private fun watchFanView(channel: Channel) {
        fanJob?.cancel()
        fanJob = viewModelScope.launch {
            // Spoiler-free hides every score, so Fan View is not offered at all.
            val simulate = runCatching { developer.simulatingLiveSports() }.getOrDefault(false)
            if (settings.current().hideScores || (!simulate && !runCatching { sports.isConfigured() }.getOrDefault(false))) { _fanViewGame.value = null; _fanViewOpen.value = false; return@launch }
            while (true) {
                // Developer option (debug builds): the simulated game on every channel, no sports source needed.
                val game = if (simulate) com.magstrem.core.data.sports.SimulatedGame.fixture else runCatching { sports.fanViewGame(channel) }.getOrNull()
                _fanViewGame.value = game
                if (game == null) _fanViewOpen.value = false
                else if (offeredFanView.add(game.id)) {
                    if (settings.fanViewAutoOpen.first()) _fanViewOpen.value = true
                    else if (!_fanViewOpen.value) _notice.value = "Live stats for ${game.away.name} at ${game.home.name}: press the green button, or Fan View in the controls."
                }
                delay(120_000)
            }
        }
    }

    /** Whether a sports source is set up; the "Live games" remote button and the controls then offer the live games. */
    private val _sportsReady = MutableStateFlow(false)
    val sportsReady: StateFlow<Boolean> = _sportsReady.asStateFlow()
    init { viewModelScope.launch { _sportsReady.value = runCatching { sports.isConfigured() }.getOrDefault(false) } }

    /** Games on now and the channel each one is on, for switching without leaving the player. Null while loading. */
    private val _liveGames = MutableStateFlow<List<LiveGame>?>(null)
    val liveGames: StateFlow<List<LiveGame>?> = _liveGames.asStateFlow()

    /** Channels watched lately (most recent first), for the side panel's Recent tab; the one playing is left out. */
    val recentChannels: StateFlow<List<Channel>> = kotlinx.coroutines.flow.combine(channels.observeRecent(com.magstrem.core.data.RECENT_CHANNELS + 1), _ui) { list, ui ->
        list.filter { it.id != ui.channel?.id }.take(com.magstrem.core.data.RECENT_CHANNELS)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * What is on now on each recent channel (the guide, else nothing), for the cards in the controls' recent row;
     * looked up per playlist off the main thread and refreshed every minute. Keyed by channel id.
     */
    val recentNow: StateFlow<Map<Long, com.magstrem.core.model.EpgProgramme>> = recentChannels
        .map { list -> list.map { it.id to it.playlistId to it.remoteId } }
        .distinctUntilChanged()
        .flatMapLatest { keys ->
            kotlinx.coroutines.flow.flow {
                while (true) {
                    val now = System.currentTimeMillis()
                    val found = HashMap<Long, com.magstrem.core.model.EpgProgramme>()
                    keys.groupBy { it.first.second }.forEach { (pid, list) ->
                        val listing = runCatching { epg.guide(pid, list.map { it.second }, now, now + 1) }.getOrDefault(emptyMap())
                        list.forEach { (idPid, remote) ->
                            listing[remote].orEmpty().firstOrNull { it.startMillis <= now && it.stopMillis > now }?.let { found[idPid.first] = it }
                        }
                    }
                    emit(found as Map<Long, com.magstrem.core.model.EpgProgramme>)
                    delay(60_000)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    // ---- Channel list over the picture: groups on the left, the highlighted group's channels beside them ----

    private val playlistId = _ui.map { it.channel?.playlistId }.distinctUntilChanged()

    /** The playlist's groups, after the shortcuts (Favourites, Recent, All channels). */
    val groups: StateFlow<List<com.magstrem.core.model.ChannelCategory>> = playlistId
        .flatMapLatest { pid -> if (pid == null) flowOf(emptyList()) else channels.observeCategories(pid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Favourites of this playlist, for the shortcut and its count. */
    private val favourites: StateFlow<List<Channel>> = kotlinx.coroutines.flow.combine(channels.observeFavorites(), playlistId) { list, pid -> list.filter { it.playlistId == pid } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Live games by the channel showing each (refreshed every minute while the player is open). */
    val liveBoard: StateFlow<com.magstrem.core.data.sports.LiveBoard> = liveScoreboard.board

    /** Channel ids of the playing playlist, so live games on other playlists' channels are not listed here. */
    private val playlistChannelIds = MutableStateFlow<Set<Long>>(emptySet())

    /** Live-game channels of this playlist, and those showing one of the viewer's teams. */
    private val liveIds = kotlinx.coroutines.flow.combine(liveBoard, playlistChannelIds) { b, ids ->
        b.byChannel.keys.filter { it in ids } to b.myTeams.filter { it in ids }
    }.distinctUntilChanged()

    /** Rows of the group list: live sport first (when there is any), then shortcuts, then the playlist's groups. */
    val groupRows: StateFlow<List<ChannelGroupRow>> = kotlinx.coroutines.flow.combine(groups, favourites, liveIds) { g, fav, live ->
        ChannelListFocus.groupRows(g, fav.size, liveGames = live.first.size, myTeams = live.second.size)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The group whose channels the list shows. */
    private val _browseGroup = MutableStateFlow(ALL_CHANNELS)
    val browseGroup: StateFlow<Long> = _browseGroup.asStateFlow()

    /** Channels of [browseGroup], tagged with it; follows the database, so favourites and hidden channels update in place. */
    val browsePage: StateFlow<ChannelPage> = kotlinx.coroutines.flow.combine(playlistId, _browseGroup) { pid, g -> pid to g }
        .distinctUntilChanged()
        .flatMapLatest { (pid, g) ->
            fun single(list: List<Channel>) = list.map { LogicalChannel(it, listOf(it)) }
            when {
                // No channel yet (the list opened while it loads): its playlist's list follows.
                pid == null -> flowOf(ChannelPage(g, emptyList(), loaded = false))
                g == FAVOURITES -> favourites.map { ChannelPage(g, single(it)) }
                g == RECENT -> channels.observeRecent(40).map { list -> ChannelPage(g, single(list.filter { it.playlistId == pid })) }
                g == LIVE_GAMES || g == MY_TEAMS -> liveIds.map { (all, mine) ->
                    val ids = if (g == LIVE_GAMES) all else mine
                    val board = liveBoard.value.byChannel
                    // By competition, then channel number: games of one league sit together.
                    ChannelPage(g, single(ids.mapNotNull { runCatching { channels.channel(it) }.getOrNull() }
                        .sortedWith(compareBy({ board[it.id]?.league?.name }, { it.number }))))
                }
                // Versions of one channel (HD, FHD, 4K, backup) are one row; Right on it lists them.
                else -> channels.observeLogical(pid, g.takeIf { it != ALL_CHANNELS }, groupVariants, hideOffline).map { ChannelPage(g, it) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChannelPage(ALL_CHANNELS, emptyList(), loaded = false))

    /** How long the channel banner stays after a zap (Settings → UI & on-screen display). */
    val osdTimeoutMs: StateFlow<Long> = settings.settings.map { it.osdTimeoutSeconds * 1_000L }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, 4_000L)

    /** Whether OK while just watching pauses or plays (the viewer's setting) instead of opening the channel list. */
    val okPauses: StateFlow<Boolean> = settings.settings.map { it.watchingOk == com.magstrem.core.model.WatchingOk.PLAY_PAUSE }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** What Up and Down do while just watching (the viewer's setting). */
    val upDown: StateFlow<com.magstrem.core.model.WatchingUpDown> = settings.settings.map { it.watchingUpDown }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.magstrem.core.model.WatchingUpDown.SWITCH)

    /** What OK does on a channel and Left on the groups, as the viewer set them. */
    val listPrefs: StateFlow<Pair<com.magstrem.core.model.ChannelListOk, com.magstrem.core.model.GroupsLeft>> =
        settings.settings.map { it.channelListOk to it.groupsLeft }.distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.magstrem.core.model.ChannelListOk.ZAP_AND_CLOSE to com.magstrem.core.model.GroupsLeft.GUIDE)

    /** What is on now, per channel of the playlist: one query, refreshed every minute while the list is up. */
    val browseNow: StateFlow<Map<String, com.magstrem.core.model.EpgProgramme>> = playlistId
        .flatMapLatest { pid ->
            if (pid == null) flowOf(emptyMap()) else kotlinx.coroutines.flow.flow {
                while (true) { emit(runCatching { epg.nowPlaying(pid) }.getOrDefault(emptyMap())); delay(60_000) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Whether versions of a channel are shown as one row (the viewer's setting). */
    private var groupVariants = true
    /** Whether channels the background check found dead are left out (the viewer's setting). */
    private var hideOffline = false

    /** The channel the cursor was on, per group, so coming back to a group lands where it was left. */
    private val lastInGroup = HashMap<Long, Long>()
    private var highlightJob: Job? = null

    /** The group the channel playing belongs to (its own group, else All channels). */
    fun playingGroup(): Long = _ui.value.channel?.categoryId ?: ALL_CHANNELS

    /** Opens the list on the channel playing, in its group. */
    fun openChannelList() {
        highlightJob?.cancel()
        _ui.value.channel?.playlistId?.let(::checkConnections)
        val group = playingGroup()
        _ui.value.channel?.let { lastInGroup[group] = it.id }
        _browseGroup.value = group
    }

    /**
     * The cursor moved onto a group: its channels replace the list once the cursor rests ([GROUP_SETTLE_MS]),
     * so walking past ten groups does not load ten lists. The picture keeps playing.
     */
    fun highlightGroup(id: Long) {
        highlightJob?.cancel()
        if (_browseGroup.value == id) return
        highlightJob = viewModelScope.launch { delay(GROUP_SETTLE_MS); _browseGroup.value = id }
    }

    /** Right or OK on a group: show it now, so the list the cursor walks into does not change a moment later. */
    fun commitGroup(id: Long) {
        highlightJob?.cancel()
        _browseGroup.value = id
    }

    fun rememberChannel(group: Long, channelId: Long) {
        lastInGroup[group] = channelId
        _listFocus.value = browsePage.value.entries.firstOrNull { it.primary.id == channelId }?.primary
    }

    private val _listFocus = MutableStateFlow<com.magstrem.core.model.Channel?>(null)

    /**
     * What is on the channel under the cursor in the channel list, looked up exactly as the guide grid does
     * ([EpgRepository.guide]: the downloaded guide, then an Xtream panel's own listing), else the grid's placeholder
     * block for the hour ([com.magstrem.core.data.SyntheticEpgGenerator]); refreshed every minute. Keyed by channel id.
     */
    val listFocusNow: StateFlow<Pair<Long, com.magstrem.core.model.EpgProgramme>?> = _listFocus
        .flatMapLatest { ch ->
            if (ch == null) flowOf(null) else kotlinx.coroutines.flow.flow<Pair<Long, com.magstrem.core.model.EpgProgramme>?> {
                while (true) { emit(ch.id to programmeNow(ch)); delay(60_000) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun programmeNow(ch: com.magstrem.core.model.Channel): com.magstrem.core.model.EpgProgramme {
        val now = System.currentTimeMillis()
        val listing = runCatching { epg.guide(ch.playlistId, listOf(ch.remoteId), now, now + 1) }.getOrDefault(emptyMap())[ch.remoteId].orEmpty()
        return listing.firstOrNull { it.startMillis <= now && it.stopMillis > now }
            ?: com.magstrem.core.data.SyntheticEpgGenerator.blocks(ch.remoteId, ch.name, ch.categoryName, now, now + 1).first()
    }

    /** Where the cursor lands in [entries] for [group]: where it was left, else the channel playing, else the first. */
    fun landingChannel(group: Long, entries: List<LogicalChannel>): Long? {
        val playing = _ui.value.channel?.id
        val playingRow = entries.firstOrNull { e -> e.variants.any { it.id == playing } }?.primary?.id
        return ChannelListFocus.landing(entries.map { it.primary.id }, lastInGroup[group], playingRow)
    }

    /** OK on a row: plays its pinned or best version (as a zap does). Returns true when the list should close. */
    fun okOnEntry(entry: LogicalChannel, mode: com.magstrem.core.model.ChannelListOk): Boolean {
        val playing = entry.variants.any { it.id == _ui.value.channel?.id }
        if (!playing) viewModelScope.launch {
            val pick = if (entry.variants.size <= 1) entry.primary else runCatching { streamChoice.choose(entry) }.getOrDefault(entry.primary)
            tune(pick, userInitiated = true)
        }
        return mode == com.magstrem.core.model.ChannelListOk.ZAP_AND_CLOSE || playing
    }

    /** How many games MultiView may show at once here: 2–4 when the account allows that many streams, else 0. */
    private val _multiViewSlots = MutableStateFlow(0)
    val multiViewSlots: StateFlow<Int> = _multiViewSlots.asStateFlow()
    private var limitChecked: Long? = null

    /**
     * MultiView needs one connection per window. Only an Xtream account says how many it allows; for other
     * playlists the limit is unknown, so the shortcut is not offered (MultiView itself stays in the controls).
     */
    private fun checkConnections(playlistId: Long) {
        if (limitChecked == playlistId) return
        limitChecked = playlistId
        viewModelScope.launch {
            val limit = runCatching { channels.connectionLimit(playlistId) }.getOrNull()
            _multiViewSlots.value = if (limit != null && limit >= 2) minOf(limit, 4) else 0
        }
    }

    /** OK on a channel in the list. Returns true when the list should close. */
    fun okOnChannel(id: Long, mode: com.magstrem.core.model.ChannelListOk): Boolean {
        val playing = _ui.value.channel?.id == id
        if (!playing) watchChannel(id)
        return mode == com.magstrem.core.model.ChannelListOk.ZAP_AND_CLOSE || playing
    }

    /** Quick actions from the channel list (long press). */
    fun toggleFavourite(channel: Channel) = viewModelScope.launch {
        val fav = channels.toggleFavorite(channel)
        _ui.update { if (it.channel?.id == channel.id) it.copy(channel = it.channel.copy(isFavorite = fav)) else it }
        _notice.value = if (fav) "${channel.name} added to Favourites" else "${channel.name} removed from Favourites"
    }

    fun hideChannel(channel: Channel) = viewModelScope.launch {
        channels.setHidden(channel, true)
        _notice.value = "${channel.name} hidden. Settings → Hidden channels brings it back."
    }

    /** Records what is on now on [channel] (or the next hour when the guide has nothing). */
    fun recordChannel(channel: Channel) = viewModelScope.launch {
        val programme = runCatching { epg.nowNext(channel.playlistId, channel.remoteId).now }.getOrNull()
        val result = if (programme != null) recordings.schedule(channel, programme) else recordings.recordNow(channel, null, minutes = 60)
        _notice.value = when (result) {
            is com.magstrem.core.model.ScheduleResult.Scheduled -> "Recording \"${result.recording.title}\" on ${channel.name}."
            is com.magstrem.core.model.ScheduleResult.AlreadyScheduled -> "Already recording"
            is com.magstrem.core.model.ScheduleResult.Rejected -> result.reason
        }
    }

    private val _thisGame = MutableStateFlow<ThisGame?>(null)
    /** Null while unknown or when the guide shows no live game on this channel. */
    val thisGame: StateFlow<ThisGame?> = _thisGame.asStateFlow()

    fun loadLiveGames() = viewModelScope.launch {
        launch {
            val ch = _ui.value.channel
            _thisGame.value = if (ch == null || !runCatching { sports.isConfigured() }.getOrDefault(false)) null else runCatching {
                sports.liveFixtureOn(ch)?.let { f -> ThisGame(f, sports.whereToWatch(f).filter { it.channelId != ch.id }) }
            }.getOrNull()
        }
        if (!sports.isConfigured()) { _liveGames.value = emptyList(); return@launch }
        val live = runCatching { sports.live() }.getOrDefault(emptyList())
        val watch = runCatching { sports.watchable(live) }.getOrDefault(emptyMap())
        _liveGames.value = live
            .map { f -> LiveGame(f, watch[f.id].orEmpty().firstOrNull { it.evidence != com.magstrem.core.model.MatchEvidence.POSSIBLE }) }
            .sortedWith(compareBy({ it.channel == null }, { it.fixture.league.name }, { it.fixture.startMillis }))
    }

    /** Switches to another channel from a list, like a zap. Picked for a [game], that game remembers it. */
    fun watchChannel(id: Long, game: com.magstrem.core.model.Fixture? = null) = viewModelScope.launch {
        game?.let { sports.chosenFor(it, id) }
        if (_ui.value.channel?.id == id) return@launch
        channels.channel(id)?.let { tune(it, userInitiated = true) }
    }

    fun selectVariant(variant: Channel) { failedVersions.forget(variant.id); tune(variant, userInitiated = true) }

    private suspend fun playlistNames(): Map<Long, String> = playlists.observe().first().associate { it.id to it.name }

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
                // A typed number may address a specific version, so search every variant.
                val target = zapList.asSequence().flatMap { it.variants }.firstOrNull { it.number == result.number }
                if (target != null) tune(target, userInitiated = true) else {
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
        }
    }

    fun retry() {
        _ui.value.channel?.let { tune(it, userInitiated = true) }
    }

    fun bufferedMs(): Long = _controller.value?.bufferedMs ?: 0

    /** The PIN for a locked channel: right opens every lock for the session and plays the channel. */
    fun submitLockPin(pin: String) = viewModelScope.launch {
        val channel = _ui.value.lockedChannel ?: return@launch
        val result = parental.unlock(pin)
        if (result == com.magstrem.core.data.ProfileRepository.PinResult.Ok) {
            _ui.update { it.copy(lockedChannel = null, lockError = null, message = null) }
            tune(channel, userInitiated = true)
        } else _ui.update { it.copy(lockError = result.error) }
    }

    fun cancelLockPin() = _ui.update { it.copy(lockedChannel = null, lockError = null) }

    /** How far behind the broadcast the picture is, when the stream can say (HLS, DASH); null otherwise. */
    fun liveOffsetMs(): Long? = _controller.value?.liveOffsetMs()
    fun streamFacts(): com.magstrem.core.player.StreamFacts = _controller.value?.streamFacts() ?: com.magstrem.core.player.StreamFacts(null, null)

    /** Whether the channel on screen is marked "low latency". */
    fun isLowLatency(): Boolean = _ui.value.channel?.let { lowLatencyKey(it) in lowLatencyChannels } == true

    /** Marks or unmarks the channel on screen as "low latency" and opens it again that way. */
    fun toggleLowLatency() {
        val channel = _ui.value.channel ?: return
        val on = !isLowLatency()
        lowLatencyChannels = if (on) lowLatencyChannels + lowLatencyKey(channel) else lowLatencyChannels - lowLatencyKey(channel)
        prefetched.remove(channel.id)
        viewModelScope.launch { settings.setLowLatency(channel.playlistId, channel.remoteId, on) }
        tune(channel, userInitiated = true, notice = if (on) "Low latency on for ${channel.name}" else "Low latency off for ${channel.name}")
    }

    /**
     * The stream on screen as something another player app can open. This hands that app the stream's address,
     * which for most providers includes the login: the screen asks before it is used. Null when nothing is tuned.
     */
    fun externalPlayerIntent(): android.content.Intent? {
        val url = lastRequestUrl ?: return null
        val kind = streamFacts().kind
        val type = when (kind) { "HLS" -> "application/x-mpegURL"; "DASH" -> "application/dash+xml"; "MPEG-TS" -> "video/mp2t"; else -> "video/*" }
        return android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(android.net.Uri.parse(url), type)
            .putExtra("title", _ui.value.channel?.name)
    }

    fun selectAudio(option: TrackOption) = _controller.value?.selectAudio(option)
    fun selectSubtitle(option: TrackOption?) = _controller.value?.selectSubtitle(option)
    fun togglePause() = _controller.value?.togglePause()

    fun cycleVideoDecoder() { _controller.value?.let { c -> c.setVideoDecoder(nextDecoder(c.state.value.videoDecoder)) } }
    fun cycleAudioDecoder() { _controller.value?.let { c -> c.setAudioDecoder(nextDecoder(c.state.value.audioDecoder)) } }
    private fun nextDecoder(d: com.magstrem.core.player.DecoderChoice) =
        com.magstrem.core.player.DecoderChoice.entries[(d.ordinal + 1) % com.magstrem.core.player.DecoderChoice.entries.size]


    /** AI live captions on/off. Explains instead of silently failing (no source, no consent, passthrough audio). */
    fun toggleCaptions() {
        val c = _controller.value ?: return
        if (c.captions.status.value !is com.magstrem.core.player.CaptionEngine.Status.Off) { c.captions.stop(); return }
        viewModelScope.launch {
            val cfg = settings.current().captions
            val provider = try { captionProviders.current() } catch (e: com.magstrem.core.data.CaptionConsentException) {
                _notice.value = ("Allow sending audio to ${e.host} in Settings → AI live captions first"); return@launch
            } catch (e: Exception) { _notice.value = (e.message ?: "Captions are not set up"); return@launch }
            if (provider == null) { _notice.value = ("Choose a caption source in Settings → AI live captions"); return@launch }
            c.captions.start(provider, cfg.language.ifBlank { null }, cfg.translateToEnglish) { c.positionMs }
            _notice.value = (if (provider.remoteHost != null) "AI captions on (audio is sent to ${provider.remoteHost})" else "AI captions on (processed on this TV)")
            kotlinx.coroutines.delay(5_000)
            if (!c.decodedAudioSeen && c.captions.status.value !is com.magstrem.core.player.CaptionEngine.Status.Off) {
                _notice.value = ("Captions can't hear Dolby/DTS passthrough audio; switch audio output to PCM or pick a stereo track")
            }
        }
    }

    val captionDelayMs: Long get() = captionDelay
    private var captionDelay = 0L

    /** Fit → Stretch → Zoom; remembered for every channel and film. */
    fun cyclePictureMode() {
        val next = _ui.value.pictureMode.next()
        _ui.update { it.copy(pictureMode = next) }
        viewModelScope.launch { settings.setPictureMode(next) }
    }

    /** Audio sync: [deltaMs] moves the sound later (positive) or earlier; 0 resets. Remembered. */
    /** Live subtitle timing: [deltaMs] steps (0 resets). Kept for this player while channels change. */
    fun adjustSubtitleOffset(deltaMs: Long) {
        val c = _controller.value ?: return
        c.setSubtitleOffset(if (deltaMs == 0L) 0 else c.state.value.subtitleOffsetMs + deltaMs)
    }

    fun adjustAudioDelay(deltaMs: Int) {
        val c = _controller.value ?: return
        c.setAudioDelayMs(if (deltaMs == 0) 0 else c.state.value.audioDelayMs + deltaMs)
        val v = c.state.value.audioDelayMs
        viewModelScope.launch { settings.setAudioDelayMs(v) }
    }

    /** Volume boost for quiet channels: off → +6 dB → +12 dB. */
    fun cycleBoost() {
        val c = _controller.value ?: return
        c.setVolumeBoostDb(when (c.state.value.volumeBoostDb) { 0 -> 6; 6 -> 12; else -> 0 })
    }

    fun onStart() {
        // The screen's first ON_START arrives as soon as it is shown (the app is already started): nothing was stopped,
        // so nothing is resumed. Resuming then would restart a player taken over from the guide's window, which is
        // already playing: a black screen and a second request for the stream while it starts again.
        if (!stopped) return
        stopped = false
        _ui.value.channel?.let { if (session == null) session = it to System.currentTimeMillis() }
        val shared = sharedWatch
        if (shared != null && shared.status.value == com.magstrem.core.data.recording.SharedWatchState.Ended) {
            // The recording finished while the app was away: the provider's stream again.
            releaseShared()
            _ui.value.channel?.let { tune(it, userInitiated = false) }
            return
        }
        if (shared != null) timeshiftSwitched = true
        _controller.value?.resumePlayback()
    }
    fun onStop() {
        // Where the viewer was, for "When the app opens" (a paused channel stays on screen when they come back).
        _ui.value.channel?.let { ch ->
            val paused = _controller.value?.state?.value?.phase == PlaybackPhase.PAUSED
            appScope.launch { runCatching { settings.setLeftPlace(com.magstrem.core.model.LeftPlace.Live(ch.id, paused)) } }
        }
        stopped = true
        flushSession()
        timeshift.stop()
        timeshiftSwitched = false
        // A recording's window stays (it costs no connection) so the channel comes back as it was.
        _controller.value?.timeshiftActive = sharedWatch != null
        _controller.value?.suspendPlayback()
    }

    /**
     * Leaving full screen for the guide: the running player is handed to the guide's preview window, so the
     * picture carries on without reconnecting. Not while playing from the timeshift buffer (that buffer stops
     * with this screen) or after an error.
     */
    /** Takes [channel] off the recent channels (held OK in the player's recent row). */
    fun forgetRecent(channel: Channel) { viewModelScope.launch { channels.removeFromRecent(channel) } }

    fun handBack() {
        val c = _controller.value ?: return
        if (timeshiftSwitched || c.request?.isLive != true) return
        if (c.state.value.phase.let { it == PlaybackPhase.ERROR || it == PlaybackPhase.IDLE }) return
        _handedBack.value = c
        _controller.value = null
        handoff.park(c)
    }

    override fun onCleared() {
        com.magstrem.core.common.Breadcrumbs.playing = null
        com.magstrem.core.common.Breadcrumbs.add("player closed")
        flushSession()
        timeshift.stop()
        releaseShared()
        gate.release()
        _controller.value?.release()
        _controller.value = null
    }

    companion object {
        private const val TAG = "MagLive"
        /** Group list value listing every channel of the playlist. */
        const val ALL_CHANNELS = -1L
        /** Group list shortcuts. */
        const val FAVOURITES = -2L
        const val RECENT = -3L
        /** Sports shortcuts, listed only while there are live games on the viewer's channels. */
        const val LIVE_GAMES = -4L
        const val MY_TEAMS = -5L
        /** How long the cursor rests on a group before the channel list follows it. */
        private const val GROUP_SETTLE_MS = 120L
        private const val PREFETCH_TTL_MS = 60_000L
        /** Rewind window when watching a recording in progress and timeshift is not set up. */
        private const val SHARED_WINDOW_MINUTES = 30
        /** How long to wait for a recording's window before opening the provider's stream instead. */
        private const val SHARE_WAIT_MS = 4_000L
        private const val SHARE_MIN_BUFFER_MS = 4_000L
        /** Presses closer together than this are one surf: open the stream after the last. */
        private const val ZAP_BURST_MS = 350L
        /** How long the presses must stop before the surfed-to channel opens. */
        private const val ZAP_SETTLE_MS = 120L
    }
}
