package com.magstrem.core.player

enum class PlaybackPhase { IDLE, LOADING, PLAYING, PAUSED, BUFFERING, RECOVERING, ERROR, ENDED }

/** Why playback failed: UNSUPPORTED_FORMAT lets on-demand sources fall back to server transcoding. */
enum class PlaybackErrorKind { UNSUPPORTED_FORMAT, NETWORK, OTHER }

/** One selectable audio or subtitle track. [groupIndex]/[trackIndex] address it in the current Tracks. */
data class TrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String?,
    val isSelected: Boolean,
    val isSupported: Boolean,
)

data class VideoInfo(
    val width: Int,
    val height: Int,
    val frameRate: Float?,
    val codec: String?,
    val bitrate: Int?,
    val hdr: String?,
) {
    /** Compact "1080p50" form stored as the channel's last-seen video format. */
    val shortLabel: String?
        get() = height.takeIf { it > 0 }?.let { h -> "${h}p" + (frameRate?.takeIf { it > 0 }?.let { Math.round(it).toString() } ?: "") }

    /** "1920×1080 • 50fps • HEVC • HDR10" */
    val summary: String
        get() = listOfNotNull(
            "${width}×$height".takeIf { width > 0 && height > 0 },
            frameRate?.takeIf { it > 0 }?.let { if (it % 1f == 0f) "${it.toInt()}fps" else "%.3ffps".format(it) },
            codec,
            hdr,
        ).joinToString(" • ")
}

data class PlayerState(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val channelId: Long? = null,
    val error: String? = null,
    val video: VideoInfo? = null,
    val audioSummary: String? = null,
    val audioTracks: List<TrackOption> = emptyList(),
    val textTracks: List<TrackOption> = emptyList(),
    val subtitlesEnabled: Boolean = false,
    /** Request → first rendered frame for the last tune, in ms. Measured, not estimated. */
    val lastStartupMs: Long? = null,
    val medianStartupMs: Long? = null,
    val retryAttempt: Int = 0,
    /** Live statistics for the current tune (reset on every channel change). */
    val droppedFrames: Int = 0,
    val rebufferCount: Int = 0,
    val bandwidthKbps: Long? = null,
    val errorKind: PlaybackErrorKind? = null,
    val volumeBoostDb: Int = 0,
    val speed: Float = 1f,
    val subtitleOffsetMs: Long = 0,
    /** Times the stall watchdog had to re-open the stream during this session. */
    val stallRecoveries: Int = 0,
)
