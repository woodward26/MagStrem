package com.magstrem.core.player

enum class PlaybackPhase { IDLE, LOADING, PLAYING, PAUSED, BUFFERING, RECOVERING, ERROR }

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
)
