package com.magstrem.feature.livetv

import com.magstrem.core.model.OsdBackdrop
import com.magstrem.core.model.OsdInfo
import com.magstrem.core.player.VideoInfo

/**
 * How the info banner looks, as the viewer set it (Settings → Appearance & themes → Info banner). Pure, so the
 * choices are unit-tested.
 *
 * Backdrop: the banner sits over live video, which Compose cannot blur (blur only applies to the banner's own
 * pixels, and the picture is a separate video surface). The three choices are therefore shade strengths, the
 * same on every TV: no blur, so nothing to fall back from on older or low-memory devices.
 */
object OsdLook {
    /**
     * The info banner's stream badges, from what the decoder reports (none guessed): picture class (4K / FHD / HD /
     * SD), the HDR format, and the frame rate. A value not reported is simply left out.
     */
    fun streamBadges(video: VideoInfo?): List<String> {
        video ?: return emptyList()
        val quality = when (video.resolutionLabel) {
            null -> null
            "4K" -> "4K"
            "1440p", "1080p" -> "FHD"
            "720p" -> "HD"
            else -> "SD"
        }
        return listOfNotNull(quality, video.hdr, video.frameRate?.takeIf { it > 0 }?.let { "${Math.round(it)} fps" })
    }

    /** Opacity of the darkest end of the banner's shade. */
    fun shade(backdrop: OsdBackdrop): Float = when (backdrop) {
        OsdBackdrop.NONE -> 0.5f
        OsdBackdrop.LIGHT -> 0.87f
        OsdBackdrop.STRONG -> 0.97f
    }

    /**
     * The quick-info line: resolution with HDR / Dolby Vision, audio, bitrate, catch-up and the time, each only
     * when switched on and known. Nothing is guessed: a value the stream has not reported is left out.
     */
    fun quickInfo(info: OsdInfo, video: VideoInfo?, audio: String?, bandwidthKbps: Long?, catchup: Boolean, clock: String?): List<String> = buildList {
        if (info.resolution && video != null) {
            val h = video.height
            val res = when {
                h >= 2000 || video.width >= 3800 -> "4K"
                h >= 1000 || video.width >= 1900 -> "FHD"
                h >= 700 -> "HD"
                h > 0 -> "SD"
                else -> null
            }
            res?.let(::add)
            video.hdr?.takeIf { it.isNotBlank() }?.let { add(if (it.contains("vision", true) || it.equals("DV", true)) "Dolby Vision" else it.uppercase()) }
        }
        if (info.audioCodec) audio?.takeIf { it.isNotBlank() }?.let(::add)
        if (info.bitrate) (video?.bitrate?.toLong()?.div(1000) ?: bandwidthKbps)?.takeIf { it > 0 }?.let { kbps ->
            add(if (kbps >= 1000) "%.1f Mb/s".format(kbps / 1000.0) else "$kbps kb/s")
        }
        if (info.catchupTag && catchup) add("Catch-up")
        if (info.clock) clock?.let(::add)
    }
}
