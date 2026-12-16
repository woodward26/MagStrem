package com.magstrem.core.mpv

import com.magstrem.core.model.MpvPicture
import com.magstrem.core.model.MpvScaling
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.PassthroughFormat
import com.magstrem.core.model.SubtitleBackground
import com.magstrem.core.model.SubtitleStyle

/** What mpv is told before it starts, worked out without touching the native library (unit-tested). */
object MpvConfig {
    /** Hardware decoders mpv may use on Android TV; anything else is decoded by FFmpeg in software. */
    private const val HW_CODECS = "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1"

    /**
     * Options set before `init`. [passthrough] are the encoded sound formats the receiver may get untouched
     * (empty when the sound goes to Bluetooth or the viewer turned them all off).
     */
    fun startOptions(
        settings: MpvSettings,
        passthrough: Set<PassthroughFormat>,
        configDir: String,
        cacheMegabytes: Int = 96,
        upscalerShader: String? = null,
        /** Surround sound mixed to two channels (mpv's own standard mix); nothing encoded is passed on then. */
        stereo: Boolean = false,
    ): List<Pair<String, String>> {
        val base = listOf(
            "config" to "no",
            "config-dir" to configDir,
            "idle" to "yes",
            "keep-open" to "yes", // stay on the last frame at the end, so the app decides what comes next
            "input-default-bindings" to "no",
            "terminal" to "no",
            "osc" to "no",
            "save-position-on-quit" to "no",
            "ao" to "audiotrack,opensles",
            "audio-spdif" to spdif(if (stereo) emptySet() else passthrough),
            "demuxer-max-bytes" to "${cacheMegabytes}MiB",
            "demuxer-max-back-bytes" to "${cacheMegabytes / 3}MiB",
            "cache" to "yes",
            "network-timeout" to "30",
            "tls-verify" to "yes",
            "hwdec-codecs" to HW_CODECS,
        )
        val sound = if (stereo) listOf("audio-channels" to "stereo") else emptyList()
        return base + sound + when (settings.picture) {
            // The TV's decoder renders straight into the surface: HDR metadata reaches the TV, nothing to composite.
            MpvPicture.DIRECT -> listOf("vo" to "mediacodec_embed", "hwdec" to "mediacodec", "sub-visibility" to "no")
            MpvPicture.ENHANCED -> listOf(
                "vo" to "gpu", "gpu-context" to "android", "opengl-es" to "yes",
                // Copy-back decoding keeps the frame in GPU reach for scaling, debanding and subtitles.
                "hwdec" to "mediacodec-copy",
                "deband" to if (settings.deband) "yes" else "no",
                "tone-mapping" to "auto",
                "hdr-compute-peak" to "auto",
            ) + scaling(settings.scaling) + upscaler(upscalerShader)
        }
    }

    /** The upscaler shader prepared by [MpvShaders.prepare] (one file, so no list separator is involved). */
    fun upscaler(shaderPath: String?): List<Pair<String, String>> =
        if (shaderPath.isNullOrBlank()) emptyList() else listOf("glsl-shaders" to shaderPath)

    fun scaling(s: MpvScaling): List<Pair<String, String>> = when (s) {
        MpvScaling.FAST -> listOf("scale" to "bilinear", "dscale" to "bilinear", "cscale" to "bilinear", "correct-downscaling" to "no")
        MpvScaling.HIGH -> listOf("scale" to "spline36", "dscale" to "mitchell", "cscale" to "spline36", "correct-downscaling" to "yes")
    }

    /** mpv's names for the formats it may pass on untouched; "no" when none. */
    fun spdif(formats: Set<PassthroughFormat>): String {
        val names = formats.mapNotNull {
            when (it) {
                PassthroughFormat.AC3 -> "ac3"
                PassthroughFormat.EAC3 -> "eac3"
                PassthroughFormat.DTS -> "dts"
                PassthroughFormat.DTS_HD -> "dts-hd"
                PassthroughFormat.TRUEHD -> "truehd"
            }
        }
        return if (names.isEmpty()) "no" else names.joinToString(",")
    }

    /** Request headers as mpv takes them ("Name: value" list); the user agent goes separately. */
    fun headerFields(headers: Map<String, String>): String =
        headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            .map { (k, v) -> "$k: ${v.replace(",", "\\,")}" }.joinToString(",")

    /** Network files mpv can open itself. Shares (smb://) and app-internal schemes stay with the standard player. */
    fun canOpen(url: String): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        return scheme == "http" || scheme == "https" || scheme == "file" || url.startsWith("/")
    }

    /** What mpv is given to open: local files as plain paths (recordings come as file: URIs). */
    fun target(url: String): String = if (url.startsWith("file:", ignoreCase = true)) runCatching { java.io.File(java.net.URI(url)).path }.getOrDefault(url) else url

    /** The viewer's subtitle look, for text subtitles mpv draws itself (styled ASS keeps its own look). */
    fun subtitleOptions(style: SubtitleStyle): List<Pair<String, String>> {
        val size = (style.size.fraction * 720).toInt().coerceIn(24, 80) // mpv's sub-font-size is in 720-line units
        val color = "#%08X".format(style.color.argb) // mpv takes #AARRGGBB, the same order as Android colours
        return listOf(
            "sub-font-size" to size.toString(),
            "sub-color" to color,
            "sub-margin-y" to (style.bottomPaddingPercent * 720 / 100).coerceIn(0, 200).toString(),
            "sub-border-size" to if (style.background == SubtitleBackground.NONE) "0" else "2.5",
            "sub-shadow-offset" to if (style.background == SubtitleBackground.SHADOW) "1.5" else "0",
            "sub-back-color" to when (style.background) {
                SubtitleBackground.BOX -> "#E6000000"
                SubtitleBackground.SEMI_BOX -> "#80000000"
                else -> "#00000000"
            },
            "sub-border-style" to if (style.background == SubtitleBackground.BOX || style.background == SubtitleBackground.SEMI_BOX) "background-box" else "outline-and-shadow",
        )
    }
}
