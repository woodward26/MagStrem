package com.magstrem.core.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerHelpersTest {
    @Test fun `mime hints from url path ignore query strings`() {
        assertThat(LivePlayerController.mimeHint("http://h/live/1.m3u8?token=x")).isEqualTo(MimeTypes.APPLICATION_M3U8)
        assertThat(LivePlayerController.mimeHint("http://h/manifest.MPD")).isEqualTo(MimeTypes.APPLICATION_MPD)
        assertThat(LivePlayerController.mimeHint("http://h/live/u/p/1.ts")).isNull()
        assertThat(LivePlayerController.mimeHint("http://h/get.php?x=.m3u8")).isNull()
    }

    @Test fun `audio description names surround codecs`() {
        val atmos = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC).setChannelCount(6).build()
        assertThat(LivePlayerController.describeAudio(atmos)).isEqualTo("Dolby Atmos (DD+) 5.1")
        val aac = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(2).build()
        assertThat(LivePlayerController.describeAudio(aac)).isEqualTo("AAC Stereo")
    }

    @Test fun `video summary formats fractional frame rates`() {
        assertThat(VideoInfo(1920, 1080, 50f, "HEVC", null, "HDR10").summary).isEqualTo("1920×1080 • 50fps • HEVC • HDR10")
        assertThat(VideoInfo(1920, 1080, 59.94f, "H.264", null, null).summary).isEqualTo("1920×1080 • 59.940fps • H.264")
        assertThat(LivePlayerController.codecName(MimeTypes.VIDEO_AV1)).isEqualTo("AV1")
    }
}
