package com.magstrem.data.mediaservers

import com.magstrem.core.model.HdrFormat
import com.magstrem.core.model.MediaQuality
import kotlinx.serialization.json.JsonObject

/**
 * Quality badges from a server's analysis of the actual file (never from the title): resolution, HDR
 * format and Dolby Atmos. Null when the server sent no stream information.
 */
internal object QualityInfo {
    private fun video(codec: String?): String? = when (codec?.lowercase()) {
        null -> null
        "hevc", "h265" -> "HEVC"
        "h264", "avc" -> "H.264"
        "av1" -> "AV1"
        "vp9" -> "VP9"
        "mpeg2video", "mpeg2" -> "MPEG-2"
        "vc1" -> "VC-1"
        else -> codec.uppercase()
    }

    /** "Dolby TrueHD 7.1" from a codec name (and profile, for DTS-HD) and a channel count. */
    private fun audio(codec: String?, profile: String?, channels: Int?): String? {
        val name = when (codec?.lowercase()) {
            null -> return null
            "truehd" -> "Dolby TrueHD"
            "eac3" -> "Dolby Digital+"
            "ac3" -> "Dolby Digital"
            "dts", "dca" -> when {
                profile?.contains("MA", true) == true -> "DTS-HD MA"
                profile?.contains("HRA", true) == true || profile?.contains("HD", true) == true -> "DTS-HD"
                else -> "DTS"
            }
            "dca-ma" -> "DTS-HD MA"
            "aac" -> "AAC"
            "flac" -> "FLAC"
            "opus" -> "Opus"
            "mp3" -> "MP3"
            "pcm", "pcm_s16le", "pcm_s24le" -> "PCM"
            else -> codec.uppercase()
        }
        val layout = when (channels) { null, 0 -> null; 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$channels ch" }
        return listOfNotNull(name, layout).joinToString(" ")
    }

    /** Jellyfin/Emby `MediaStreams` of one `MediaSources` entry ([source], for the file size). */
    fun jellyfin(streams: List<JsonObject>, source: JsonObject? = null): MediaQuality? {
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
        // The track the server would play first: its default, else the first one.
        val sound = streams.filter { it.str("Type") == "Audio" }.let { a -> a.firstOrNull { it.bool("IsDefault") == true } ?: a.firstOrNull() }
        return MediaQuality(
            uhd, hdr, atmos,
            width = video?.int("Width"), height = video?.int("Height"), videoCodec = video(video?.str("Codec")),
            audio = audio(sound?.str("Codec"), sound?.str("Profile"), sound?.int("Channels")), sizeBytes = source?.long("Size"),
        )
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
        val sound = streams.filter { it.int("streamType") == 2 }.let { a -> a.firstOrNull { it.bool("selected") == true || it.str("selected") == "1" } ?: a.firstOrNull() }
        val height = media.int("height") ?: when (media.str("videoResolution")?.lowercase()) { "4k" -> 2160; "1080" -> 1080; "720" -> 720; "480", "576", "sd" -> 480; else -> null }
        return MediaQuality(
            uhd, hdr, atmos,
            width = media.int("width"), height = height, videoCodec = video(media.str("videoCodec") ?: video?.str("codec")),
            audio = audio(media.str("audioCodec") ?: sound?.str("codec"), sound?.str("profile") ?: media.str("audioProfile"), media.int("audioChannels") ?: sound?.int("channels")),
            sizeBytes = media.arr("Part").firstOrNull()?.objOrNull()?.long("size"),
        )
    }
}
