package com.magstrem.core.mpv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Chapter
import com.magstrem.core.model.FilmFacts
import org.junit.Test

class MpvFactsTest {
    private fun read(vararg props: Pair<String, String>) = props.toMap().let { p -> MpvFacts.read { p[it] } }

    @Test fun `picture and sound facts in the same words as the standard player`() {
        assertThat(
            read(
                "video-params/w" to "3840", "video-params/h" to "1600", "video-params/gamma" to "bt.1886", "video-params/pixelformat" to "p010",
                "video-format" to "hevc", "audio-codec-name" to "eac3", "track-list/count" to "2",
                "track-list/0/type" to "audio", "track-list/0/selected" to "no", "track-list/0/demux-channel-count" to "2",
                "track-list/1/type" to "audio", "track-list/1/selected" to "yes", "track-list/1/demux-channel-count" to "6",
            ),
        ).isEqualTo(FilmFacts(width = 3840, height = 1600, sdr = true, bitDepth = 10, codec = "HEVC", sound = "Dolby Digital+", channels = "5.1"))
    }

    @Test fun `HDR by its transfer curve, a hardware picture's own format before the wrapper's`() {
        val pq = read("video-params/w" to "3840", "video-params/h" to "2160", "video-params/gamma" to "pq", "video-params/pixelformat" to "mediacodec", "video-params/hw-pixelformat" to "yuv420p10", "video-format" to "av1")
        assertThat(pq).isEqualTo(FilmFacts(width = 3840, height = 2160, hdr = "HDR10", bitDepth = 10, codec = "AV1"))
        assertThat(read("video-params/gamma" to "hlg").hdr).isEqualTo("HLG")
    }

    @Test fun `what mpv does not say stays unknown`() {
        assertThat(MpvFacts.read { null }).isEqualTo(FilmFacts())
        val f = read("video-params/w" to "1280", "video-params/h" to "720", "video-params/pixelformat" to "mediacodec", "video-format" to "h264", "audio-codec-name" to "flac")
        assertThat(f).isEqualTo(FilmFacts(width = 1280, height = 720, codec = "H.264", sound = "FLAC"))
        assertThat(read("video-params/pixelformat" to "yuv420p").bitDepth).isEqualTo(8)
        assertThat(read("video-params/pixelformat" to "nv12").bitDepth).isEqualTo(8)
    }

    @Test fun `the file's chapters`() {
        val p = mapOf(
            "chapter-list/count" to "3", "chapter-list/0/time" to "0.000000", "chapter-list/0/title" to "Scene 1",
            "chapter-list/1/time" to "61.500000", "chapter-list/2/time" to "bad", "chapter-list/2/title" to "Broken",
        )
        assertThat(MpvFacts.chapters { p[it] }).containsExactly(Chapter(0, "Scene 1"), Chapter(61_500, null)).inOrder()
        assertThat(MpvFacts.chapters { null }).isEmpty()
    }
}
