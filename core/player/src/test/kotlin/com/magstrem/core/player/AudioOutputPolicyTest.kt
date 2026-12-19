package com.magstrem.core.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.PassthroughFormat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioOutputPolicyTest {
    private val rules = AudioOutputPolicy.Rules

    @Test fun `a format switched off is decoded, the others still go to the receiver`() {
        val off = setOf(PassthroughFormat.DTS, PassthroughFormat.DTS_HD)
        assertThat(rules.blocks(MimeTypes.AUDIO_DTS, off, bluetooth = false)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_DTS_HD, off, bluetooth = false)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_DTS_X, off, bluetooth = false)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_AC3, off, bluetooth = false)).isFalse()
        assertThat(rules.blocks(MimeTypes.AUDIO_TRUEHD, off, bluetooth = false)).isFalse()
        // Atmos carried in Dolby Digital Plus follows the Dolby Digital Plus switch.
        assertThat(rules.blocks(MimeTypes.AUDIO_E_AC3_JOC, setOf(PassthroughFormat.EAC3), bluetooth = false)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_E_AC3, emptySet(), bluetooth = false)).isFalse()
    }

    @Test fun `bluetooth headphones get decoded sound whatever the settings say`() {
        assertThat(rules.blocks(MimeTypes.AUDIO_AC3, emptySet(), bluetooth = true)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_TRUEHD, emptySet(), bluetooth = true)).isTrue()
        // Decoded sound is never blocked.
        assertThat(rules.blocks(MimeTypes.AUDIO_RAW, PassthroughFormat.entries.toSet(), bluetooth = true)).isFalse()
        assertThat(rules.blocks(null, PassthroughFormat.entries.toSet(), bluetooth = true)).isFalse()
    }

    @Test fun `mixing to stereo needs decoded sound, so nothing encoded is passed on`() {
        assertThat(rules.blocks(MimeTypes.AUDIO_AC3, emptySet(), bluetooth = false, stereo = true)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_E_AC3_JOC, emptySet(), bluetooth = false, stereo = true)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_DTS_HD, emptySet(), bluetooth = false, stereo = true)).isTrue()
        assertThat(rules.blocks(MimeTypes.AUDIO_RAW, emptySet(), bluetooth = false, stereo = true)).isFalse()
        // Any encoded format is decoded here (AAC was never passed on anyway).
        assertThat(rules.blocks(MimeTypes.AUDIO_AAC, emptySet(), bluetooth = false, stereo = true)).isTrue()
    }

    @Test fun `output label says decoded or bitstream, with the route`() {
        assertThat(rules.describeOutput(C.ENCODING_PCM_16BIT, 6, AudioRoute.HDMI)).isEqualTo("PCM 5.1 (decoded)\u2003HDMI")
        assertThat(rules.describeOutput(C.ENCODING_PCM_FLOAT, 2, AudioRoute.BLUETOOTH)).isEqualTo("PCM stereo (decoded)\u2003Bluetooth")
        assertThat(rules.describeOutput(C.ENCODING_E_AC3_JOC, 6, AudioRoute.HDMI)).isEqualTo("Dolby Atmos (DD+) bitstream\u2003HDMI")
        assertThat(rules.describeOutput(C.ENCODING_DTS_HD, 8, null)).isEqualTo("DTS-HD bitstream")
    }

    /** A receiver that accepts everything, wrapped with the policy. */
    private class AcceptAll : androidx.media3.exoplayer.audio.ForwardingAudioSink(
        androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(ApplicationProvider.getApplicationContext<android.content.Context>()).build(),
    ) {
        override fun supportsFormat(format: Format) = true
        override fun getFormatSupport(format: Format) = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    }

    @Test fun `the player is told a switched-off format cannot be passed on, so it decodes it`() {
        val policy = AudioOutputPolicy(ApplicationProvider.getApplicationContext())
        val sink = PolicyAudioSink(AcceptAll(), policy)
        val dts = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_DTS).setChannelCount(6).setSampleRate(48_000).build()
        val ac3 = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).setSampleRate(48_000).build()
        assertThat(sink.supportsFormat(dts)).isTrue()

        policy.passthroughOff = setOf(PassthroughFormat.DTS)
        assertThat(sink.supportsFormat(dts)).isFalse()
        assertThat(sink.getFormatSupport(dts)).isEqualTo(AudioSink.SINK_FORMAT_UNSUPPORTED)
        assertThat(sink.supportsFormat(ac3)).isTrue()
    }
}
