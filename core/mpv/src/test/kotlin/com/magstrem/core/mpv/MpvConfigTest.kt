package com.magstrem.core.mpv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MpvPicture
import com.magstrem.core.model.MpvScaling
import com.magstrem.core.model.MpvSettings
import com.magstrem.core.model.PassthroughFormat
import com.magstrem.core.model.SubtitleBackground
import com.magstrem.core.model.SubtitleColor
import com.magstrem.core.model.SubtitleStyle
import org.junit.Test

class MpvConfigTest {
    private fun opts(s: MpvSettings, pass: Set<PassthroughFormat> = emptySet()) = MpvConfig.startOptions(s, pass, "/data/mpv").toMap()

    @Test fun `enhanced mode renders on the GPU with the viewer's filters`() {
        val o = opts(MpvSettings(MpvPicture.ENHANCED, deband = true, scaling = MpvScaling.HIGH))
        assertThat(o["vo"]).isEqualTo("gpu")
        assertThat(o["gpu-context"]).isEqualTo("android")
        assertThat(o["hwdec"]).isEqualTo("mediacodec-copy")
        assertThat(o["deband"]).isEqualTo("yes")
        assertThat(o["scale"]).isEqualTo("spline36")
        assertThat(o["config"]).isEqualTo("no") // no user config files can change behaviour
    }

    @Test fun `stereo conversion mixes surround down and passes nothing on untouched`() {
        val off = MpvConfig.startOptions(MpvSettings(), setOf(PassthroughFormat.AC3), "/data/mpv").toMap()
        assertThat(off).doesNotContainKey("audio-channels") // mpv's default
        assertThat(off["audio-spdif"]).isNotEqualTo("no")
        val on = MpvConfig.startOptions(MpvSettings(), setOf(PassthroughFormat.AC3), "/data/mpv", stereo = true).toMap()
        assertThat(on["audio-channels"]).isEqualTo("stereo")
        assertThat(on["audio-spdif"]).isEqualTo("no")
    }

    @Test fun `direct mode hands frames to the TV and hides subtitles it cannot draw`() {
        val o = opts(MpvSettings(MpvPicture.DIRECT))
        assertThat(o["vo"]).isEqualTo("mediacodec_embed")
        assertThat(o["hwdec"]).isEqualTo("mediacodec")
        assertThat(o["sub-visibility"]).isEqualTo("no")
        assertThat(o).doesNotContainKey("deband")
    }

    @Test fun `passthrough follows the formats the receiver may get`() {
        assertThat(MpvConfig.spdif(emptySet())).isEqualTo("no")
        assertThat(MpvConfig.spdif(setOf(PassthroughFormat.AC3, PassthroughFormat.EAC3, PassthroughFormat.TRUEHD))).isEqualTo("ac3,eac3,truehd")
        assertThat(opts(MpvSettings(), setOf(PassthroughFormat.DTS))["audio-spdif"]).isEqualTo("dts")
    }

    @Test fun `headers keep commas escaped and leave the user agent out`() {
        assertThat(MpvConfig.headerFields(mapOf("Referer" to "http://a/b", "X-Token" to "a,b", "User-Agent" to "x")))
            .isEqualTo("Referer: http://a/b,X-Token: a\\,b")
    }

    @Test fun `only addresses mpv can open itself`() {
        assertThat(MpvConfig.canOpen("https://server/movie.mkv")).isTrue()
        assertThat(MpvConfig.canOpen("http://server/movie.mkv")).isTrue()
        assertThat(MpvConfig.canOpen("smb://nas/share/movie.mkv")).isFalse()
        assertThat(MpvConfig.canOpen("xtream://123")).isFalse()
    }

    @Test fun `subtitle look carries over`() {
        val o = MpvConfig.subtitleOptions(SubtitleStyle(color = SubtitleColor.YELLOW, background = SubtitleBackground.BOX)).toMap()
        assertThat(o["sub-color"]).isEqualTo("#FFFFEB3B")
        assertThat(o["sub-border-style"]).isEqualTo("background-box")
        assertThat(o["sub-back-color"]).isEqualTo("#E6000000")
    }

    @Test fun `tracks are read with readable labels`() {
        val props = mapOf(
            "track-list/count" to "4",
            "track-list/0/type" to "video", "track-list/0/id" to "1",
            "track-list/1/type" to "audio", "track-list/1/id" to "1", "track-list/1/lang" to "en", "track-list/1/codec" to "eac3",
            "track-list/1/demux-channel-count" to "6", "track-list/1/selected" to "yes",
            "track-list/2/type" to "sub", "track-list/2/id" to "1", "track-list/2/title" to "Signs & Songs", "track-list/2/lang" to "en", "track-list/2/codec" to "ass",
            "track-list/3/type" to "sub", "track-list/3/id" to "2", "track-list/3/external" to "yes",
        )
        val t = MpvTracks.read { props[it] }
        assertThat(t.map { it.type }).containsExactly("video", "audio", "sub", "sub").inOrder()
        assertThat(t[1].label).isEqualTo("English\u2003EAC3\u20035.1")
        assertThat(t[1].selected).isTrue()
        assertThat(t[2].label).isEqualTo("Signs & Songs\u2003English\u2003ASS")
        assertThat(t[3].label).isEqualTo("Track 2\u2003external")
        assertThat(MpvTracks.read { null }).isEmpty()
    }
}
