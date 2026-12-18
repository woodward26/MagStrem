package com.magstrem.core.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReconnectTest {
    @Test fun `network back reopens a stream that is retrying or failed on the network, and nothing else`() {
        assertThat(Reconnect.onNetworkBack(PlayerState(phase = PlaybackPhase.RECOVERING))).isTrue()
        assertThat(Reconnect.onNetworkBack(PlayerState(phase = PlaybackPhase.ERROR, errorKind = PlaybackErrorKind.NETWORK))).isTrue()
        assertThat(Reconnect.onNetworkBack(PlayerState(phase = PlaybackPhase.ERROR, errorKind = PlaybackErrorKind.UNSUPPORTED_FORMAT))).isFalse()
        assertThat(Reconnect.onNetworkBack(PlayerState(phase = PlaybackPhase.ERROR, errorKind = PlaybackErrorKind.ARCHIVE_UNAVAILABLE))).isFalse()
        for (p in listOf(PlaybackPhase.PLAYING, PlaybackPhase.PAUSED, PlaybackPhase.BUFFERING, PlaybackPhase.IDLE, PlaybackPhase.ENDED)) {
            assertThat(Reconnect.onNetworkBack(PlayerState(phase = p))).isFalse()
        }
    }

    @Test fun `a failed live channel is tried again, for ten minutes, unless another try cannot help`() {
        val http = androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        val timeout = androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        val other = androidx.media3.common.PlaybackException.ERROR_CODE_UNSPECIFIED
        for (code in listOf(http, timeout, other)) {
            assertThat(AutoReconnect.shouldTry(live = true, archive = false, errorCode = code, failingForMs = 0)).isTrue()
        }
        assertThat(AutoReconnect.shouldTry(true, false, http, AutoReconnect.GIVE_UP_MS - 1)).isTrue()
        assertThat(AutoReconnect.shouldTry(true, false, http, AutoReconnect.GIVE_UP_MS)).isFalse()
        // Films, episodes and catch-up have their own handling.
        assertThat(AutoReconnect.shouldTry(live = false, archive = false, errorCode = http, failingForMs = 0)).isFalse()
        assertThat(AutoReconnect.shouldTry(live = true, archive = true, errorCode = http, failingForMs = 0)).isFalse()
        // The same answer again in five seconds: a format this TV cannot decode, a DRM licence, cleartext not allowed.
        for (code in listOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        )) assertThat(AutoReconnect.shouldTry(true, false, code, 0)).isFalse()
    }

    @Test fun `the countdown rounds up to whole seconds`() {
        assertThat(AutoReconnect.secondsLeft(AutoReconnect.DELAY_MS)).isEqualTo(5)
        assertThat(AutoReconnect.secondsLeft(4_001)).isEqualTo(5)
        assertThat(AutoReconnect.secondsLeft(1_000)).isEqualTo(1)
        assertThat(AutoReconnect.secondsLeft(1)).isEqualTo(1)
        assertThat(AutoReconnect.secondsLeft(0)).isEqualTo(0)
    }
}
