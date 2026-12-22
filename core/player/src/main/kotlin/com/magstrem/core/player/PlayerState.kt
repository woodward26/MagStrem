package com.magstrem.core.player

import com.magstrem.core.model.Chapter
import com.magstrem.core.model.FilmFacts
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

enum class PlaybackPhase { IDLE, LOADING, PLAYING, PAUSED, BUFFERING, RECOVERING, ERROR, ENDED }

/**
 * Which decoders play the stream. AUTO: the TV's hardware decoders, FFmpeg only for formats the TV lacks.
 * HARDWARE: platform decoders only. FFMPEG: software decoding (FFmpeg, dav1d for AV1) even when hardware exists;
 * useful when a hardware decoder glitches on a stream, at the cost of CPU (4K software decoding is too slow on most TVs).
 */
enum class DecoderChoice(val label: String) { AUTO("Auto"), HARDWARE("Hardware"), FFMPEG("FFmpeg") }

/** Why playback failed: UNSUPPORTED_FORMAT lets on-demand sources fall back to server transcoding. */
enum class PlaybackErrorKind { UNSUPPORTED_FORMAT, NETWORK, OTHER, /** A catch-up archive the server says is not there. */ ARCHIVE_UNAVAILABLE }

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
    /** [frameRate] was measured from the frames shown (the stream did not declare it). */
    val frameRateMeasured: Boolean = false,
    /** Bits per colour, when the file says. */
    val bitDepth: Int? = null,
    /** The file says its picture is standard range (false: it is HDR, or it does not say). */
    val sdr: Boolean = false,
) {
    /** Compact "1080p50" form stored as the channel's last-seen video format. */
    val shortLabel: String?
        get() = height.takeIf { it > 0 }?.let { h -> "${h}p" + (frameRate?.takeIf { it > 0 }?.let { Math.round(it).toString() } ?: "") }

    /** "4K", "1080p", "720p", "SD": the usual name for the picture height. */
    val resolutionLabel: String?
        get() = FilmFacts.resolutionLabel(width, height)

    /** Short facts for badges, most telling first: resolution, HDR format, frame rate, codec. */
    val badges: List<String>
        get() = listOfNotNull(
            resolutionLabel,
            hdr,
            frameRate?.takeIf { it > 0 }?.let { "${Math.round(it)} fps" },
            codec,
        )

    /** "1920×1080 • 50fps • HEVC • HDR10" */
    val summary: String
        get() = listOfNotNull(
            "${width}×$height".takeIf { width > 0 && height > 0 },
            frameRate?.takeIf { it > 0 }?.let { if (it % 1f == 0f) "${it.toInt()}fps" else "%.3ffps".format(it) },
            codec,
            hdr,
        ).joinToString(" • ")
}

/** Who stopped the picture. */
enum class PauseCause {
    /** The viewer, with the remote (or another control). */
    VIEWER,
    /** Another app took the sound for itself. */
    SOUND_TAKEN,
    /** The headphones went away. */
    HEADPHONES,
}

data class PlayerState(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val channelId: Long? = null,
    val error: String? = null,
    val video: VideoInfo? = null,
    val audioSummary: String? = null,
    /** The sound being played, as the file describes it. */
    val sound: SoundInfo? = null,
    /** How the sound leaves the box: "PCM 5.1 (decoded)  HDMI" or "Dolby Digital+ bitstream  HDMI"; null until audio starts. */
    val audioOutput: String? = null,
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
    /** Audio sync shift in ms (positive = sound later). */
    val audioDelayMs: Int = 0,
    val speed: Float = 1f,
    val subtitleOffsetMs: Long = 0,
    /** Times the stall watchdog had to re-open the stream during this session. */
    val stallRecoveries: Int = 0,
    val videoDecoder: DecoderChoice = DecoderChoice.AUTO,
    val audioDecoder: DecoderChoice = DecoderChoice.AUTO,
    /** Set when playback was rescued by switching to FFmpeg after a decoder error. */
    val decoderNotice: String? = null,
    /** What the player is doing to get a failing stream back, in the viewer's words; null when nothing is wrong. */
    val recoveryNote: String? = null,
    /** The stream stalled repeatedly and was dropped to its lowest quality to keep it playing (until the next channel). */
    val qualityLowered: Boolean = false,
    /** A live channel that failed is opened again in this many seconds ([AutoReconnect]); null when no new try is due. */
    val reconnectInSec: Int? = null,
    /** The chapters the file lists, in order; empty when it lists none. */
    val chapters: List<Chapter> = emptyList(),
    /** Why the picture stands still; null while it plays or is on its way to. */
    val pausedBy: PauseCause? = null,
) {
    /** Standing still although the viewer did not pause it. */
    val stoppedByOther: Boolean get() = phase == PlaybackPhase.PAUSED && pausedBy != null && pausedBy != PauseCause.VIEWER

    /** What the film player's badges say. */
    fun filmFacts() = FilmFacts(
        width = video?.width ?: 0, height = video?.height ?: 0, hdr = video?.hdr, sdr = video?.sdr == true, bitDepth = video?.bitDepth, codec = video?.codec,
        sound = sound?.name, channels = sound?.channels,
    )
}

/** A sound format in words: "Dolby Digital+" and "5.1". */
data class SoundInfo(val name: String?, val channels: String?) {
    val summary: String get() = listOfNotNull(name, channels).joinToString(" ")
}

/** Where a stream comes from and what kind it is, for the statistics panel. Never includes the path or query. */
data class StreamFacts(val host: String?, val kind: String?)

/** When to reopen a stream on our own (pure, unit-tested). */
object Reconnect {
    /** The network came back: reopen what is retrying, or what failed because of the network; leave the rest alone. */
    fun onNetworkBack(state: PlayerState): Boolean =
        state.phase == PlaybackPhase.RECOVERING || (state.phase == PlaybackPhase.ERROR && state.errorKind == PlaybackErrorKind.NETWORK)
}

/**
 * A live channel that fails (after the player's own quick retries and any backup source) is opened again while it
 * stays on screen, so a provider hiccup or an internet outage comes back by itself: every [DELAY_MS] for the first ten
 * minutes, then every minute, and after an hour every five minutes ([delayMs]). Not for films, episodes or catch-up,
 * and not for failures another try cannot fix: a format this TV cannot decode, or DRM. After [GIVE_UP_MS] of failing in
 * a row it stops, so a dead channel left on does not ask the provider for days (Retry, another channel, or the network
 * coming back still open it again).
 */
object AutoReconnect {
    const val DELAY_MS = 5_000L
    const val GIVE_UP_MS = 12 * 60 * 60_000L

    /** How long to wait before the next try of a channel that has been failing for [failingForMs]. */
    fun delayMs(failingForMs: Long): Long = when {
        failingForMs < 10 * 60_000L -> DELAY_MS
        failingForMs < 60 * 60_000L -> 60_000L
        else -> 5 * 60_000L
    }

    /** The wait in words: "5 s", and "4 min" for a longer one. */
    fun waitLabel(seconds: Int): String = if (seconds <= 60) "$seconds s" else "${(seconds + 59) / 60} min"

    fun shouldTry(live: Boolean, archive: Boolean, errorCode: Int, failingForMs: Long): Boolean =
        live && !archive && failingForMs < GIVE_UP_MS &&
            LivePlayerController.errorKind(errorCode) != PlaybackErrorKind.UNSUPPORTED_FORMAT &&
            errorCode !in DRM_CODES && errorCode != androidx.media3.common.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED

    /** Media3's DRM error codes (6000-6999): a licence refused now is refused again in five seconds. */
    private val DRM_CODES = 6000..6999

    /** Whole seconds left before the next try, for the countdown ("Trying again in 3 s"). */
    fun secondsLeft(msLeft: Long): Int = ((msLeft + 999) / 1000).toInt().coerceAtLeast(0)
}

/**
 * Whether a channel that plays sound should be showing a picture too. A live stream can start with a programme map that
 * lists only the sound; the player keeps the tracks it found first, so the channel stays without a picture until it is
 * opened again.
 */
object PictureExpectation {
    /** [expected]: this channel is known (or likely) to have a picture; false for radio. */
    fun missing(hasVideo: Boolean, videoSelected: Boolean, audioSelected: Boolean, expected: Boolean): Boolean =
        videoSelected || (!hasVideo && audioSelected && expected)
}

/**
 * After a playing preview moves to the full-screen surface (or back), the decoder must draw into the new surface. Some
 * TVs' decoders do not take the new surface cleanly and the screen stays black while the stream carries on. Media3
 * reports a first frame again for each new surface, so a move with no frame drawn after [FRAME_WAIT_MS] of having the
 * surface is re-opened (a second's restart instead of a dead screen).
 */
object HandoverCheck {
    const val FRAME_WAIT_MS = 4_000L

    /**
     * [armed]: a move happened and no re-open since; [framed]: a frame reached the new surface; [surfaceForMs]: how long
     * the new surface has existed (0 while it is not there); [video]: a video track is playing (not radio); [wanted]: the
     * viewer has not paused; [failed]: the player reported an error (it has its own reconnect).
     */
    fun shouldReopen(armed: Boolean, framed: Boolean, surfaceForMs: Long, video: Boolean, wanted: Boolean, failed: Boolean): Boolean =
        armed && !framed && video && wanted && !failed && surfaceForMs >= FRAME_WAIT_MS
}

/** Returns once [channelId] has a picture on screen. */
suspend fun StateFlow<PlayerState>.awaitPicture(channelId: Long) {
    first { it.channelId == channelId && it.lastStartupMs != null }
}
