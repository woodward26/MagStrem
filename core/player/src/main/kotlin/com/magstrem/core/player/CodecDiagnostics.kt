@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import android.view.WindowManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import javax.inject.Inject

data class DecoderEntry(val mime: String, val label: String, val decoders: List<String>, val hasHardware: Boolean)

data class DeviceCapabilities(
    val video: List<DecoderEntry>,
    val passthrough: List<String>,
    val hdrTypes: List<String>,
    val refreshRates: List<Float>,
    /** Bundled FFmpeg version when its libraries loaded, and the formats it can decode in software. */
    val ffmpegVersion: String? = null,
    val ffmpegFormats: List<String> = emptyList(),
)

/** Reads real decoder/display/audio-output capabilities of the running device for the diagnostics screen. */
class CodecDiagnostics @Inject constructor(@param:ApplicationContext private val context: Context) {

    fun read(): DeviceCapabilities {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        val video = VIDEO.map { (mime, label) ->
            val matches = infos.filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
            DecoderEntry(mime, label, matches.map { it.name }, matches.any { isHardware(it) })
        }
        // Diagnostics read what the platform reports for the default route; the replacement API needs a live audio sink.
        @Suppress("DEPRECATION") val caps = AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        val passthrough = PASSTHROUGH.filter { (enc, _) -> caps.supportsEncoding(enc) }.map { it.second }
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).let {
            @Suppress("DEPRECATION") it.defaultDisplay
        }
        val ffmpeg = runCatching { if (FfmpegLibrary.isAvailable()) FfmpegLibrary.getVersion() else null }.getOrNull()
        val ffmpegFormats = if (ffmpeg == null) emptyList() else SOFTWARE.filter { (mime, _) -> runCatching { FfmpegLibrary.supportsFormat(mime) }.getOrDefault(false) }.map { it.second }
        return DeviceCapabilities(video, passthrough, hdrTypes(display), display.supportedModes.map { it.refreshRate }.distinct().sorted(), ffmpeg, ffmpegFormats)
    }

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")

    @Suppress("DEPRECATION")
    private fun hdrTypes(display: Display): List<String> =
        display.hdrCapabilities?.supportedHdrTypes?.map {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                else -> "HDR type $it"
            }
        } ?: emptyList()

    private companion object {
        val VIDEO = listOf(
            "video/avc" to "H.264", "video/hevc" to "HEVC", "video/av01" to "AV1", "video/x-vnd.on2.vp9" to "VP9",
            "video/dolby-vision" to "Dolby Vision", "video/mpeg2" to "MPEG-2",
        )
        val SOFTWARE = listOf(
            "video/av01" to "AV1 (dav1d)", "video/hevc" to "HEVC", "video/avc" to "H.264", "video/x-vnd.on2.vp9" to "VP9", "video/mpeg2" to "MPEG-2",
            "audio/ac3" to "Dolby Digital", "audio/eac3" to "Dolby Digital+", "audio/vnd.dts" to "DTS", "audio/true-hd" to "Dolby TrueHD",
            "audio/opus" to "Opus", "audio/flac" to "FLAC",
        )
        val PASSTHROUGH = listOf(
            C.ENCODING_AC3 to "Dolby Digital", C.ENCODING_E_AC3 to "Dolby Digital+", C.ENCODING_E_AC3_JOC to "Dolby Atmos (DD+ JOC)",
            C.ENCODING_DOLBY_TRUEHD to "Dolby TrueHD", C.ENCODING_DTS to "DTS", C.ENCODING_DTS_HD to "DTS-HD",
        )
    }
}
