@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.SeekableSourceOpener
import com.magstrem.core.playback.Gain
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderManager
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderMode
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import com.magstrem.core.playback.StallWatchdog
import com.magstrem.core.playback.SubtitleCue
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import com.magstrem.core.model.metaLine

/** Creates controllers; one per player screen so decoders are released with the screen. */
class LivePlayerFactory @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val openers: Set<@JvmSuppressWildcards SeekableSourceOpener>,
    private val vodCache: VodCache,
    private val audioPolicy: AudioOutputPolicy,
) {
    fun create(scope: CoroutineScope, profile: BufferProfile, options: PlayerOptions = PlayerOptions()): LivePlayerController =
        LivePlayerController(context, http, scope, profile, openers, options, if (options.vodDiskCache) vodCache else null, audioPolicy = audioPolicy)

    /**
     * A small live preview (guide, Live TV, Home). It lives on its own, not tied to the screen that made it,
     * so the full-screen player can take it over through [PlayerHandoff] while it keeps playing.
     */
    fun createPreview(profile: BufferProfile, maxVideoHeight: Int? = null, audible: Boolean = true): LivePlayerController =
        createDetached(profile, PlayerOptions(FrameRateMode.OFF, vodDiskCache = false, audioFocus = audible, memoryShare = 2)).also { c -> maxVideoHeight?.let(c::setMaxVideoHeight) }

    /**
     * A player that lives on its own rather than with the screen that made it, so it can be handed on through
     * [PlayerHandoff] while it plays: a preview going full screen, or the full-screen player going back to
     * the guide's preview window. Whoever holds it last releases it.
     */
    fun createDetached(profile: BufferProfile, options: PlayerOptions): LivePlayerController =
        LivePlayerController(
            context, http, CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate), profile, openers,
            options, if (options.vodDiskCache) vodCache else null, ownsScope = true, audioPolicy = audioPolicy,
        )
}

/**
 * Per-screen player options taken from the app settings. [audioFocus]: the player takes the audio focus, so
 * the Assistant or another app's sound ducks or pauses it; off for players that must not pause one another
 * (MultiView windows) or make no sound (a muted preview).
 */
data class PlayerOptions(
    val frameRateMode: FrameRateMode = FrameRateMode.SEAMLESS,
    val vodDiskCache: Boolean = true,
    val audioFocus: Boolean = true,
    /** How many players share the media memory at once (MultiView windows; a preview and the full-screen player). */
    val memoryShare: Int = 1,
    /** Ask for tunnelled playback (used only where the TV's decoders support it). */
    val tunneling: Boolean = false,
    /** FFmpeg audio as the fallback when the TV lacks a decoder (on by default; see [MagRenderersFactory]). */
    val softwareAudio: Boolean = true,
)

/** Declares the (possibly empty) set of custom-protocol openers; data modules contribute to it. */
@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
abstract class PlayerModule {
    @dagger.multibindings.Multibinds
    abstract fun seekableSourceOpeners(): Set<SeekableSourceOpener>
}

/**
 * Live-TV oriented wrapper around ExoPlayer. Must be used from the main thread.
 *
 * - Buffer sizes come from [BufferProfile]; the live target offset keeps HLS near the live edge.
 * - Network failures retry with exponential backoff; falling behind the live window re-syncs to live.
 * - Hardware decoders are preferred; `enableDecoderFallback` lets Media3 try the next decoder
 *   (including software) when one fails to initialise.
 * - Startup time (play() → first rendered frame) is measured for every tune.
 *
 * [VERIFIED: Jetpack Compose TV Standard] is NOT claimed here: this logic is unit-compiled but has not
 * been run on a physical TV device in this environment.
 */
class LivePlayerController internal constructor(
    context: Context,
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val profile: BufferProfile,
    private val openers: Set<SeekableSourceOpener> = emptySet(),
    private val options: PlayerOptions = PlayerOptions(),
    private val vodCache: VodCache? = null,
    /** The controller made [scope] for itself and cancels it on [release]. */
    private val ownsScope: Boolean = false,
    /** Which encoded sound formats may go to the receiver untouched; null in tests that do not care. */
    private val audioPolicy: AudioOutputPolicy? = null,
) {
    val player: ExoPlayer
    private val appContext = context.applicationContext
    /** Media buffers in 64 KB pieces; handed back to the system whenever the player resets (stop, error, release). */
    private val allocator = androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    private val gain = GainAudioProcessor()
    private val tap = AudioTapProcessor()
    private val audioDelay = AudioDelayProcessor()
    /** AI live captions for this player (idle until started). */
    val captions = CaptionEngine(tap, scope)
    /** False when audio has only gone out as encoded passthrough so far (captions cannot hear it). */
    val decodedAudioSeen: Boolean get() = tap.sawPcm
    private val decoders = DecoderManager()
    /** FFmpeg was already tried for the current item after a decoder error (never loops). */
    private var ffmpegRetried = false

    /**
     * The address said HLS (".m3u8") but the server answered with something that is not a playlist, usually the
     * raw MPEG-TS stream itself: this request is then opened as a plain stream and its content decides the format.
     */
    private var ignoreHint = false

    /**
     * The other way round: the address said nothing, and the answer turned out to be an HLS or DASH playlist (its
     * type). [head] holds the start of the last answer read as a plain stream, null when the format was known.
     */
    private var answeredAs: String? = null
    private var head: HeadRecorder? = null
    private val subtitleLoader = SubtitleLoader(http, openers, java.io.File(context.cacheDir, "subtitles"))
    private val watchdog = StallWatchdog()
    private val noPicture = com.magstrem.core.playback.NoPictureCheck()
    @androidx.annotation.VisibleForTesting internal var frozenPicture = com.magstrem.core.playback.FrozenPictureCheck()
    /** A frame was drawn since the stream was last opened (any open: tune, retry, re-open). */
    @Volatile private var frameSinceOpen = false
    private var watchdogJob: Job? = null
    /** External subtitles as currently sideloaded (possibly time-shifted copies). */
    private var sideloaded: List<ExternalSubtitle> = emptyList()
    private val session: MediaSession
    // Live playback is one HTTP call for as long as the channel plays: no total-call timeout (the app-wide
    // client caps calls at 10 minutes), but a 30 s read timeout so stalls are detected and retried.
    private val okHttp = http.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var current: PlaybackRequest? = null

    /** Subtitle timing, read by the text renderer each frame. */
    private val subtitleShift = SubtitleShift()

    // ---- Single-connection recording: a tap on the player's own reads (see StreamTap) ----
    /** Sees every byte this player reads from the provider; recording sets its sink. */
    val streamTap = StreamTap()
    /** The stream prepared can be recorded from the tap: a progressive live stream (MPEG-TS and the like). */
    @Volatile var tapCapable: Boolean = false
        private set
    private val tapLock = Any()
    private var tapSink: com.magstrem.core.playback.TapSink? = null
    private var tapChannelId: Long? = null
    /**
     * Told (on a background thread) when a tapped recording ends without [stopTapRecording]: the player moved to
     * another channel, was released, or the file stopped taking bytes (storage too slow, full or removed).
     */
    @Volatile var onTapEnded: ((com.magstrem.core.playback.TapResult) -> Unit)? = null

    init {
        liveCount.incrementAndGet()
        // The file stopped taking bytes: finish it now rather than at the next stop.
        streamTap.onSinkFailed = { failed -> detachTap(failed)?.let(::finishInBackground) }
    }

    /**
     * Starts recording what this player is reading, into [sink]. No request is made: the bytes come from the
     * connection already open. False when the stream cannot be tapped (HLS, DASH, DRM, an archive) or a recording
     * already runs.
     */
    fun startTapRecording(sink: com.magstrem.core.playback.TapSink): Boolean = synchronized(tapLock) {
        val c = current
        if (!tapCapable || tapSink != null || c == null) return false
        tapSink = sink
        tapChannelId = c.channelId
        streamTap.attach(sink)
        true
    }

    /**
     * Stops the recording started with [startTapRecording], writes what is queued and closes its file; null when
     * none ran. Blocks until the file is finished, so call it off the main thread.
     */
    fun stopTapRecording(reason: String? = null): com.magstrem.core.playback.TapResult? = detachTap(null)?.close(reason)

    val isTapRecording: Boolean get() = synchronized(tapLock) { tapSink != null }

    /** Takes the running sink off the tap (only [expected] when given); the caller finishes its file. */
    private fun detachTap(expected: com.magstrem.core.playback.TapSink?): com.magstrem.core.playback.TapSink? = synchronized(tapLock) {
        val s = tapSink ?: return null
        if (expected != null && s !== expected) return null
        streamTap.attach(null)
        tapSink = null
        tapChannelId = null
        s
    }

    private fun finishInBackground(sink: com.magstrem.core.playback.TapSink) {
        Thread({ val result = sink.close(); onTapEnded?.invoke(result) }, "MagTapClose").apply { isDaemon = true }.start()
    }

    /** Ends a running recording without blocking the caller (channel change, release). */
    private fun endTapIfAny() { detachTap(null)?.let(::finishInBackground) }

    private var tuneStartedAt = 0L
    private var retryJob: Job? = null
    /** When the current run of failures began ([AutoReconnect]); 0 once the channel plays or another is tuned. */
    private var failingSinceMs = 0L
    /** Automatic re-opens of a failed live channel in the current run of failures. */
    private var autoReconnects = 0
    /** The stream was forced to its lowest quality after repeated stalls (see [watchStalls]). */
    private var qualityCapped = false
    private val startupSamples = ArrayDeque<Long>()
    private var hadFirstFrame = false
    /** The stream reached PLAYING since it was last opened: a live stream that ends after that was dropped by the provider. */
    private var playedSinceOpen = false
    /** When a live stream that ended was last opened again at once (see [onStreamEnded]). */
    private var endedReopenAtMs = 0L
    /** The picture moved to another screen's surface and has not drawn a frame there yet (see [HandoverCheck]). */
    private var handoverArmed = false
    @Volatile private var handoverFramed = false
    /** Since when the surface the picture moved to has existed (0 while it is not there). */
    private var handoverSurfaceSince = 0L
    /** The frame rate measured from the frames shown, for streams that do not declare one (most live MPEG-TS). */
    private val frameRates = com.magstrem.core.playback.FrameRateEstimator()
    @Volatile private var measuredFps: Float? = null
    private val frameTimes = androidx.media3.exoplayer.video.VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
        // On the playback thread, once per frame: the state changes only when the measured rate does.
        val fps = frameRates.onFrame(presentationTimeUs) ?: return@VideoFrameMetadataListener
        if (fps == measuredFps) return@VideoFrameMetadataListener
        measuredFps = fps
        _state.update { s ->
            val v = s.video ?: return@update s
            if (v.frameRate != null && !v.frameRateMeasured) s else s.copy(video = v.copy(frameRate = fps, frameRateMeasured = true))
        }
    }

    /** Media currently buffered ahead of the playhead, for the stats panel. */
    val bufferedMs: Long get() = player.totalBufferedDuration

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            _state.update { it.copy(droppedFrames = it.droppedFrames + droppedFrames) }
        }

        override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
            _state.update { it.copy(bandwidthKbps = bitrateEstimate / 1000) }
        }

        // The audio track the player really opened: this, not the stream's format, says whether the sound is
        // decoded here (PCM) or handed to the receiver as a bitstream.
        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            val out = AudioOutputPolicy.Rules.describeOutput(audioTrackConfig.encoding, Integer.bitCount(audioTrackConfig.channelConfig), audioPolicy?.route())
            _state.update { it.copy(audioOutput = out) }
        }

        // The sound as the decoder gets it: more exact than what a playlist announced for the track.
        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) = showSound(format)

        override fun onAudioTrackReleased(eventTime: AnalyticsListener.EventTime, audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            _state.update { it.copy(audioOutput = null) }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            refreshPhase()
            if (playbackState == Player.STATE_ENDED) onStreamEnded()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) = refreshPhase()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val cause = when {
                playWhenReady -> null
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> PauseCause.SOUND_TAKEN
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> PauseCause.HEADPHONES
                else -> PauseCause.VIEWER
            }
            if (cause != null && cause != PauseCause.VIEWER) {
                Log.i(TAG, "paused: $cause")
                com.magstrem.core.common.Breadcrumbs.add("paused: $cause, channel=${current?.channelId}")
            }
            _state.update { it.copy(pausedBy = cause) }
        }

        override fun onRenderedFirstFrame() {
            frameSinceOpen = true
            current?.let { soundOnly -= it.channelId }
            // Media3 reports a first frame again for each new surface: the picture reached the screen it moved to.
            handoverFramed = true
            if (tuneStartedAt == 0L) return
            val ms = SystemClock.elapsedRealtime() - tuneStartedAt
            tuneStartedAt = 0L
            hadFirstFrame = true
            failingSinceMs = 0L
            autoReconnects = 0
            startupSamples.addLast(ms)
            while (startupSamples.size > 25) startupSamples.removeFirst()
            val median = startupSamples.sorted()[startupSamples.size / 2]
            Log.i(TAG, "first frame after ${ms}ms (median of ${startupSamples.size}: ${median}ms)")
            _state.update { it.copy(lastStartupMs = ms, medianStartupMs = median, retryAttempt = 0, recoveryNote = null) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) = refreshVideo()

        override fun onTracksChanged(tracks: Tracks) {
            refreshVideo()
            // The track chosen now, not player.audioFormat: that is still the previous track's (or none) at this point.
            showSound(selected(tracks, C.TRACK_TYPE_AUDIO))
            _state.update {
                it.copy(
                    audioTracks = options(tracks, C.TRACK_TYPE_AUDIO),
                    textTracks = options(tracks, C.TRACK_TYPE_TEXT),
                    // What is really shown: a preferred subtitle language can switch subtitles on by itself.
                    subtitlesEnabled = tracks.groups.any { g -> g.type == C.TRACK_TYPE_TEXT && g.isSelected },
                    chapters = chaptersOf(tracks),
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val request = current ?: return
            val outputLost = soundOutputLost(error.errorCode, soundOutput.changedRecently)
            if (!outputLost && tryFfmpeg(error, request)) return
            if (shouldIgnoreHint(error.errorCode, answeredAs ?: mimeHint(request.url), ignoreHint)) {
                Log.i(TAG, "not a playlist (${error.errorCodeName}); opening as a plain stream")
                ignoreHint = true
                answeredAs = null
                playlistChannels -= request.channelId
                prepare(request, keepSubtitles = true)
                return
            }
            if (!ignoreHint && answeredAs == null && error.errorCode in NOT_A_STREAM) head?.kind()?.let { kind ->
                Log.i(TAG, "a ${kind.name} playlist behind a plain address; opening it as one")
                answeredAs = if (kind == com.magstrem.core.playback.StreamHead.Kind.HLS) MimeTypes.APPLICATION_M3U8 else MimeTypes.APPLICATION_MPD
                if (request.isLive) answeredAs?.let { playlistChannels[request.channelId] = it }
                prepare(request, keepSubtitles = true)
                return
            }
            // An archive the server says is not there (or not there any more) does not come back by asking again.
            val code = httpStatus(error)
            if (request.archive && code in ARCHIVE_GONE) {
                Log.w(TAG, "archive refused: HTTP $code for ${com.magstrem.core.common.Redaction.url(request.url)}")
                _state.update {
                    it.copy(
                        phase = PlaybackPhase.ERROR, errorKind = PlaybackErrorKind.ARCHIVE_UNAVAILABLE, recoveryNote = null,
                        error = if (code == 403) "The provider refused the archive for this time (HTTP 403). Your account may not include catch-up."
                        else "The provider has no archive for this time (HTTP $code). It may have expired, or this channel does not record it.",
                    )
                }
                return
            }
            when {
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    Log.i(TAG, "behind live window, re-syncing")
                    // Live: back to the live edge. Archive: to the oldest part still available, never to live.
                    if (request.isLive) player.seekToDefaultPosition() else player.seekTo(0)
                    player.prepare()
                }
                outputLost || error.errorCode in RETRYABLE -> {
                    val attempt = _state.value.retryAttempt + 1
                    if (attempt > MAX_RETRIES) {
                        fail(error)
                        return
                    }
                    _state.update { it.copy(phase = PlaybackPhase.RECOVERING, retryAttempt = attempt, error = null, recoveryNote = "${if (outputLost) "The TV's sound was interrupted: opening again" else "Connection lost: reconnecting"} (attempt $attempt of $MAX_RETRIES)") }
                    retryJob = scope.launch {
                        delay(com.magstrem.core.playback.RetryBackoff.delayMs(attempt)) // about 0.5 s, 1 s, 2 s, 4 s
                        if (current?.channelId == request.channelId) prepare(here(request), keepSubtitles = true)
                    }
                }
                else -> fail(error)
            }
        }
    }

    private var duckJob: Job? = null
    private var mutedByApp = false
    private val soundOutput = SoundOutputWatch(context) { player.setHandleAudioBecomingNoisy(it) }

    /**
     * Network back (Wi-Fi or Ethernet reconnects, the TV wakes from standby onto a network): a stream that is
     * retrying, or that failed on the network, is opened again at once with a fresh retry budget, instead of waiting
     * out the backoff or a press of Retry. A film carries on where the viewer was.
     */
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            scope.launch {
                val request = current ?: return@launch
                if (!Reconnect.onNetworkBack(_state.value)) return@launch
                Log.i(TAG, "network available: reopening the stream")
                retryJob?.cancel()
                _state.update { it.copy(phase = PlaybackPhase.RECOVERING, retryAttempt = 0, error = null, reconnectInSec = null, recoveryNote = "Network back: reconnecting") }
                prepare(here(request), keepSubtitles = true)
            }
        }
    }

    init {
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
        // Media buffers live on the Java heap: cap them by the heap this TV gives the app, shared between the
        // players running together, so a 2 GB TV does not collect garbage (or run out) while playing.
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(allocator)
            .setBufferDurationsMs(profile.minBufferMs, profile.maxBufferMs, profile.bufferForPlaybackMs, profile.bufferForPlaybackAfterRebufferMs)
            .setTargetBufferBytes(com.magstrem.core.playback.BufferBudget.targetBytes(am.memoryClass, am.isLowRamDevice, options.memoryShare))
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderers = MagRenderersFactory(context, gain, tap, audioDelay, audioPolicy, softwareAudio = options.softwareAudio, subtitleShift = subtitleShift).setDecoderManager(decoders)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        player = ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector(context).also { ts ->
                // Media3 enables tunnelling only when the selected audio and video renderers both support it.
                if (options.tunneling) ts.setParameters(ts.buildUponParameters().setTunnelingEnabled(true))
            })
            // Only while headphones are connected: see [SoundOutputWatch].
            .setHandleAudioBecomingNoisy(false)
            .setAudioAttributes(MEDIA_AUDIO, options.audioFocus)
            .build()
        applyFrameRateMode(options.frameRateMode)
        decoders.attach(player)
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        player.setVideoFrameMetadataListener(frameTimes)
        soundOutput.start()
        session = MediaSession.Builder(context, player).setId("magstrem-live-${sessionIds.incrementAndGet()}").build()
        watchdogJob = scope.launch { watchStalls() }
        // A trailer with sound lowers this player (it keeps playing); restored when the trailer collapses.
        duckJob = scope.launch { com.magstrem.core.common.PlaybackDuck.scale.collect { applyVolume() } }
    }

    private fun applyVolume() {
        player.volume = if (mutedByApp) 0f else com.magstrem.core.common.PlaybackDuck.playerVolume(com.magstrem.core.common.PlaybackDuck.scale.value, options.audioFocus)
    }

    /**
     * Stall auto-resume: a stream stuck in BUFFERING without an error (dead CDN connection, server stopped
     * sending) is re-opened at the same position after 12 s, up to three times until it plays again.
     */
    private suspend fun watchStalls() {
        while (true) {
            delay(1_000)
            val now = SystemClock.elapsedRealtime()
            when {
                player.playbackState == Player.STATE_BUFFERING && player.playWhenReady && retryJob?.isActive != true -> watchdog.onBuffering(now)
                // Live: a picture and sound that freeze while the player still says it plays leave the position
                // standing still; that is re-opened like a stall.
                player.isPlaying -> if (current?.isLive == true) watchdog.onPlayingAt(now, player.currentPosition) else watchdog.onPlaying()
                else -> watchdog.onIdle()
            }
            if (checkHandover(now)) continue
            // Sound but no picture (a live stream with a video track that never draws): opened again once.
            val live = current?.takeIf { it.isLive }
            val groups = player.currentTracks.groups
            val hasVideo = groups.any { g -> g.type == C.TRACK_TYPE_VIDEO }
            val videoSelected = groups.any { g -> g.type == C.TRACK_TYPE_VIDEO && g.isSelected }
            val canDraw = player.surfaceSize.width != 0 // ZERO: no surface (UNKNOWN, -1: a surface of unknown size)
            if (live != null && noPicture.sample(
                    now, playing = player.isPlaying,
                    videoSelected = PictureExpectation.missing(
                        hasVideo, videoSelected, audioSelected = groups.any { g -> g.type == C.TRACK_TYPE_AUDIO && g.isSelected },
                        expected = live.expectsPicture && live.channelId !in soundOnly,
                    ),
                    canDraw = canDraw, drewFrame = frameSinceOpen,
                )
            ) {
                Log.i(TAG, "sound but no picture; re-opening once")
                // Without a video track at all it may be radio under a plain name: interrupted once, not on every visit.
                if (!hasVideo) soundOnly += live.channelId
                _state.update { it.copy(recoveryNote = "Sound but no picture: opening the channel again") }
                prepare(live)
                continue
            }
            // The picture stopped while the sound goes on (the position moves, so the stall watchdog sees nothing).
            if (live != null && frozenPicture.sample(now, player.isPlaying, videoSelected && canDraw && frameSinceOpen, videoFrameCounters().first)) {
                Log.i(TAG, "picture frozen while the sound plays; re-opening")
                _state.update { it.copy(stallRecoveries = it.stallRecoveries + 1, recoveryNote = "The picture froze: opening the channel again") }
                prepare(live, keepSubtitles = true)
                continue
            }
            if (watchdog.shouldRecover(now)) {
                val c = current ?: continue
                val frozen = watchdog.lastWasFrozen
                Log.i(TAG, "${if (frozen) "picture frozen" else "stalled while buffering"}; re-opening (attempt ${watchdog.recoveries})")
                // A stream that stalls again after being re-opened, and that offers lower qualities: take the lowest.
                val stepDown = !qualityCapped && _state.value.stallRecoveries >= 1 && hasVideoChoices()
                if (stepDown) {
                    qualityCapped = true
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setForceLowestBitrate(true).build()
                }
                _state.update {
                    it.copy(
                        stallRecoveries = it.stallRecoveries + 1, qualityLowered = it.qualityLowered || stepDown,
                        recoveryNote = when {
                            stepDown -> "Stalled again: switching to the lowest quality to keep it playing"
                            frozen -> "The picture froze: opening the channel again"
                            else -> "The stream stalled: opening it again"
                        },
                    )
                }
                prepare(here(c), keepSubtitles = true)
            }
        }
    }

    /**
     * A decoder could not start or failed mid-stream (a codec/profile the TV lacks, or a buggy hardware
     * decoder): switch that track type to FFmpeg once and re-open at the same position, before reporting
     * the error (on-demand sources may then still fall back to server transcoding).
     */
    private fun tryFfmpeg(error: PlaybackException, request: PlaybackRequest): Boolean {
        if (ffmpegRetried || errorKind(error.errorCode) != PlaybackErrorKind.UNSUPPORTED_FORMAT || !ffmpegAvailable) return false
        val mime = (error as? androidx.media3.exoplayer.ExoPlaybackException)
            ?.takeIf { it.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER }?.rendererFormat?.sampleMimeType
        val audio = mime != null && MimeTypes.isAudio(mime)
        if (mime != null && !FfmpegLibrary.supportsFormat(mime)) return false
        ffmpegRetried = true
        if (audio) decoders.selectAudioDecoder(DecoderMode.FFMPEG) else decoders.selectVideoDecoder(DecoderMode.FFMPEG)
        Log.i(TAG, "decoder error (${error.errorCodeName}) for ${mime ?: "unknown format"}; retrying with FFmpeg")
        _state.update {
            it.copy(
                phase = PlaybackPhase.RECOVERING, error = null,
                audioDecoder = if (audio) DecoderChoice.FFMPEG else it.audioDecoder,
                videoDecoder = if (audio) it.videoDecoder else DecoderChoice.FFMPEG,
                decoderNotice = "This TV could not decode the ${if (audio) "audio" else "video"}; using the FFmpeg software decoder",
            )
        }
        prepare(here(request), keepSubtitles = true)
        return true
    }

    /** Whether the bundled FFmpeg libraries loaded on this device. */
    val ffmpegAvailable: Boolean by lazy { runCatching { FfmpegLibrary.isAvailable() }.getOrDefault(false) }

    /** Manual decoder choice from the player (e.g. a hardware decoder that shows artefacts on one channel). */
    fun setVideoDecoder(choice: DecoderChoice) {
        decoders.selectVideoDecoder(choice.toMode())
        _state.update { it.copy(videoDecoder = choice) }
        reopenHere()
    }

    fun setAudioDecoder(choice: DecoderChoice) {
        decoders.selectAudioDecoder(choice.toMode())
        _state.update { it.copy(audioDecoder = choice) }
        reopenHere()
    }

    private fun reopenHere() {
        val c = current ?: return
        if (player.playbackState == Player.STATE_IDLE && player.playerError == null) return
        prepare(here(c), keepSubtitles = true)
    }

    /**
     * [request] to open again where the viewer is: live at the live edge; on-demand (films, episodes, catch-up) at
     * the current position, not where it was first opened. Callers keep the subtitles loaded so far, including any
     * the viewer added while watching.
     */
    private fun here(request: PlaybackRequest) =
        if (request.isLive) request else request.copy(startPositionMs = player.currentPosition.coerceAtLeast(0))

    private fun DecoderChoice.toMode() = when (this) {
        DecoderChoice.AUTO -> DecoderMode.AUTO
        DecoderChoice.HARDWARE -> DecoderMode.HARDWARE
        DecoderChoice.FFMPEG -> DecoderMode.FFMPEG
    }

    // ALWAYS is applied by DisplayModeEffect at the window level; ExoPlayer's own switching stays off then.
    private fun applyFrameRateMode(mode: FrameRateMode) = player.setVideoChangeFrameRateStrategy(
        if (mode == FrameRateMode.SEAMLESS) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF,
    )

    /** What is playing (or was last asked to play). */
    val request: PlaybackRequest? get() = current

    /**
     * This player's picture is moving to another screen's surface (a preview going full screen, or full screen going
     * back to the guide's window): if no frame reaches the new surface soon after it exists, the stream is re-opened
     * ([HandoverCheck]), so the move never leaves a black screen.
     */
    fun expectPictureOnNewSurface() {
        handoverArmed = true
        handoverFramed = false
        handoverSurfaceSince = 0L
    }

    /** One watchdog tick of [HandoverCheck]; true when it re-opened the stream. */
    private fun checkHandover(now: Long): Boolean {
        if (!handoverArmed) return false
        if (handoverFramed) { handoverArmed = false; return false }
        // A real surface (a SurfaceView reports its size); ZERO is none, UNKNOWN is a bare surface this app never uses.
        if (player.surfaceSize.width > 0) { if (handoverSurfaceSince == 0L) handoverSurfaceSince = now } else handoverSurfaceSince = 0L
        val c = current ?: return false
        val reopen = HandoverCheck.shouldReopen(
            armed = true, framed = false,
            surfaceForMs = if (handoverSurfaceSince == 0L) 0L else now - handoverSurfaceSince,
            video = player.currentTracks.groups.any { g -> g.type == C.TRACK_TYPE_VIDEO && g.isSelected },
            wanted = player.playWhenReady, failed = player.playerError != null,
        )
        if (!reopen) return false
        handoverArmed = false
        Log.i(TAG, "no picture on the new surface after the move; re-opening")
        com.magstrem.core.common.Breadcrumbs.add("handover: no frame on the new surface, channel=${c.channelId}; re-opened")
        _state.update { it.copy(recoveryNote = "No picture after the move: opening the channel again") }
        prepare(here(c), keepSubtitles = true)
        return true
    }

    /**
     * A live channel never ends by itself: STATE_ENDED on one means the provider closed the connection (dropped,
     * kicked by another connection, a server restart), and the player would otherwise sit on a dead picture. Opened
     * again at once; if it keeps ending within [ENDED_QUICK_REOPEN_MS], the usual countdown between tries. Not for a
     * stream that never played (nothing to get back) or films, episodes and catch-up, which do end.
     */
    private fun onStreamEnded() {
        val request = current?.takeIf { it.isLive && !it.archive } ?: return
        if (!playedSinceOpen) return
        playedSinceOpen = false
        val now = SystemClock.elapsedRealtime()
        Log.i(TAG, "live stream ended; re-opening")
        com.magstrem.core.common.Breadcrumbs.add("live stream ended, channel=${request.channelId}; re-opening")
        if (endedReopenAtMs == 0L || now - endedReopenAtMs > ENDED_QUICK_REOPEN_MS) {
            endedReopenAtMs = now
            _state.update { it.copy(phase = PlaybackPhase.RECOVERING, recoveryNote = "The stream stopped: opening it again") }
            prepare(here(request), keepSubtitles = true)
        } else {
            _state.update { it.copy(phase = PlaybackPhase.ERROR, error = "The stream keeps stopping", errorKind = PlaybackErrorKind.NETWORK, reconnectInSec = null) }
            scheduleReconnect(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
    }

    /** The first-picture check after a move is waiting (tests). */
    val pictureCheckArmed: Boolean get() = handoverArmed

    /**
     * A preview taken over by the full-screen player: lift the preview's size cap (HLS and DASH move up to a
     * full-size variant at their next segment; nothing is re-opened) and use the viewer's frame-rate setting.
     * [newSurface] when the picture moves into another view (no shared video layer): the first-picture check then
     * waits for it there.
     */
    fun useFullScreen(frameRateMode: FrameRateMode, newSurface: Boolean = true) {
        if (newSurface) expectPictureOnNewSurface()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().build()
        applyFrameRateMode(frameRateMode)
        setMuted(false)
        player.setAudioAttributes(MEDIA_AUDIO, true)
        checkFullScreen()
    }

    private var fullScreenCheck: Job? = null

    /**
     * The viewer just asked to watch this channel full screen. Whatever paused or stopped the player on the way there,
     * other than the viewer, it goes on: a pause is lifted (which takes the sound back) and a stopped stream is opened
     * again. Watched for the first seconds only, so a pause for a good reason later on stays one.
     */
    private fun checkFullScreen() {
        fullScreenCheck?.cancel()
        fullScreenCheck = scope.launch {
            val until = SystemClock.elapsedRealtime() + FULL_SCREEN_CHECK_MS
            while (SystemClock.elapsedRealtime() < until) {
                delay(250)
                val c = current ?: continue
                val s = _state.value
                if (retryJob?.isActive == true || s.phase == PlaybackPhase.ERROR || s.pausedBy == PauseCause.VIEWER) continue
                val stopped = player.playbackState == Player.STATE_IDLE
                if (!stopped && player.playWhenReady) continue
                Log.i(TAG, "full screen found the player ${if (stopped) "stopped" else "paused"}; carrying on")
                com.magstrem.core.common.Breadcrumbs.add("full screen: player ${if (stopped) "stopped" else "paused (${s.pausedBy})"}, channel=${c.channelId}; carrying on")
                if (stopped) prepare(here(c), keepSubtitles = true) else player.play()
            }
        }
    }

    /** MultiView: cap the video rendition (HLS/DASH pick a smaller variant; decoders get a hint). */
    /**
     * Caps the picture this player decodes (MultiView windows, small previews). Windows of 720p and below are
     * also held to 30 frames per second when the stream offers a choice, halving decoder work per window.
     */
    fun setMaxVideoHeight(height: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(height * 16 / 9, height)
            .setMaxVideoFrameRate(if (height <= 720) 30 else Int.MAX_VALUE)
            .build()
    }

    /** MultiView: only the focused window is audible. */
    fun setMuted(muted: Boolean) { mutedByApp = muted; applyVolume() }

    /** Cumulative (rendered, dropped) video frames of the current decoder, for MultiView's smoothness check. */
    fun videoFrameCounters(): Pair<Int, Int> {
        val c = player.videoDecoderCounters ?: return 0 to 0
        c.ensureUpdated()
        return c.renderedOutputBufferCount to c.droppedBufferCount
    }

    /** Volume boost in dB (0 = off). Affects decoded audio only; passthrough audio is never altered. */
    fun setVolumeBoostDb(db: Int) {
        gain.gain = Gain.dbToLinear(db.toFloat())
        _state.update { it.copy(volumeBoostDb = db) }
    }

    /** Audio sync: positive moves the sound later, negative earlier (decoded audio; see [AudioDelayProcessor]). */
    fun setAudioDelayMs(ms: Int) {
        audioDelay.delayMs = ms
        _state.update { it.copy(audioDelayMs = audioDelay.delayMs) }
    }

    /**
     * Languages picked automatically when a stream offers several: [audio] for the sound track; [subtitles]
     * switches subtitles on in that language whenever the stream has them (null: none until the viewer asks).
     */
    fun setLanguagePreferences(audio: String?, subtitles: String?) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(audio)
            .setPreferredTextLanguage(subtitles)
            .setSelectUndeterminedTextLanguage(false)
            .build()
    }

    /** Playback speed for on-demand content; pitch is preserved. */
    fun setSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    /** The sideloaded file the viewer just added: marked default so it is the one shown. */
    private var chosenSideload: String? = null

    /**
     * Moves the subtitles by [offsetMs] (positive = later, negative = earlier), embedded and external tracks alike.
     * Applied in the text renderer: no re-prepare and no rebuffer. Kept across channels and items until changed.
     */
    fun setSubtitleOffset(offsetMs: Long) {
        val ms = offsetMs.coerceIn(-MAX_SUBTITLE_OFFSET_MS, MAX_SUBTITLE_OFFSET_MS)
        subtitleShift.offsetMs = ms
        _state.update { it.copy(subtitleOffsetMs = ms) }
    }

    /**
     * Adds a subtitle file found while playing (OpenSubtitles, a local file) and switches to it. The stream is
     * prepared again at the current position, so this one change rebuffers briefly.
     */
    fun addSubtitle(sub: ExternalSubtitle) {
        val c = current ?: return
        if (sideloaded.any { it.url == sub.url }) return
        sideloaded = sideloaded + sub
        chosenSideload = sub.url
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguage(sub.language).build()
        _state.update { it.copy(subtitlesEnabled = true) }
        prepare(c.copy(subtitles = c.subtitles + sub, startPositionMs = player.currentPosition), keepSubtitles = true)
    }

    /** Thumbnail source for scrubbing the current on-demand item, or null when not possible. */
    fun seekPreviews(): SeekPreviews? {
        val c = current ?: return null
        if (c.isLive || !SeekPreviews.supports(c.url)) return null
        return SeekPreviews(c.url, c.headers, openers)
    }

    /** Subtitle text for timing tools (AutoSync); blocking, call off the main thread. */
    fun loadSubtitleCues(sub: ExternalSubtitle): List<SubtitleCue> = subtitleLoader.cues(sub)

    fun play(request: PlaybackRequest) {
        retryJob?.cancel()
        failingSinceMs = 0L
        autoReconnects = 0
        // A recording belongs to the channel it started on: another channel ends it (its file is finished first).
        if (synchronized(tapLock) { tapSink != null && tapChannelId != request.channelId }) endTapIfAny()
        ffmpegRetried = false
        ignoreHint = false
        answeredAs = if (request.isLive && request.drm == null && mimeHint(request.url) == null) playlistChannels[request.channelId] else null
        // A quality step-down belongs to the stream that needed it, not to the next channel.
        if (qualityCapped && current?.channelId != request.channelId) {
            qualityCapped = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setForceLowestBitrate(false).build()
        }
        current = request
        sideloaded = request.subtitles.filter { !it.embeddedCopy }
        _state.update {
            PlayerState(
                phase = PlaybackPhase.LOADING, channelId = request.channelId, medianStartupMs = it.medianStartupMs, subtitlesEnabled = it.subtitlesEnabled,
                volumeBoostDb = it.volumeBoostDb, speed = if (request.isLive) 1f else it.speed, audioDelayMs = it.audioDelayMs, audioOutput = it.audioOutput,
                videoDecoder = it.videoDecoder, audioDecoder = it.audioDecoder, qualityLowered = qualityCapped,
            )
        }
        if (request.isLive && player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
        hadFirstFrame = false
        frameRates.reset(); measuredFps = null
        noPicture.onTune()
        frozenPicture.onTune()
        prepare(request)
    }

    private fun prepare(request: PlaybackRequest, keepSubtitles: Boolean = false) {
        tuneStartedAt = SystemClock.elapsedRealtime()
        frameSinceOpen = false
        playedSinceOpen = false
        // A re-open starts the usual first-frame checks over; a move's own check no longer applies.
        handoverArmed = false
        noPicture.onReopen()
        frozenPicture.onReopen()
        val http = OkHttpDataSource.Factory(okHttp)
            .setUserAgent(com.magstrem.core.common.HttpIdentity.forRequest(request.userAgent))
            .setDefaultRequestProperties(request.headers)
        val hint = if (ignoreHint) null else answeredAs ?: mimeHint(request.url)
        val cache = vodCache?.cache?.takeIf { !request.isLive && !request.archive && hint == null && isProgressiveHttp(request.url) }
        // Local (file:) subtitles and videos go through DefaultDataSource; custom schemes through the openers.
        // A progressive live stream is read through the tap, so a recording can share this connection. HLS and DASH
        // (playlists, segments, keys, renditions), DRM and archives are not tapped.
        val tappable = request.isLive && !request.archive && request.drm == null && hint == null &&
            cache == null && openers.none { it.canOpen(request.url) }
        tapCapable = tappable
        val upstream: androidx.media3.datasource.DataSource.Factory = when {
            openers.any { it.canOpen(request.url) } -> androidx.media3.datasource.DataSource.Factory { SeekableSourceDataSource(openers) }
            cache != null -> androidx.media3.datasource.cache.CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(http)
                .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            tappable -> TapDataSource.Factory(http, streamTap)
            else -> http
        }
        head = if (hint == null && request.drm == null && !ignoreHint) HeadRecorder() else null
        val dataSource = androidx.media3.datasource.DefaultDataSource.Factory(appContext, head?.let { HeadDataSource.Factory(upstream, it) } ?: upstream)
        if (!keepSubtitles) { sideloaded = request.subtitles.filter { !it.embeddedCopy }; chosenSideload = null }
        val item = MediaItem.Builder()
            .setUri(request.url)
            // Protected IPTV streams are DASH almost without exception, often behind URLs that do not say so.
            .setMimeType(hint ?: MimeTypes.APPLICATION_MPD.takeIf { request.drm != null })
            .setSubtitleConfigurations(
                sideloaded.map { sub ->
                    MediaItem.SubtitleConfiguration.Builder(sub.url.toUri())
                        .setMimeType(sub.mimeType).setLanguage(sub.language).setLabel(sub.label)
                        .setSelectionFlags(if (sub.url == chosenSideload) C.SELECTION_FLAG_DEFAULT else 0).build()
                },
            )
            .apply {
                // Hug the live edge by nudging speed at most 3% either way: catch up or fall back gently instead of
                // rebuffering when the stream drifts.
                if (request.isLive) setLiveConfiguration(
                    // A channel marked "low latency" aims as close to the live edge as the low-latency profile does.
                    MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(if (request.lowLatency) BufferProfile.LOW_LATENCY.liveTargetOffsetMs else profile.liveTargetOffsetMs)
                        .setMinPlaybackSpeed(LIVE_MIN_SPEED).setMaxPlaybackSpeed(LIVE_MAX_SPEED).build(),
                )
                // Catch-up archives are often served as live-type HLS playlists (`?utc=` shift, sliding archive
                // windows). Played as on-demand they must not drift towards the live edge: speed stays at 1.0.
                else setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
                request.drm?.let { setDrmConfiguration(PlaylistDrm.configuration(it)) }
            }
            .build()
        val source = mediaSource(dataSource, item, PlaylistDrm.sessions(request.drm, http), plain = ignoreHint)
        // On-demand always starts at an explicit position, 0 included. Without one, a live-type window (catch-up
        // served as a live HLS playlist) starts at its default position, the live edge: the archive would
        // silently play live.
        if (!request.isLive) player.setMediaSource(source, request.startPositionMs.coerceAtLeast(0)) else player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
    }

    /**
     * IPTV streams are rarely tidy, so the extractors are told to be tolerant:
     *  - MPEG-TS that does not start on an IDR frame (very common when joining a live channel) is accepted
     *    instead of waiting, sometimes forever, for a "clean" keyframe;
     *  - a larger timestamp search lets recorded/catch-up `.ts` files report a duration and seek;
     *  - constant-bitrate seeking covers audio streams without a seek table;
     *  - HLS gets the same keyframe tolerance, exposes CEA-608 captions that the playlist does not declare
     *    (most US channels), and prepares without downloading a first chunk when the playlist says enough (but not
 *    when it lists only a video codec: see [HlsCodecsRepair]).
     */
    private fun mediaSource(
        dataSource: androidx.media3.datasource.DataSource.Factory,
        item: MediaItem,
        drm: androidx.media3.exoplayer.drm.DrmSessionManagerProvider?,
        /** Read the stream's own bytes to find its format, whatever the address ends with. */
        plain: Boolean = false,
    ): androidx.media3.exoplayer.source.MediaSource {
        val tsFlags = androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
        if (item.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
            return androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource)
                .setExtractorFactory(androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(tsFlags, /* exposeCea608WhenMissingDeclarations = */ true))
                .setAllowChunklessPreparation(true)
                // A playlist that lists only the video codec would otherwise play its channel without sound.
                .setPlaylistParserFactory(HlsCodecsRepair())
                .apply { drm?.let(::setDrmSessionManagerProvider) }
                .createMediaSource(item)
        }
        val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
            .setTsExtractorFlags(tsFlags)
            .setTsExtractorTimestampSearchBytes(1500 * androidx.media3.extractor.ts.TsExtractor.TS_PACKET_SIZE)
            .setConstantBitrateSeekingEnabled(true)
        // DefaultMediaSourceFactory would still pick HLS from a ".m3u8" path, so a plain read goes straight to the extractors.
        if (plain) return androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSource, extractors)
            .apply { drm?.let(::setDrmSessionManagerProvider) }.createMediaSource(item)
        return DefaultMediaSourceFactory(dataSource, extractors).apply { drm?.let(::setDrmSessionManagerProvider) }.createMediaSource(item)
    }

    private var stoppedAtMs: Long? = null

    /**
     * Track choice for live TV. Adaptive streams (HLS/DASH) pick no variant larger than the screen (a 1080p TV
     * does not decode a 4K variant; MultiView tiles cap lower still through [setMaxVideoHeight]), hardware
     * decoders are preferred over software ones, and quality changes calmly: a step up
     * needs 15 s of buffer and fits within 65% of the measured bandwidth, so the picture does not climb into a stall.
     */
    private fun trackSelector(context: Context): androidx.media3.exoplayer.trackselection.DefaultTrackSelector {
        val adaptive = androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ 15_000,
            /* maxDurationForQualityDecreaseMs = */ 25_000,
            /* minDurationToRetainAfterDiscardMs = */ 25_000,
            /* bandwidthFraction = */ 0.65f,
        )
        // Built with the context, the selector's defaults already size the viewport to the physical display and
        // rank hardware-decodable tracks first; only the adaptive behaviour is changed here.
        return androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context, adaptive)
    }

    /** Lifecycle ON_STOP: release network and decoders (TV apps must not play in the background). */
    fun suspendPlayback() {
        retryJob?.cancel()
        fullScreenCheck?.cancel()
        _state.update { it.copy(reconnectInSec = null) }
        stoppedAtMs = player.currentPosition.takeIf { current?.isLive == false }
        player.stop()
    }

    /** True when the stream offers the video in more than one quality (an adaptive HLS or DASH stream). */
    private fun hasVideoChoices(): Boolean = player.currentTracks.groups.any { g -> g.type == C.TRACK_TYPE_VIDEO && g.length > 1 }

    /**
     * How far behind the broadcast the picture is, in ms: only streams that carry a live timeline (HLS, DASH)
     * can say; a plain MPEG-TS stream has no such clock, so null.
     */
    fun liveOffsetMs(): Long? = player.currentLiveOffset.takeIf { it != C.TIME_UNSET && current?.isLive == true }

    /** The server the stream comes from (host only) and the kind of stream, as far as the player knows them. */
    fun streamFacts(): StreamFacts {
        val host = current?.url?.let { runCatching { it.toUri().host }.getOrNull() }
        val container = (player.videoFormat ?: player.audioFormat)?.containerMimeType
        val kind = when {
            player.currentManifest is androidx.media3.exoplayer.hls.HlsManifest -> "HLS"
            player.currentManifest is androidx.media3.exoplayer.dash.manifest.DashManifest -> "DASH"
            container == MimeTypes.VIDEO_MP2T -> "MPEG-TS"
            container == MimeTypes.VIDEO_MP4 || container == MimeTypes.AUDIO_MP4 -> "MP4"
            container == MimeTypes.VIDEO_MATROSKA -> "Matroska"
            container == MimeTypes.VIDEO_WEBM -> "WebM"
            container == MimeTypes.VIDEO_FLV -> "FLV"
            else -> container?.substringAfter('/')?.uppercase()
        }
        return StreamFacts(host, kind)
    }

    /**
     * Media memory this player holds right now, in bytes. Stopping (leaving the screen, the app going to the
     * background) hands all of it back: the allocator trims itself when the player resets.
     */
    val mediaBufferBytes: Int get() = allocator.totalBytesAllocated

    /** Lifecycle ON_START: re-tune to the live edge, or resume on-demand content where it stopped. */
    fun resumePlayback() {
        val c = current ?: return
        play(if (c.isLive) c else c.copy(startPositionMs = stoppedAtMs ?: c.startPositionMs))
    }

    /** When true, live playback comes from the timeshift buffer and pause/rewind keep the position. */
    var timeshiftActive: Boolean = false

    fun togglePause() {
        if (player.isPlaying) player.pause() else {
            // Without a timeshift buffer, "resume" on a live stream means "back to live".
            if (current?.isLive == true && !timeshiftActive && player.isCurrentMediaItemLive) player.seekToDefaultPosition()
            player.play()
        }
    }

    /** Pauses without the live-edge handling of [togglePause]; no effect when already paused. */
    fun pause() = player.pause()

    /** Jumps to the live edge (timeshift) and resumes. */
    fun goLive() {
        player.seekToDefaultPosition()
        player.play()
    }

    /** How far behind the live edge playback is (ms), 0 when at the edge or not live. */
    val behindLiveMs: Long
        get() {
            val window = player.currentTimeline.takeIf { !it.isEmpty }?.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window()) ?: return 0
            if (!window.isLive()) return 0
            val edge = window.defaultPositionMs.takeIf { it != C.TIME_UNSET } ?: return 0
            return (edge - player.currentPosition).coerceAtLeast(0)
        }

    /**
     * Switches the media source without a visible restart: used to move live playback from the upstream
     * stream onto the timeshift buffer once it has enough data. Starts at the buffer's live edge.
     */
    fun switchSource(request: PlaybackRequest) {
        retryJob?.cancel()
        current = request
        prepare(request)
    }

    /** Current position / duration for on-demand content (ms); duration is null until known. */
    val positionMs: Long get() = player.currentPosition.coerceAtLeast(0)
    val durationMs: Long? get() = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
    val isPlaying: Boolean get() = player.isPlaying

    fun seekTo(positionMs: Long) {
        val d = durationMs
        player.seekTo(if (d != null) positionMs.coerceIn(0, d) else positionMs.coerceAtLeast(0))
    }

    fun seekBy(deltaMs: Long) = seekTo(positionMs + deltaMs)

    fun selectAudio(option: TrackOption) = selectTrack(C.TRACK_TYPE_AUDIO, option)

    fun selectSubtitle(option: TrackOption?) {
        if (option == null) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            _state.update { it.copy(subtitlesEnabled = false) }
        } else {
            selectTrack(C.TRACK_TYPE_TEXT, option)
            _state.update { it.copy(subtitlesEnabled = true) }
        }
    }

    private fun selectTrack(type: Int, option: TrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != type || option.trackIndex >= group.length) return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
    }

    private val released = java.util.concurrent.atomic.AtomicBoolean(false)

    fun release() {
        if (released.compareAndSet(false, true)) liveCount.decrementAndGet()
        endTapIfAny()
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        captions.stop()
        retryJob?.cancel()
        fullScreenCheck?.cancel()
        watchdogJob?.cancel()
        duckJob?.cancel()
        soundOutput.stop()
        runCatching { decoders.detach() }
        player.removeListener(listener)
        player.removeAnalyticsListener(analytics)
        session.release()
        player.release()
        if (ownsScope) scope.cancel()
    }

    private fun fail(error: PlaybackException) {
        Log.w(TAG, "playback failed: ${error.errorCodeName}")
        _state.update { it.copy(phase = PlaybackPhase.ERROR, error = userMessage(error), errorKind = errorKind(error.errorCode), reconnectInSec = null) }
        scheduleReconnect(error.errorCode)
    }

    /**
     * [AutoReconnect]: a live channel that failed is opened again in five seconds (in minutes, once it has been away for
     * long), counting down on screen. Another
     * channel, a backup source, Retry, leaving the screen or the network coming back all cancel the wait (they cancel
     * [retryJob]). The quick retries are not repeated on every round: their budget is spent until the channel plays.
     */
    private fun scheduleReconnect(errorCode: Int) {
        val request = current ?: return
        val now = SystemClock.elapsedRealtime()
        if (failingSinceMs == 0L) failingSinceMs = now
        if (!AutoReconnect.shouldTry(request.isLive, request.archive, errorCode, now - failingSinceMs)) return
        retryJob?.cancel()
        retryJob = scope.launch {
            var left = AutoReconnect.delayMs(now - failingSinceMs)
            while (left > 0) {
                _state.update { it.copy(reconnectInSec = AutoReconnect.secondsLeft(left)) }
                val step = minOf(1_000L, left)
                delay(step)
                left -= step
            }
            if (current?.channelId != request.channelId) return@launch
            autoReconnects++
            Log.i(TAG, "reopening the failed channel (automatic try $autoReconnects)")
            _state.update {
                it.copy(
                    phase = PlaybackPhase.RECOVERING, error = null, reconnectInSec = null,
                    recoveryNote = "Trying the channel again (automatic try $autoReconnects)",
                )
            }
            prepare(here(request), keepSubtitles = true)
        }
    }

    private fun refreshPhase() {
        val phase = when {
            _state.value.phase == PlaybackPhase.ERROR && player.playbackState == Player.STATE_IDLE -> PlaybackPhase.ERROR
            player.playbackState == Player.STATE_ENDED -> PlaybackPhase.ENDED
            player.playbackState == Player.STATE_BUFFERING -> if (tuneStartedAt != 0L) PlaybackPhase.LOADING else PlaybackPhase.BUFFERING
            player.isPlaying -> PlaybackPhase.PLAYING
            player.playbackState == Player.STATE_READY -> PlaybackPhase.PAUSED
            player.playbackState == Player.STATE_IDLE && _state.value.phase == PlaybackPhase.RECOVERING -> PlaybackPhase.RECOVERING
            else -> _state.value.phase
        }
        if (phase == PlaybackPhase.PLAYING) playedSinceOpen = true
        _state.update {
            val rebuffered = phase == PlaybackPhase.BUFFERING && it.phase == PlaybackPhase.PLAYING && hadFirstFrame
            it.copy(
                phase = phase, error = if (phase == PlaybackPhase.ERROR) it.error else null, rebufferCount = it.rebufferCount + if (rebuffered) 1 else 0,
                // Playing again: whatever was being done to get the stream back has worked.
                recoveryNote = if (phase == PlaybackPhase.PLAYING) null else it.recoveryNote,
            )
        }
    }

    private fun showSound(f: Format?) {
        val sound = f?.let(::soundOf)
        _state.update { it.copy(sound = sound, audioSummary = sound?.summary) }
    }

    private fun refreshVideo() {
        // Until its decoder starts, the chosen track says the same; of several to switch between, none is certain yet.
        val f = player.videoFormat ?: selected(player.currentTracks, C.TRACK_TYPE_VIDEO, onlyOne = true) ?: return
        val size = player.videoSize
        val declared = f.frameRate.takeIf { r -> r > 0 }
        _state.update {
            it.copy(
                video = VideoInfo(
                    width = if (size.width > 0) size.width else f.width,
                    height = if (size.height > 0) size.height else f.height,
                    frameRate = declared ?: measuredFps,
                    frameRateMeasured = declared == null && measuredFps != null,
                    codec = codecName(f.sampleMimeType),
                    bitrate = f.bitrate.takeIf { b -> b > 0 },
                    hdr = hdrName(f),
                    bitDepth = bitDepth(f),
                    sdr = hdrName(f) == null && f.colorInfo?.colorTransfer in STANDARD_RANGE,
                ),
            )
        }
    }

    private fun options(tracks: Tracks, type: Int): List<TrackOption> = buildList {
        tracks.groups.forEachIndexed { gi, group ->
            if (group.type != type) return@forEachIndexed
            for (ti in 0 until group.length) {
                val f = group.getTrackFormat(ti)
                add(TrackOption(gi, ti, trackLabel(f, type, size + 1), f.language, group.isTrackSelected(ti), group.isTrackSupported(ti)))
            }
        }
    }

    companion object {
        /** Players created and not yet released in this process (for the memory diagnostics). */
        val liveCount = java.util.concurrent.atomic.AtomicInteger()

        /** Channels that had no video track even when opened for a picture: not opened twice again until one shows. */
        private val soundOnly: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Subtitles move at most this far either way. */
        const val MAX_SUBTITLE_OFFSET_MS = 60_000L
        private const val TAG = "MagPlayer"
        /** A live stream that ends again within this long of being re-opened waits out the countdown instead. */
        const val ENDED_QUICK_REOPEN_MS = 30_000L
        private const val LIVE_MIN_SPEED = 0.97f
        private const val LIVE_MAX_SPEED = 1.03f
        private val MEDIA_AUDIO = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        private const val MAX_RETRIES = 4
        private val sessionIds = AtomicInteger()
        /** HTTP answers that mean an archive is not available: no point retrying them. */
        private val ARCHIVE_GONE = setOf(403, 404, 410)

        /** The HTTP status behind a playback error, when there is one. */
        internal fun httpStatus(error: Throwable): Int? {
            var t: Throwable? = error
            repeat(8) {
                (t as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.let { return it.responseCode }
                t = t?.cause ?: return null
            }
            return null
        }

        private val RETRYABLE = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        )

        /** How long after going full screen a pause or stop the viewer did not ask for is undone. */
        internal const val FULL_SCREEN_CHECK_MS = 5_000L

        /**
         * The sound output went away under the player rather than refusing the format: writing to it failed, or it could
         * not be opened while the TV's outputs were changing ([outputChanged]). Opening again a moment later is the cure.
         */
        internal fun soundOutputLost(code: Int, outputChanged: Boolean): Boolean =
            code == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED && outputChanged

        internal fun errorKind(code: Int): PlaybackErrorKind = when (code) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            -> PlaybackErrorKind.UNSUPPORTED_FORMAT
            in RETRYABLE -> PlaybackErrorKind.NETWORK
            else -> PlaybackErrorKind.OTHER
        }

        /** Plain progressive files over HTTP (cacheable); HLS/DASH manage their own segments. */
        internal fun isProgressiveHttp(url: String): Boolean {
            if (!url.startsWith("http://") && !url.startsWith("https://")) return false
            val path = url.substringBefore('?').lowercase()
            return !path.endsWith(".m3u8") && !path.endsWith(".mpd") && !path.endsWith(".ism") && !path.contains("/manifest")
        }

        /**
         * True when a stream opened as HLS because of its ".m3u8" address failed because the answer was not a
         * playlist: worth one plain open (many IPTV servers send the raw MPEG-TS stream at such addresses).
         */
        internal fun shouldIgnoreHint(errorCode: Int, hint: String?, alreadyIgnored: Boolean): Boolean =
            !alreadyIgnored && hint == MimeTypes.APPLICATION_M3U8 && errorCode in NOT_A_PLAYLIST

        /** What reading a playlist as a plain stream ends in. */
        private val NOT_A_STREAM = setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        )

        /** Live channels whose plain address answered with a playlist, and its type: opened as one straight away. */
        private val playlistChannels = java.util.concurrent.ConcurrentHashMap<Long, String>()

        private val NOT_A_PLAYLIST = setOf(
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        )

        internal fun mimeHint(url: String): String? {
            val path = url.substringBefore('?').lowercase(Locale.ROOT)
            return when {
                path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
                path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
                else -> null // let Media3 sniff (MPEG-TS, MP4, ...)
            }
        }

        internal fun codecName(mime: String?): String? = when (mime) {
            MimeTypes.VIDEO_H264 -> "H.264"
            MimeTypes.VIDEO_H265 -> "HEVC"
            MimeTypes.VIDEO_AV1 -> "AV1"
            MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
            null -> null
            else -> mime.substringAfter('/').uppercase(Locale.ROOT)
        }

        private fun hdrName(f: Format): String? = when {
            f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
            f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        }

        private val STANDARD_RANGE = setOf(C.COLOR_TRANSFER_SDR, C.COLOR_TRANSFER_SRGB, C.COLOR_TRANSFER_GAMMA_2_2)

        /** Bits per colour: as the file's colour description says, else as its codec string does ("hvc1.2" is Main 10). */
        internal fun bitDepth(f: Format): Int? {
            f.colorInfo?.lumaBitdepth?.takeIf { it > 0 }?.let { return it }
            val parts = f.codecs?.substringBefore(',')?.trim()?.split('.') ?: return null
            val profile = parts.getOrNull(1) ?: return null
            return when (parts[0]) {
                "hvc1", "hev1" -> when (profile.trimStart('A', 'B', 'C')) { "1" -> 8; "2" -> 10; else -> null }
                "avc1", "avc3" -> when (profile.take(2).uppercase(Locale.ROOT)) { "42", "4D", "58", "64" -> 8; "6E" -> 10; else -> null }
                "av01", "vp09" -> parts.getOrNull(3)?.toIntOrNull()?.takeIf { it in 8..12 }
                else -> null
            }
        }

        /** The track chosen; with [onlyOne], null when the player may switch between several (an adaptive stream). */
        private fun selected(tracks: Tracks, type: Int, onlyOne: Boolean = false): Format? = tracks.groups.firstOrNull { it.type == type && it.isSelected }
            ?.let { g -> (0 until g.length).filter(g::isTrackSelected).takeIf { !onlyOne || it.size == 1 }?.firstOrNull()?.let(g::getTrackFormat) }

        /** The chapters a file lists; the extractor puts them on its tracks, the same list on each. */
        internal fun chaptersOf(tracks: Tracks): List<com.magstrem.core.model.Chapter> {
            for (g in tracks.groups) for (i in 0 until g.length) {
                val m = g.getTrackFormat(i).metadata ?: continue
                val found = (0 until m.length()).mapNotNull { m.get(it) as? androidx.media3.extractor.metadata.Chapter }.filterNot { it.isHidden }
                if (found.isNotEmpty()) return com.magstrem.core.model.Chapters.of(found.map { com.magstrem.core.model.Chapter(it.startTimeMs, it.title?.value) })
            }
            return emptyList()
        }

        internal fun soundOf(f: Format) = SoundInfo(
            name = when (f.sampleMimeType) {
                MimeTypes.AUDIO_AC3 -> "Dolby Digital"
                MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
                MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos (DD+)"
                MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
                MimeTypes.AUDIO_DTS -> "DTS"
                MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG"
                MimeTypes.AUDIO_OPUS -> "Opus"
                else -> f.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT)
            },
            channels = when (f.channelCount) {
                Format.NO_VALUE, 0 -> null
                1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"
                else -> "${f.channelCount}ch"
            },
        )

        internal fun describeAudio(f: Format): String = soundOf(f).summary

        private fun trackLabel(f: Format, type: Int, ordinal: Int): String {
            val lang = f.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { Locale.forLanguageTag(it).displayLanguage.ifEmpty { it } }
            val name = f.label ?: lang ?: "Track $ordinal"
            return if (type == C.TRACK_TYPE_AUDIO) listOfNotNull(name, describeAudio(f).ifEmpty { null }).metaLine() else name
        }

        private fun userMessage(e: PlaybackException): String = when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The stream server refused the request. The channel may be offline or your connection limit reached."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "Could not reach the stream server. Check the network connection."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "This device cannot decode the stream's video or audio format."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Unsupported stream container."
            PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED, PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ->
                "This channel is protected with a DRM system this TV does not support."
            PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED, PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
            PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED, PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR, PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR,
            PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED, PlaybackException.ERROR_CODE_DRM_UNSPECIFIED ->
                "This channel is protected and its licence or key was not accepted. The playlist's key may be out of date."
            else -> "Playback failed (${e.errorCodeName})."
        }
    }
}
