package com.magstrem.core.mpv

import com.magstrem.core.model.Chapter
import com.magstrem.core.model.Chapters
import com.magstrem.core.model.FilmFacts

/**
 * What mpv knows about the file it plays, in the words the standard player uses, read through its properties (pure
 * apart from [get]; unit-tested). What mpv does not say stays unknown.
 */
object MpvFacts {
    fun read(get: (String) -> String?): FilmFacts {
        val gamma = get("video-params/gamma")?.takeIf { it.isNotBlank() }
        val hdr = when (gamma) { "pq" -> "HDR10"; "hlg" -> "HLG"; else -> null }
        return FilmFacts(
            width = get("video-params/w")?.toIntOrNull() ?: 0,
            height = get("video-params/h")?.toIntOrNull() ?: 0,
            hdr = hdr,
            sdr = gamma != null && gamma != "auto" && hdr == null,
            // With hardware decoding "pixelformat" only names the wrapper ("mediacodec").
            bitDepth = (get("video-params/hw-pixelformat") ?: get("video-params/pixelformat"))?.let(::depth),
            codec = get("video-format")?.takeIf { it.isNotBlank() }?.let(::codec),
            sound = get("audio-codec-name")?.takeIf { it.isNotBlank() }?.let(::sound),
            channels = selectedAudioChannels(get),
        )
    }

    fun chapters(get: (String) -> String?): List<Chapter> {
        val count = get("chapter-list/count")?.toIntOrNull() ?: return emptyList()
        return Chapters.of((0 until count).mapNotNull { i ->
            val seconds = get("chapter-list/$i/time")?.toDoubleOrNull() ?: return@mapNotNull null
            Chapter((seconds * 1000).toLong(), get("chapter-list/$i/title"))
        })
    }

    private fun depth(format: String): Int? = when {
        Regex("""p0?10|10[lb]e|gray10""").containsMatchIn(format) -> 10
        Regex("""p0?12|12[lb]e""").containsMatchIn(format) -> 12
        format == "nv12" || format == "nv21" || Regex("""yuvj?4\d\dp""").matches(format) -> 8
        else -> null
    }

    private fun codec(name: String): String = when (name.lowercase()) {
        "h264" -> "H.264"
        "hevc" -> "HEVC"
        "mpeg2video" -> "MPEG-2"
        else -> name.uppercase()
    }

    private fun sound(name: String): String = when (name.lowercase()) {
        "ac3" -> "Dolby Digital"
        "eac3" -> "Dolby Digital+"
        "truehd" -> "Dolby TrueHD"
        "opus" -> "Opus"
        "mp2", "mp3" -> "MPEG"
        else -> name.uppercase()
    }

    private fun selectedAudioChannels(get: (String) -> String?): String? {
        val count = get("track-list/count")?.toIntOrNull() ?: return null
        val i = (0 until count).firstOrNull { get("track-list/$it/type") == "audio" && get("track-list/$it/selected") == "yes" } ?: return null
        return when (val n = get("track-list/$i/demux-channel-count")?.toIntOrNull()) {
            null, 0 -> null
            1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"
            else -> "${n}ch"
        }
    }
}
