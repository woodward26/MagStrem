package com.magstrem.core.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import org.junit.Test

class PlayerHelpersTest {
    @Test fun `mime hints from url path ignore query strings`() {
        assertThat(LivePlayerController.mimeHint("http://h/live/1.m3u8?token=x")).isEqualTo(MimeTypes.APPLICATION_M3U8)
        assertThat(LivePlayerController.mimeHint("http://h/manifest.MPD")).isEqualTo(MimeTypes.APPLICATION_MPD)
        assertThat(LivePlayerController.mimeHint("http://h/live/u/p/1.ts")).isNull()
        assertThat(LivePlayerController.mimeHint("http://h/get.php?x=.m3u8")).isNull()
    }

    @Test fun `a m3u8 address that answers with something else is opened once as a plain stream`() {
        val hls = MimeTypes.APPLICATION_M3U8
        val malformed = androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
        assertThat(LivePlayerController.shouldIgnoreHint(malformed, hls, alreadyIgnored = false)).isTrue()
        assertThat(LivePlayerController.shouldIgnoreHint(androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED, hls, false)).isTrue()
        // Only once per stream, only for an HLS hint, and not for network trouble.
        assertThat(LivePlayerController.shouldIgnoreHint(malformed, hls, alreadyIgnored = true)).isFalse()
        assertThat(LivePlayerController.shouldIgnoreHint(malformed, MimeTypes.APPLICATION_MPD, false)).isFalse()
        assertThat(LivePlayerController.shouldIgnoreHint(malformed, null, false)).isFalse()
        assertThat(LivePlayerController.shouldIgnoreHint(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, hls, false)).isFalse()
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

    @Test fun `a picture counts for the channel it belongs to`() = kotlinx.coroutines.test.runTest {
        val state = kotlinx.coroutines.flow.MutableStateFlow(PlayerState(phase = PlaybackPhase.PLAYING, channelId = 1, lastStartupMs = 700))
        val seen = async { state.awaitPicture(2) }
        testScheduler.runCurrent()
        assertThat(seen.isCompleted).isFalse() // the channel before it
        state.value = PlayerState(phase = PlaybackPhase.LOADING, channelId = 2)
        testScheduler.runCurrent()
        assertThat(seen.isCompleted).isFalse() // still opening
        state.value = PlayerState(phase = PlaybackPhase.PLAYING, channelId = 2, lastStartupMs = 900)
        testScheduler.runCurrent()
        assertThat(seen.isCompleted).isTrue()
    }
}
