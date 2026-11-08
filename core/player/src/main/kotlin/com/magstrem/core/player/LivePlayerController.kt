@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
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
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.SeekableSourceOpener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

/** Creates controllers; one per player screen so decoders are released with the screen. */
class LivePlayerFactory @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val openers: Set<@JvmSuppressWildcards SeekableSourceOpener>,
) {
    fun create(scope: CoroutineScope, profile: BufferProfile): LivePlayerController =
        LivePlayerController(context, http, scope, profile, openers)
}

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
) {
    val player: ExoPlayer
    private val session: MediaSession
    private val okHttp = http
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var current: PlaybackRequest? = null
    private var tuneStartedAt = 0L
    private var retryJob: Job? = null
    private val startupSamples = ArrayDeque<Long>()
    private var hadFirstFrame = false

    /** Media currently buffered ahead of the playhead, for the stats panel. */
    val bufferedMs: Long get() = player.totalBufferedDuration

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            _state.update { it.copy(droppedFrames = it.droppedFrames + droppedFrames) }
        }

        override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
            _state.update { it.copy(bandwidthKbps = bitrateEstimate / 1000) }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) = refreshPhase()
        override fun onIsPlayingChanged(isPlaying: Boolean) = refreshPhase()

        override fun onRenderedFirstFrame() {
            if (tuneStartedAt == 0L) return
            val ms = SystemClock.elapsedRealtime() - tuneStartedAt
            tuneStartedAt = 0L
            hadFirstFrame = true
            startupSamples.addLast(ms)
            while (startupSamples.size > 25) startupSamples.removeFirst()
            val median = startupSamples.sorted()[startupSamples.size / 2]
            Log.i(TAG, "first frame after ${ms}ms (median of ${startupSamples.size}: ${median}ms)")
            _state.update { it.copy(lastStartupMs = ms, medianStartupMs = median, retryAttempt = 0) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) = refreshVideo()

        override fun onTracksChanged(tracks: Tracks) {
            refreshVideo()
            _state.update {
                it.copy(
                    audioTracks = options(tracks, C.TRACK_TYPE_AUDIO),
                    textTracks = options(tracks, C.TRACK_TYPE_TEXT),
                    audioSummary = player.audioFormat?.let(::describeAudio),
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val request = current ?: return
            when (error.errorCode) {
                PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    Log.i(TAG, "behind live window, re-syncing")
                    player.seekToDefaultPosition()
                    player.prepare()
                }
                in RETRYABLE -> {
                    val attempt = _state.value.retryAttempt + 1
                    if (attempt > MAX_RETRIES) {
                        fail(error)
                        return
                    }
                    _state.update { it.copy(phase = PlaybackPhase.RECOVERING, retryAttempt = attempt, error = null) }
                    retryJob = scope.launch {
                        delay(500L shl (attempt - 1)) // 0.5s, 1s, 2s, 4s
                        if (current?.channelId == request.channelId) prepare(request)
                    }
                }
                else -> fail(error)
            }
        }
    }

    init {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(profile.minBufferMs, profile.maxBufferMs, profile.bufferForPlaybackMs, profile.bufferForPlaybackAfterRebufferMs)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        player = ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        session = MediaSession.Builder(context, player).setId("magstrem-live-${sessionIds.incrementAndGet()}").build()
    }

    fun play(request: PlaybackRequest) {
        retryJob?.cancel()
        current = request
        _state.update { PlayerState(phase = PlaybackPhase.LOADING, channelId = request.channelId, medianStartupMs = it.medianStartupMs, subtitlesEnabled = it.subtitlesEnabled) }
        hadFirstFrame = false
        prepare(request)
    }

    private fun prepare(request: PlaybackRequest) {
        tuneStartedAt = SystemClock.elapsedRealtime()
        val dataSource: androidx.media3.datasource.DataSource.Factory =
            if (openers.any { it.canOpen(request.url) }) androidx.media3.datasource.DataSource.Factory { SeekableSourceDataSource(openers) }
            else OkHttpDataSource.Factory(okHttp)
                .setUserAgent(request.userAgent ?: DEFAULT_UA)
                .setDefaultRequestProperties(request.headers)
        val item = MediaItem.Builder()
            .setUri(request.url)
            .setMimeType(mimeHint(request.url))
            .apply {
                if (request.isLive) setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(profile.liveTargetOffsetMs).build())
            }
            .build()
        val source = DefaultMediaSourceFactory(dataSource).createMediaSource(item)
        if (!request.isLive && request.startPositionMs > 0) player.setMediaSource(source, request.startPositionMs) else player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
    }

    private var stoppedAtMs: Long? = null

    /** Lifecycle ON_STOP: release network and decoders (TV apps must not play in the background). */
    fun suspendPlayback() {
        retryJob?.cancel()
        stoppedAtMs = player.currentPosition.takeIf { current?.isLive == false }
        player.stop()
    }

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

    fun release() {
        retryJob?.cancel()
        player.removeListener(listener)
        player.removeAnalyticsListener(analytics)
        session.release()
        player.release()
    }

    private fun fail(error: PlaybackException) {
        Log.w(TAG, "playback failed: ${error.errorCodeName}")
        _state.update { it.copy(phase = PlaybackPhase.ERROR, error = userMessage(error)) }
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
        _state.update {
            val rebuffered = phase == PlaybackPhase.BUFFERING && it.phase == PlaybackPhase.PLAYING && hadFirstFrame
            it.copy(phase = phase, error = if (phase == PlaybackPhase.ERROR) it.error else null, rebufferCount = it.rebufferCount + if (rebuffered) 1 else 0)
        }
    }

    private fun refreshVideo() {
        val f = player.videoFormat ?: return
        val size = player.videoSize
        _state.update {
            it.copy(
                video = VideoInfo(
                    width = if (size.width > 0) size.width else f.width,
                    height = if (size.height > 0) size.height else f.height,
                    frameRate = f.frameRate.takeIf { r -> r > 0 },
                    codec = codecName(f.sampleMimeType),
                    bitrate = f.bitrate.takeIf { b -> b > 0 },
                    hdr = hdrName(f),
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
        private const val TAG = "MagPlayer"
        private const val DEFAULT_UA = "MagStremAI/0.1 (Android TV)"
        private const val MAX_RETRIES = 4
        private val sessionIds = AtomicInteger()
        private val RETRYABLE = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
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

        internal fun describeAudio(f: Format): String = listOfNotNull(
            when (f.sampleMimeType) {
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
            when (f.channelCount) {
                Format.NO_VALUE, 0 -> null
                1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"
                else -> "${f.channelCount}ch"
            },
        ).joinToString(" ")

        private fun trackLabel(f: Format, type: Int, ordinal: Int): String {
            val lang = f.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { Locale.forLanguageTag(it).displayLanguage.ifEmpty { it } }
            val name = f.label ?: lang ?: "Track $ordinal"
            return if (type == C.TRACK_TYPE_AUDIO) listOfNotNull(name, describeAudio(f).ifEmpty { null }).joinToString(" · ") else name
        }

        private fun userMessage(e: PlaybackException): String = when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The stream server refused the request. The channel may be offline or your connection limit reached."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "Could not reach the stream server. Check the network connection."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "This device cannot decode the stream's video or audio format."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Unsupported stream container."
            else -> "Playback failed (${e.errorCodeName})."
        }
    }
}
