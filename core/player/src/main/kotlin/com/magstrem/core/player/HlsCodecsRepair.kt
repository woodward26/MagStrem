@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.magstrem.core.player

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Some providers' HLS playlists list only the video codec in a variant's `CODECS` (`"avc1.64001f"`) although its
 * segments carry the sound as well. The player takes that list at its word, prepares from the playlist alone and
 * never looks for an audio track: the channel plays silent.
 *
 * When no variant lists an audio codec and there is no separate audio rendition, the `CODECS` lists are dropped
 * before parsing, so the player reads the first segment to see what it really holds. Playlists that do name an audio
 * codec, or that have separate audio, are passed through untouched (and still prepare from the playlist alone).
 */
internal class HlsCodecsRepair(
    private val inner: HlsPlaylistParserFactory = DefaultHlsPlaylistParserFactory(),
) : HlsPlaylistParserFactory {

    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
        val parser = inner.createPlaylistParser()
        return ParsingLoadable.Parser { uri: Uri, input: InputStream ->
            val bytes = input.readBytes()
            val text = String(bytes, Charsets.UTF_8)
            val fixed = withoutVideoOnlyCodecs(text)
            parser.parse(uri, if (fixed === text) ByteArrayInputStream(bytes) else ByteArrayInputStream(fixed.toByteArray(Charsets.UTF_8)))
        }
    }

    /** Media playlists (the segment lists) carry no codec lists: unchanged. */
    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?,
    ): ParsingLoadable.Parser<HlsPlaylist> = inner.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist)

    companion object {
        private const val STREAM_INF = "#EXT-X-STREAM-INF:"
        private val CODECS = Regex("""(?<=[:,])CODECS="([^"]*)",?""")
        private val AUDIO_RENDITION = Regex("""^#EXT-X-MEDIA:.*\bTYPE=AUDIO\b""")

        /** Codec names (the part before the first dot) that are sound. */
        private val AUDIO_CODECS = setOf(
            "mp4a", "ac-3", "ec-3", "ac-4", "opus", "flac", "alac", "mp3", "mha1", "mhm1",
            "dtsc", "dtse", "dtsh", "dtsl", "dtsx", "vorbis",
        )

        /**
         * [text] with the `CODECS` lists removed from its variants when none of them names an audio codec and the
         * playlist has no separate audio rendition; otherwise [text] itself (the same instance).
         */
        fun withoutVideoOnlyCodecs(text: String): String {
            if (!text.contains(STREAM_INF)) return text // a media playlist, or not HLS at all
            val lines = text.lines()
            if (lines.any { AUDIO_RENDITION.containsMatchIn(it.trim()) }) return text
            val variants = lines.filter { it.trimStart().startsWith(STREAM_INF) }
            val declared = variants.mapNotNull { CODECS.find(it)?.groupValues?.get(1) }
            if (declared.isEmpty()) return text
            val namesAudio = declared.any { list ->
                list.split(',').any { it.trim().substringBefore('.').lowercase() in AUDIO_CODECS }
            }
            if (namesAudio) return text
            return lines.joinToString("\n") { line ->
                if (line.trimStart().startsWith(STREAM_INF)) line.replace(CODECS, "").trimEnd().removeSuffix(",") else line
            }
        }
    }
}
