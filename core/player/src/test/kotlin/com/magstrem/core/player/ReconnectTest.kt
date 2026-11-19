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
}
