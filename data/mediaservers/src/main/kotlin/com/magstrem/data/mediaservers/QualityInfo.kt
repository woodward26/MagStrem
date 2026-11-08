package com.magstrem.data.mediaservers

import com.magstrem.core.model.HdrFormat
import com.magstrem.core.model.MediaQuality
import kotlinx.serialization.json.JsonObject

/**
 * Quality badges from a server's analysis of the actual file (never from the title): resolution, HDR
 * format and Dolby Atmos. Null when the server sent no stream information.
 */
internal object QualityInfo {
    /** Jellyfin/Emby `MediaStreams`. */
    fun jellyfin(streams: List<JsonObject>): MediaQuality? {
        if (streams.isEmpty()) return null
        val video = streams.firstOrNull { it.str("Type") == "Video" }
        val uhd = video != null && ((video.int("Width") ?: 0) >= 3_800 || (video.int("Height") ?: 0) >= 2_100)
        val range = video?.str("VideoRangeType").orEmpty()
        val hdr = when {
            range.startsWith("DOVI") -> HdrFormat.DOLBY_VISION
            range == "HDR10Plus" -> HdrFormat.HDR10_PLUS
            range == "HDR10" -> HdrFormat.HDR10
            range == "HLG" -> HdrFormat.HLG
            video?.str("VideoRange") == "HDR" -> HdrFormat.HDR10
            else -> null
        }
        val atmos = streams.any { it.str("Type") == "Audio" && listOfNotNull(it.str("DisplayTitle"), it.str("Profile"), it.str("Title")).any { t -> t.contains("Atmos", true) } }
        return MediaQuality(uhd, hdr, atmos)
    }

    /** Plex `Media` element (with `Part[].Stream[]` when the detail endpoint was used). */
    fun plex(media: JsonObject?): MediaQuality? {
        media ?: return null
        val streams = media.arr("Part").mapNotNull { it.objOrNull() }.flatMap { p -> p.arr("Stream").mapNotNull { it.objOrNull() } }
        val uhd = media.str("videoResolution").equals("4k", true) || (media.int("width") ?: 0) >= 3_800
        val video = streams.firstOrNull { it.int("streamType") == 1 }
        val hdr = when {
            video == null -> null
            video.bool("DOVIPresent") == true -> HdrFormat.DOLBY_VISION
            video.str("colorTrc") == "smpte2084" -> HdrFormat.HDR10
            video.str("colorTrc") == "arib-std-b67" -> HdrFormat.HLG
            else -> null
        }
        val atmos = streams.any { it.int("streamType") == 2 && listOfNotNull(it.str("displayTitle"), it.str("extendedDisplayTitle"), it.str("title")).any { t -> t.contains("Atmos", true) } }
        return MediaQuality(uhd, hdr, atmos)
    }
}
