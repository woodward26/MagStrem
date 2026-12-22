package com.magstrem.core.mpv

import android.content.Context
import android.util.Log
import android.view.Surface
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.PassthroughFormat
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.SubtitleStyle
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.magstrem.core.model.metaLine

/** One audio or subtitle track as mpv lists it. */
data class MpvTrack(val id: Int, val type: String, val label: String, val selected: Boolean)

/** What the mpv player is doing, for the screen. Times in milliseconds. */
data class MpvState(
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val paused: Boolean = false,
    val buffering: Boolean = true,
    val ended: Boolean = false,
    val error: String? = null,
    val audioTracks: List<MpvTrack> = emptyList(),
    val subtitleTracks: List<MpvTrack> = emptyList(),
    /** What the badges say about the picture and the sound. */
    val facts: com.magstrem.core.model.FilmFacts = com.magstrem.core.model.FilmFacts(),
    /** The picture is decoded by the TV's own decoder (true) or by the processor (false); null until known. */
    val hardware: Boolean? = null,
    /** The chapters the file lists, in order. */
    val chapters: List<com.magstrem.core.model.Chapter> = emptyList(),
    val speed: Double = 1.0,
    val subtitleDelayMs: Long = 0,
    val audioDelayMs: Long = 0,
    /** Frame rate of the video (for matching the TV's refresh rate). */
    val frameRate: Float? = null,
)

/**
 * mpv as a player for on-demand titles. One instance per screen; [release] when leaving it.
 *
 * The native library may be missing on a device (an ABI the app does not ship mpv for) or fail to load: use
 * [create], which returns null then, and fall back to the standard player.
 *
 * Never logs stream addresses: they can carry account names and passwords.
 */
class MpvPlayer private constructor(private val mpv: MPVLib) : MPVLib.EventObserver {
    private val _state = MutableStateFlow(MpvState())
    val state: StateFlow<MpvState> = _state.asStateFlow()
    @Volatile private var released = false
    private var startAtMs = 0L

    fun attachSurface(surface: Surface) { if (!released) { mpv.attachSurface(surface); mpv.setOptionString("force-window", "yes"); mpv.setPropertyString("vo", currentVo) } }

    fun surfaceSize(width: Int, height: Int) { if (!released) mpv.setPropertyString("android-surface-size", "${width}x$height") }

    fun detachSurface() {
        if (released) return
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    private var currentVo = "gpu"

    /** Opens [request]: headers, user agent, resume position and side-loaded subtitles. */
    fun play(request: PlaybackRequest) {
        if (released) return
        // Always set: a stream without its own user agent must not keep the previous stream's.
        mpv.setPropertyString("user-agent", com.magstrem.core.common.HttpIdentity.forRequest(request.userAgent))
        mpv.setPropertyString("http-header-fields", MpvConfig.headerFields(request.headers))
        startAtMs = request.startPositionMs
        mpv.setPropertyString("start", if (startAtMs > 0) "%.3f".format(java.util.Locale.ROOT, startAtMs / 1000.0) else "none")
        pendingSubtitles = request.subtitles.filter { !it.embeddedCopy }
        _state.update { MpvState(buffering = true) }
        mpv.command(arrayOf("loadfile", MpvConfig.target(request.url), "replace"))
    }

    private var pendingSubtitles: List<ExternalSubtitle> = emptyList()

    fun togglePause() { if (!released) mpv.setPropertyBoolean("pause", !(mpv.getPropertyBoolean("pause") ?: false)) }
    fun pause() { if (!released) mpv.setPropertyBoolean("pause", true) }
    fun seekTo(ms: Long) { if (!released) mpv.command(arrayOf("seek", "%.3f".format(java.util.Locale.ROOT, ms.coerceAtLeast(0) / 1000.0), "absolute")) }
    fun seekBy(ms: Long) { if (!released) mpv.command(arrayOf("seek", "%.3f".format(java.util.Locale.ROOT, ms / 1000.0), "relative")) }
    fun setSpeed(speed: Double) { if (!released) mpv.setPropertyDouble("speed", speed) }
    fun selectAudio(id: Int) { if (!released) mpv.setPropertyInt("aid", id) }
    /** [id] null turns subtitles off. */
    fun selectSubtitle(id: Int?) { if (!released) { if (id == null) mpv.setPropertyString("sid", "no") else mpv.setPropertyInt("sid", id) } }
    fun setSubtitleDelayMs(ms: Long) { if (!released) mpv.setPropertyDouble("sub-delay", ms / 1000.0); _state.update { it.copy(subtitleDelayMs = ms) } }
    fun setAudioDelayMs(ms: Long) { if (!released) mpv.setPropertyDouble("audio-delay", ms / 1000.0); _state.update { it.copy(audioDelayMs = ms) } }
    fun setDeband(on: Boolean) { if (!released) mpv.setPropertyBoolean("deband", on) }
    fun setScaling(s: com.magstrem.core.model.MpvScaling) { if (!released) MpvConfig.scaling(s).forEach { (k, v) -> mpv.setPropertyString(k, v) } }
    fun setSubtitleStyle(style: SubtitleStyle) { if (!released) MpvConfig.subtitleOptions(style).forEach { (k, v) -> mpv.setPropertyString(k, v) } }

    val positionMs: Long get() = _state.value.positionMs
    val durationMs: Long? get() = _state.value.durationMs

    fun release() {
        if (released) return
        released = true
        mpv.removeObserver(this)
        runCatching { mpv.command(arrayOf("stop")) }
        mpv.destroy()
    }

    // ---- events (mpv's event thread) ----

    override fun eventProperty(property: String) {
        when (property) {
            "track-list" -> { refreshTracks(); refreshFacts() }
            "chapter-list" -> if (!released) _state.update { it.copy(chapters = MpvFacts.chapters { name -> mpv.getPropertyString(name) }) }
        }
    }

    override fun eventProperty(property: String, value: Long) = Unit

    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> _state.update { it.copy(positionMs = (value * 1000).toLong()) }
            "duration" -> _state.update { it.copy(durationMs = (value * 1000).toLong().takeIf { d -> d > 0 }) }
            "speed" -> _state.update { it.copy(speed = value) }
            "container-fps" -> _state.update { it.copy(frameRate = value.toFloat().takeIf { f -> f in 10f..121f }) }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        when (property) {
            "pause" -> _state.update { it.copy(paused = value) }
            "paused-for-cache", "seeking" -> _state.update { it.copy(buffering = value) }
            "eof-reached" -> if (value) _state.update { it.copy(ended = true) }
        }
    }

    override fun eventProperty(property: String, value: String) {
        when (property) {
            "video-codec", "hwdec-current", "video-params/gamma", "video-params/pixelformat", "audio-codec-name" -> refreshFacts()
        }
    }

    override fun event(eventId: Int) {
        when (eventId) {
            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                pendingSubtitles.forEach { s ->
                    mpv.command(arrayOf("sub-add", s.url, "auto", s.label, s.language ?: ""))
                }
                pendingSubtitles = emptyList()
                mpv.setPropertyString("start", "none")
                _state.update { it.copy(buffering = false, error = null) }
                refreshTracks()
            }
            MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> _state.update { it.copy(buffering = false) }
            MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                // mpv reports a failed open as an end without anything having played.
                val s = _state.value
                if (s.durationMs == null && !s.ended) _state.update { it.copy(error = "mpv could not open this file", buffering = false) }
            }
        }
    }

    private fun refreshTracks() {
        if (released) return
        val tracks = MpvTracks.read { name -> mpv.getPropertyString(name) }
        _state.update { it.copy(audioTracks = tracks.filter { t -> t.type == "audio" }, subtitleTracks = tracks.filter { t -> t.type == "sub" }) }
    }

    private fun refreshFacts() {
        if (released) return
        val facts = MpvFacts.read { name -> mpv.getPropertyString(name) }
        val hardware = if (facts.height <= 0) null else mpv.getPropertyString("hwdec-current")?.let { it.isNotBlank() && it != "no" } ?: false
        _state.update { it.copy(facts = facts, hardware = hardware) }
    }

    companion object {
        private const val TAG = "MagMpv"

        /**
         * A ready player, or null when mpv cannot run here (library not shipped for this device, or it failed to
         * start). [passthrough]: sound formats the receiver may get untouched. [upscalerShader]: the file
         * [MpvShaders.prepare] wrote (prepared off the main thread), or null.
         */
        fun create(
            context: Context,
            settings: MpvSettings,
            passthrough: Set<PassthroughFormat>,
            subtitleStyle: SubtitleStyle,
            upscalerShader: String? = null,
            stereo: Boolean = false,
        ): MpvPlayer? = try {
            val lib = MPVLib.create(context) ?: throw IllegalStateException("mpv did not start")
            val dir = MpvShaders.mpvDir(context).absolutePath
            MpvConfig.startOptions(settings, passthrough, dir, upscalerShader = upscalerShader, stereo = stereo).forEach { (k, v) -> lib.setOptionString(k, v) }
            MpvConfig.subtitleOptions(subtitleStyle).forEach { (k, v) -> lib.setOptionString(k, v) }
            lib.init()
            MpvPlayer(lib).also { p ->
                p.currentVo = if (settings.picture == com.magstrem.core.model.MpvPicture.DIRECT) "mediacodec_embed" else "gpu"
                lib.addObserver(p)
                OBSERVED.forEach { (name, format) -> lib.observeProperty(name, format) }
            }
        } catch (e: Throwable) {
            // UnsatisfiedLinkError lands here too (no mpv build for this processor).
            Log.w(TAG, "mpv unavailable: ${e.javaClass.simpleName}")
            null
        }

        private val OBSERVED = listOf(
            "time-pos" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "container-fps" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "pause" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "seeking" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "eof-reached" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "track-list" to MPVLib.MpvFormat.MPV_FORMAT_NONE,
            "video-codec" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "hwdec-current" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "video-params/gamma" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "video-params/pixelformat" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "chapter-list" to MPVLib.MpvFormat.MPV_FORMAT_NONE,
            "audio-codec-name" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
        )
    }
}

/** Reads mpv's track list through its per-track properties (pure apart from [get]; unit-tested). */
object MpvTracks {
    fun read(get: (String) -> String?): List<MpvTrack> {
        val count = get("track-list/count")?.toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { i ->
            val type = get("track-list/$i/type") ?: return@mapNotNull null
            val id = get("track-list/$i/id")?.toIntOrNull() ?: return@mapNotNull null
            val lang = get("track-list/$i/lang")?.takeIf { it.isNotBlank() }
            val title = get("track-list/$i/title")?.takeIf { it.isNotBlank() }
            val codec = get("track-list/$i/codec")?.takeIf { it.isNotBlank() }
            val channels = get("track-list/$i/demux-channel-count")?.toIntOrNull()
            val external = get("track-list/$i/external") == "yes"
            val label = listOfNotNull(
                title ?: lang?.let(::languageName) ?: "Track $id",
                lang?.takeIf { title != null }?.let(::languageName),
                codec?.uppercase(),
                channels?.let { c -> when (c) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$c ch" } },
                "external".takeIf { external },
            ).distinct().metaLine()
            MpvTrack(id, type, label, get("track-list/$i/selected") == "yes")
        }
    }

    private fun languageName(code: String): String =
        java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.getDefault()).takeIf { it.isNotBlank() && it != code } ?: code
}
