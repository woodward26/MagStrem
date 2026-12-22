package com.magstrem.feature.vod

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.model.frameRate
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.SubtitleStyle
import com.magstrem.core.playback.PlaybackSpeeds
import com.magstrem.core.playback.SubtitleSync
import com.magstrem.core.player.PlaybackErrorKind
import com.magstrem.core.player.PlayerOptions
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
    /** The custom channel playing, and what comes on next ("Horror nights  Next: The Fog"). */
    val channelLine: String? = null,
    /** True while a server-transcoded fallback is playing. */
    val transcoded: Boolean = false,
    /** External subtitles exist, so timing tools apply. */
    val externalSubtitles: Boolean = false,
    /** AutoSync is possible: an in-sync text copy of an embedded track is available as reference. */
    val canAutoSync: Boolean = false,
    /** Position marked with "Heard it" for sync-by-ear, waiting for "Saw it". */
    val heardAtMs: Long? = null,
    val notice: String? = null,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    val afr: com.magstrem.core.model.FrameRatePrefs = com.magstrem.core.model.FrameRatePrefs(),
    val pictureMode: com.magstrem.core.model.PictureMode = com.magstrem.core.model.PictureMode.FIT,
    /** The file runs clearly longer or shorter than the title's listed runtime: playback waits for the viewer. */
    val runtimeMismatch: com.magstrem.core.playback.RuntimeCheck.Mismatch? = null,
    /** Pending scrub position (seek happens when the remote goes quiet). */
    val scrubTargetMs: Long? = null,
    /** Keyframe thumbnail for [scrubTargetMs], when the source allows previews. */
    val preview: android.graphics.Bitmap? = null,
    /** Intro / recap / credits of this title (TheIntroDB), and the one the playhead is in now. */
    val skips: List<com.magstrem.data.metadata.SkipSegment> = emptyList(),
    val activeSkip: com.magstrem.data.metadata.SkipSegment? = null,
    /** What the file was made from ("WEB-DL"), when its name says so. */
    val release: String? = null,
)

/**
 * On-demand playback with progress persistence: position is saved locally every 10 s, on pause and on
 * exit, and reported to the item's server (Jellyfin/Emby/Plex). Episodes roll into the next episode.
 */
@HiltViewModel
class VodPlayerViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val resolver: com.magstrem.core.data.media.SourceResolver,
    private val progress: ProgressRepository,
    private val settings: SettingsRepository,
    private val factory: LivePlayerFactory,
    private val gate: PlaybackGate,
    private val streamChoice: com.magstrem.core.data.StreamChoice,
    private val watchHistory: com.magstrem.core.data.WatchHistoryRepository,
    private val captionProviders: com.magstrem.core.data.CaptionProviders,
    remoteCommands: com.magstrem.core.data.RemoteCommands,
    @param:ApplicationScope private val appScope: CoroutineScope,
    private val weTrakr: com.magstrem.core.data.wetrakr.WeTrakrRepository,
    private val skipSegments: com.magstrem.core.data.SkipSegmentsRepository,
    private val openSubtitles: com.magstrem.core.data.subtitles.OpenSubtitlesRepository,
    private val customTv: com.magstrem.core.data.customtv.CustomTvRepository,
    private val adBreaks: com.magstrem.core.data.recording.AdBreakRepository,
) : ViewModel() {
    /** Playing one of the viewer's own channels (Custom TV): titles follow its schedule, tuned in mid-title. */
    private var customChannel: com.magstrem.core.data.customtv.CustomChannel? = null
    /** WeTrakr scrobbling for the title playing (films and episodes; queued, sent when WeTrakr is set up). */
    private var scrobble: com.magstrem.core.data.wetrakr.WeTrakrRepository.ScrobbleSession? = null
    /** Remapped remote buttons pressed while this player is on screen. */
    val remoteActions = remoteCommands.actions
    private val _controller = MutableStateFlow<LivePlayerController?>(null)
    val controller: StateFlow<LivePlayerController?> = _controller.asStateFlow()
    val playerState: StateFlow<PlayerState> = _controller.flatMapLatest { it?.state ?: flowOf(PlayerState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerState())

    private val _ui = MutableStateFlow(VodUiState())
    val ui: StateFlow<VodUiState> = _ui.asStateFlow()
    private var started = false

    private var pendingSource: String? = null

    init {
        gate.acquire()
        val key = savedState.get<String>("key")?.let(MediaKey::decode)
        val fromStart = savedState.get<Boolean>("fromStart") ?: false
        // A stream picked in the sources list plays instead of the item's own, for the first title only.
        pendingSource = savedState.get<String>("source")
        viewModelScope.launch {
            val s = settings.current()
            _ui.update { it.copy(subtitleStyle = s.subtitleStyle, afr = s.frameRate(live = false), pictureMode = s.pictureMode) }
            captionDelay = s.captions.delaySeconds * 1_000L
            _controller.value = factory.create(viewModelScope, s.bufferProfile, PlayerOptions(s.frameRateModeVod, s.vodDiskCache, tunneling = s.tunneledPlayback, softwareAudio = s.softwareAudioDecoder)).also {
                it.setAudioDelayMs(s.audioDelayMs)
                it.setLanguagePreferences(s.preferredAudioLanguage, s.preferredSubtitleLanguage)
            }
            if (key == null) { _ui.update { it.copy(error = "Unknown item") }; return@launch }
            if (key.sourceId == MediaKey.CUSTOM_CHANNEL_SOURCE) {
                customChannel = key.itemId.toLongOrNull()?.let { runCatching { customTv.channel(it) }.getOrNull() }
                if (customChannel == null) _ui.update { it.copy(error = "This channel no longer exists") } else tuneCustom()
                return@launch
            }
            runCatching { library.item(key) }.onSuccess { play(it, fromStart) }.onFailure { e -> _ui.update { it.copy(error = e.message ?: "Cannot open this item") } }
        }
        viewModelScope.launch {
            while (true) {
                delay(1_000)
                val c = _controller.value ?: continue
                if (c.isPlaying) playedMs += 1_000
                _ui.update { it.copy(positionMs = c.positionMs, durationMs = c.durationMs, activeSkip = com.magstrem.data.metadata.IntroDbClient.active(it.skips, c.positionMs)) }
                autoSkipAd(c)
                // Once the duration is known (it tells the database which cut this is): look the title's segments up.
                if (!skipsAsked && (c.durationMs ?: 0) > 0) { skipsAsked = true; lookUpSkips(c.durationMs) }
                scrobble?.tick(c.isPlaying, c.positionMs, c.durationMs)
                checkRuntime(c)
            }
        }
        viewModelScope.launch {
            // Progressive downloads fill the buffer at link speed: a fair throughput sample for version choice.
            while (true) {
                delay(30_000)
                val st = playerState.value
                if (st.phase == PlaybackPhase.PLAYING && request?.url?.startsWith("http") == true) st.bandwidthKbps?.let { runCatching { streamChoice.recordThroughput(it) } }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(10_000)
                if (_controller.value?.isPlaying == true) save(PlaybackState.PROGRESS)
            }
        }
        viewModelScope.launch {
            playerState.distinctUntilChangedBy { it.decoderNotice }.collect { s -> s.decoderNotice?.let { n -> _ui.update { it.copy(notice = n) } } }
        }
        viewModelScope.launch {
            playerState.distinctUntilChangedBy { it.phase }.collect { s ->
                when (s.phase) {
                    PlaybackPhase.PLAYING -> if (!started) { started = true; save(PlaybackState.STARTED) }
                    PlaybackPhase.PAUSED -> save(PlaybackState.PAUSED)
                    PlaybackPhase.ENDED -> onEnded()
                    PlaybackPhase.ERROR -> if (s.errorKind == PlaybackErrorKind.UNSUPPORTED_FORMAT) transcodeFallback()
                    else -> Unit
                }
            }
        }
    }

    /** The item whose length was already compared with its listing (asked once per file). */
    private var runtimeJudged: MediaKey? = null

    /**
     * Wrong-file check, once per item as soon as the file's length is known: a clear mismatch with the listed
     * runtime pauses at the start and asks. Not for transcodes (their length is the server's estimate) and not
     * for a film the viewer is resuming.
     */
    private fun checkRuntime(c: com.magstrem.core.player.LivePlayerController) {
        val item = _ui.value.item ?: return
        val duration = c.durationMs ?: return
        if (runtimeJudged == item.key) return
        runtimeJudged = item.key
        if (_ui.value.transcoded || c.positionMs > com.magstrem.core.playback.RuntimeCheck.ASK_WITHIN_MS) return
        val mismatch = com.magstrem.core.playback.RuntimeCheck.evaluate(duration, item.runtimeMs, resumed = (request?.startPositionMs ?: 0) > 0) ?: return
        c.pause()
        c.seekTo(0)
        _ui.update { it.copy(runtimeMismatch = mismatch) }
    }

    /** The viewer looked at the mismatch and wants this file anyway. */
    fun acceptRuntimeMismatch() {
        _ui.update { it.copy(runtimeMismatch = null) }
        _controller.value?.let { if (!it.isPlaying) it.togglePause() }
    }

    private var skipsAsked = false
    private var skipShow: MediaItem? = null

    private fun lookUpSkips(durationMs: Long?) = viewModelScope.launch {
        val item = _ui.value.item ?: return@launch
        if (item.key.sourceId == MediaKey.RECORDINGS_SOURCE) { lookUpAdBreaks(item); return@launch }
        if (!settings.current().skipSegments) return@launch
        val episode = item.type == MediaType.EPISODE
        // An episode is looked up through its series' ids, with its season and number.
        val ids = if (episode) skipShow else item
        val found = skipSegments.segments(ids?.tmdbId, ids?.imdbId, item.seasonNumber.takeIf { episode }, item.episodeNumber.takeIf { episode }, durationMs)
        _ui.update { if (it.item?.key == item.key) it.copy(skips = found) else it }
    }

    /** Skip ad by itself (Settings → Ad breaks in recordings); each break once, so seeking back into one stays. */
    private var autoSkipAds = false
    private val adsSkipped = HashSet<Long>()

    /** A recording's ad breaks, found on this TV after it finished; an older recording is looked over on its first play. */
    private suspend fun lookUpAdBreaks(item: MediaItem) {
        val mode = settings.current().adBreaks
        if (mode == com.magstrem.core.model.AdBreakMode.OFF) return
        val scan = runCatching { adBreaks.breaks(item.key.itemId.toLong()) }.getOrNull() ?: return
        autoSkipAds = mode == com.magstrem.core.model.AdBreakMode.AUTO
        adsSkipped.clear()
        val found = scan.breaks.map { com.magstrem.data.metadata.SkipSegment(com.magstrem.data.metadata.SkipKind.AD, it.startMs, it.endMs) }
        _ui.update { if (it.item?.key == item.key) it.copy(skips = found) else it }
    }

    private fun autoSkipAd(c: LivePlayerController) {
        val seg = _ui.value.activeSkip ?: return
        if (!autoSkipAds || seg.kind != com.magstrem.data.metadata.SkipKind.AD || !adsSkipped.add(seg.startMs)) return
        c.seekTo(seg.endMs)
        val s = (seg.endMs - seg.startMs) / 1000
        _ui.update { it.copy(activeSkip = null, notice = "Skipped an ad break (${s / 60}:${"%02d".format(s % 60)})") }
    }

    /** Jumps past the intro / recap / credits (or, in a recording, the ad break) the playhead is in. */
    fun skipSegment() {
        val seg = _ui.value.activeSkip ?: return
        _controller.value?.seekTo(seg.endMs)
        _ui.update { it.copy(activeSkip = null) }
    }

    /**
     * Tunes the custom channel to what its schedule has on now, that far in (like live TV). [after] is the title that
     * just ended: if the schedule still shows it (its real length ran short of the listed one), the next one starts.
     */
    private suspend fun tuneCustom(after: MediaItem? = null) {
        val ch = customChannel ?: return
        var on = runCatching { customTv.onNow(ch) }.getOrNull()
        if (on != null && after != null && on.item.key == after.key) on = runCatching { customTv.onNow(ch, on.slot.stopMs) }.getOrNull()?.let { it.copy(offsetMs = 0) }
        if (on == null) { _ui.update { it.copy(error = "Nothing in your library matches ${ch.name} right now") }; return }
        play(on.item, fromStart = true, startAtMs = on.offsetMs)
        val nextTitle = on.next?.entry?.title
        _ui.update { it.copy(channelLine = ch.name + (nextTitle?.let { n -> "\u2003Next: $n" } ?: "") + if (on.slot.entry.estimated) "\u2003times approximate" else "") }
    }

    private suspend fun play(item: MediaItem, fromStart: Boolean, startAtMs: Long? = null) {
        flushHistory()
        _controller.value?.let { c -> scrobble?.stop(c.positionMs, c.durationMs) }
        // An episode is matched on WeTrakr through its series' ids.
        val show = if (item.type == MediaType.EPISODE) item.seriesKey?.let { k -> runCatching { library.item(k) }.getOrNull() } else null
        // A custom channel is dipped into mid-title: no scrobbles and no Continue Watching from it.
        scrobble = if (customChannel != null) null else weTrakr.session(item, show)
        sessionStart = System.currentTimeMillis()
        started = false
        skipsAsked = false
        skipShow = show
        _ui.update { VodUiState(item = item, subtitleStyle = it.subtitleStyle, afr = it.afr, pictureMode = it.pictureMode, channelLine = it.channelLine) }
        val chosen = pendingSource?.also { pendingSource = null }
        val opened = runCatching { chosen?.let { resolver.request(it, item, fromStart) } ?: library.playback(item, fromStart) }.getOrElse { e ->
            _ui.update { it.copy(error = e.message ?: "Cannot open this item") }
            return
        }
        val request = if (startAtMs != null) opened.copy(startPositionMs = startAtMs) else opened
        this.request = request
        _ui.update {
            it.copy(
                externalSubtitles = request.subtitles.any { s -> !s.embeddedCopy },
                canAutoSync = request.subtitles.any { s -> s.embeddedCopy } && request.subtitles.any { s -> !s.embeddedCopy },
                release = request.release ?: com.magstrem.core.playback.ReleaseName.of(null, request.url),
            )
        }
        _controller.value?.play(request)
        previews?.close()
        previews = if (runCatching { library.previewsAllowed(item) }.getOrDefault(false)) _controller.value?.seekPreviews() else null
        if (item.type == MediaType.EPISODE) viewModelScope.launch { _ui.update { it.copy(next = nextEpisode(item)) } }
    }

    private suspend fun nextEpisode(item: MediaItem): MediaItem? {
        val season = item.parentKey?.let { MediaItem(it, MediaType.SEASON, "", seriesKey = item.seriesKey) } ?: return null
        val episodes = runCatching { library.children(season) }.getOrDefault(emptyList()).sortedBy { it.episodeNumber ?: 0 }
        val i = episodes.indexOfFirst { it.key == item.key }
        return episodes.getOrNull(i + 1)
    }

    private fun onEnded() {
        if (customChannel != null) { val ended = _ui.value.item; viewModelScope.launch { tuneCustom(after = ended) }; return }
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        _controller.value?.let { c -> scrobble?.stop(c.durationMs ?: c.positionMs, c.durationMs) }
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
        if (customChannel != null) return
        val item = _ui.value.item ?: return
        val c = _controller.value ?: return
        val position = c.positionMs
        if (position <= 0 && state != PlaybackState.STOPPED) return
        runCatching { progress.save(item, position, c.durationMs ?: item.runtimeMs, state) }
    }

    private var request: PlaybackRequest? = null
    /** Time actually spent playing the current item (for local recommendations). */
    private var playedMs = 0L
    private var sessionStart = 0L

    private fun flushHistory() {
        val item = _ui.value.item ?: return
        val played = playedMs
        playedMs = 0
        if (played > 0) appScope.launch { runCatching { watchHistory.recordMedia(item, sessionStart, played) } }
    }
    private var previews: com.magstrem.core.player.SeekPreviews? = null
    private var scrubJob: kotlinx.coroutines.Job? = null
    private var previewJob: kotlinx.coroutines.Job? = null

    /**
     * Scrubbing: each press moves a target marker and shows the keyframe thumbnail there; the actual seek
     * happens once presses stop for a moment, so holding Fast-forward does not re-buffer at every step.
     */
    fun scrub(deltaMs: Long) {
        val c = _controller.value ?: return
        val base = _ui.value.scrubTargetMs ?: c.positionMs
        val target = (base + deltaMs).coerceIn(0, c.durationMs ?: Long.MAX_VALUE)
        _ui.update { it.copy(scrubTargetMs = target) }
        val p = previews
        if (p != null && (previewJob?.isActive != true || target / com.magstrem.core.player.SeekPreviews.BUCKET_MS != base / com.magstrem.core.player.SeekPreviews.BUCKET_MS)) {
            previewJob?.cancel()
            previewJob = viewModelScope.launch {
                val bmp = runCatching { p.frame(target) }.getOrNull() ?: return@launch
                _ui.update { if (it.scrubTargetMs != null) it.copy(preview = bmp) else it }
            }
        }
        scrubJob?.cancel()
        scrubJob = viewModelScope.launch {
            delay(SCRUB_COMMIT_MS)
            c.seekTo(target)
            _ui.update { it.copy(scrubTargetMs = null, preview = null) }
        }
    }

    /**
     * The device could not decode the file (codec/profile unsupported): ask the server for an H.264/AAC
     * transcode once, from the current position. Sources that cannot transcode keep the error.
     */
    private fun transcodeFallback() {
        val item = _ui.value.item ?: return
        if (_ui.value.transcoded) return
        val position = _controller.value?.positionMs ?: 0
        viewModelScope.launch {
            val fallback = runCatching { library.transcode(item, position) }.getOrNull() ?: return@launch
            _ui.update { it.copy(transcoded = true, notice = "This device can't decode the original file; playing a version converted by the server") }
            _controller.value?.play(fallback)
        }
    }

    fun cycleVideoDecoder() {
        val c = _controller.value ?: return
        val all = com.magstrem.core.player.DecoderChoice.entries
        c.setVideoDecoder(all[(c.state.value.videoDecoder.ordinal + 1) % all.size])
    }


    /** AI live captions on/off. Explains instead of silently failing (no source, no consent, passthrough audio). */
    fun toggleCaptions() {
        val c = _controller.value ?: return
        if (c.captions.status.value !is com.magstrem.core.player.CaptionEngine.Status.Off) { c.captions.stop(); return }
        viewModelScope.launch {
            val cfg = settings.current().captions
            val provider = try { captionProviders.current() } catch (e: com.magstrem.core.data.CaptionConsentException) {
                _ui.update { u -> u.copy(notice = "Allow sending audio to ${e.host} in Settings → AI live captions first") }; return@launch
            } catch (e: Exception) { _ui.update { u -> u.copy(notice = e.message ?: "Captions are not set up") }; return@launch }
            if (provider == null) { _ui.update { u -> u.copy(notice = "Choose a caption source in Settings → AI live captions") }; return@launch }
            c.captions.start(provider, cfg.language.ifBlank { null }, cfg.translateToEnglish) { c.positionMs }
            _ui.update { u -> u.copy(notice = if (provider.remoteHost != null) "AI captions on (audio is sent to ${provider.remoteHost})" else "AI captions on (processed on this TV)") }
            kotlinx.coroutines.delay(5_000)
            if (!c.decodedAudioSeen && c.captions.status.value !is com.magstrem.core.player.CaptionEngine.Status.Off) {
                _ui.update { u -> u.copy(notice = "Captions can't hear Dolby/DTS passthrough audio; switch audio output to PCM or pick a stereo track") }
            }
        }
    }

    val captionDelayMs: Long get() = captionDelay
    private var captionDelay = 0L

    fun cycleSpeed() { _controller.value?.let { c -> c.setSpeed(PlaybackSpeeds.next(c.state.value.speed)) } }

    /** Volume boost steps: off → +6 dB → +12 dB. */
    /** Fit → Stretch → Zoom; remembered for every channel and film. */
    fun cyclePictureMode() {
        val next = _ui.value.pictureMode.next()
        _ui.update { it.copy(pictureMode = next) }
        viewModelScope.launch { settings.setPictureMode(next) }
    }

    /** Audio sync: [deltaMs] moves the sound later (positive) or earlier; 0 resets. Remembered. */
    fun adjustAudioDelay(deltaMs: Int) {
        val c = _controller.value ?: return
        c.setAudioDelayMs(if (deltaMs == 0) 0 else c.state.value.audioDelayMs + deltaMs)
        val v = c.state.value.audioDelayMs
        viewModelScope.launch { settings.setAudioDelayMs(v) }
    }

    fun cycleBoost() {
        val c = _controller.value ?: return
        c.setVolumeBoostDb(when (c.state.value.volumeBoostDb) { 0 -> 6; 6 -> 12; else -> 0 })
    }

    fun nudgeSubtitles(deltaMs: Long) {
        val c = _controller.value ?: return
        c.setSubtitleOffset(c.state.value.subtitleOffsetMs + deltaMs)
    }

    fun resetSubtitleTiming() = _controller.value?.setSubtitleOffset(0)

    /** Sync by ear, step 1: the viewer heard a line of dialogue. */
    fun markHeard() = _ui.update { it.copy(heardAtMs = _controller.value?.positionMs, notice = "Now press \"Saw it\" when that line's subtitle appears") }

    /** Step 2: its subtitle appeared; shift by the difference. */
    fun markSaw() {
        val c = _controller.value ?: return
        val heard = _ui.value.heardAtMs ?: return
        val delta = SubtitleSync.byEar(heard, c.positionMs)
        c.setSubtitleOffset(c.state.value.subtitleOffsetMs + delta)
        _ui.update { it.copy(heardAtMs = null, notice = "Subtitles moved ${"%+.1f".format(delta / 1000.0)} s") }
    }

    /** AutoSync: align the external subtitles to the timeline of an embedded track exported by the server. */
    fun autoSync() {
        val c = _controller.value ?: return
        val subs = request?.subtitles ?: return
        val reference = subs.firstOrNull { it.embeddedCopy } ?: return
        val target = subs.firstOrNull { !it.embeddedCopy } ?: return
        _ui.update { it.copy(notice = "Matching subtitle timing…") }
        viewModelScope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SubtitleSync.autoOffset(c.loadSubtitleCues(reference), c.loadSubtitleCues(target)) }
            }.getOrNull()
            if (result == null) {
                _ui.update { it.copy(notice = "Could not match the subtitles to the video; use Heard it / Saw it instead") }
                return@launch
            }
            c.setSubtitleOffset(result.offsetMs)
            _ui.update { it.copy(notice = "Subtitles synced (${"%+.1f".format(result.offsetMs / 1000.0)} s, ${result.matchedCues} lines matched)") }
        }
    }

    fun clearNotice() = _ui.update { it.copy(notice = null) }

    /** "Find subtitles": what OpenSubtitles offers for the title playing. */
    data class SubtitleSearch(
        val loading: Boolean = false,
        val results: List<com.magstrem.core.data.subtitles.SubtitleResult> = emptyList(),
        val error: String? = null,
        /** The languages searched (empty: all). */
        val languages: List<String> = emptyList(),
        val fetching: Long? = null,
    )
    private val _subtitleSearch = MutableStateFlow(SubtitleSearch())
    val subtitleSearch: StateFlow<SubtitleSearch> = _subtitleSearch.asStateFlow()
    val hasOpenSubtitlesKey: Boolean get() = openSubtitles.hasKey()

    /** Searches in the viewer's subtitle language (else the TV's), or every language with [allLanguages]. */
    fun findSubtitles(allLanguages: Boolean = false) = viewModelScope.launch {
        val item = _ui.value.item ?: return@launch
        val languages = if (allLanguages) emptyList() else listOf(
            settings.current().preferredSubtitleLanguage ?: java.util.Locale.getDefault().language.ifBlank { "en" },
        )
        _subtitleSearch.value = SubtitleSearch(loading = true, languages = languages)
        _subtitleSearch.value = runCatching { openSubtitles.search(item, languages) }.fold(
            { SubtitleSearch(results = it, languages = languages, error = if (it.isEmpty()) "No subtitles found" + (if (languages.isEmpty()) "" else " in ${languages.joinToString()}") else null) },
            { e -> SubtitleSearch(languages = languages, error = (e as? com.magstrem.core.data.subtitles.SubtitleException)?.message ?: "OpenSubtitles could not be reached") },
        )
    }

    /** Downloads [result] (or takes it from the cache) and shows it. */
    fun pickSubtitle(result: com.magstrem.core.data.subtitles.SubtitleResult) = viewModelScope.launch {
        val c = _controller.value ?: return@launch
        _subtitleSearch.update { it.copy(fetching = result.fileId, error = null) }
        runCatching { openSubtitles.fetch(result) }
            .onSuccess { sub ->
                c.addSubtitle(sub)
                _ui.update { it.copy(externalSubtitles = true, notice = "Subtitles added: ${sub.label}") }
                _subtitleSearch.update { it.copy(fetching = null) }
            }
            .onFailure { e ->
                _subtitleSearch.update { it.copy(fetching = null, error = (e as? com.magstrem.core.data.subtitles.SubtitleException)?.message ?: "The subtitle could not be downloaded") }
            }
    }

    fun togglePause() = _controller.value?.togglePause()
    fun seekBy(ms: Long) = _controller.value?.seekBy(ms)
    fun seekTo(ms: Long) = _controller.value?.seekTo(ms)
    fun restart() = _controller.value?.seekTo(0)
    fun selectAudio(o: TrackOption) = _controller.value?.selectAudio(o)
    fun selectSubtitle(o: TrackOption?) = _controller.value?.selectSubtitle(o)

    fun onStart() = _controller.value?.resumePlayback()
    fun onStop() {
        flushHistory()
        viewModelScope.launch { save(PlaybackState.STOPPED) }
        _controller.value?.suspendPlayback()
    }

    override fun onCleared() {
        flushHistory()
        val item = _ui.value.item
        val c = _controller.value
        c?.let { scrobble?.stop(it.positionMs, it.durationMs) }
        if (item != null && c != null && customChannel == null) {
            val pos = c.positionMs
            val dur = c.durationMs ?: item.runtimeMs
            // viewModelScope is already cancelled here: persist on the application scope.
            appScope.launch { runCatching { progress.save(item, pos, dur, PlaybackState.STOPPED) } }
        }
        previews?.close()
        gate.release()
        c?.release()
        _controller.value = null
    }

    private companion object { const val SCRUB_COMMIT_MS = 900L }
}
