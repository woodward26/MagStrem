package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MultiViewAccountsTest {
    // Windows: a live channel of account 1, an add-on film (no account), a provider film of account 1, empty.
    private val windows = listOf<Long?>(1, null, 1, null)

    @Test fun `live windows and provider copies hold their account's streams, add-on links none`() {
        assertThat(MultiViewAccounts.inUse(windows, 1, except = 3)).isEqualTo(2)
        // The window being replaced does not count against itself.
        assertThat(MultiViewAccounts.inUse(windows, 1, except = 0)).isEqualTo(1)
        assertThat(MultiViewAccounts.inUse(windows, 2, except = 3)).isEqualTo(0)
    }

    @Test fun `a window opens a stream only while the account has one free`() {
        assertThat(MultiViewAccounts.roomFor(windows, 1, index = 3, limit = 2)).isFalse()
        assertThat(MultiViewAccounts.roomFor(windows, 1, index = 3, limit = 3)).isTrue()
        // Replacing one of the account's own windows frees its stream first.
        assertThat(MultiViewAccounts.roomFor(windows, 1, index = 2, limit = 2)).isTrue()
        // An add-on window beside a one-stream account: the live channel keeps the stream.
        assertThat(MultiViewAccounts.roomFor(listOf(1L, null), 1, index = 1, limit = 1)).isFalse()
        // Another account, or a limit the provider does not say: no check.
        assertThat(MultiViewAccounts.roomFor(windows, 2, index = 3, limit = 1)).isTrue()
        assertThat(MultiViewAccounts.roomFor(windows, 1, index = 3, limit = null)).isTrue()
    }

    @Test fun `what the viewer is told`() {
        assertThat(MultiViewAccounts.full(2)).isEqualTo("All 2 of your IPTV account's streams are in use. Close a channel window, or play a film or series from an add-on here.")
        assertThat(MultiViewAccounts.fewerStreams(1)).isEqualTo("Your IPTV account allows 1 stream at once: the other windows can play films and series from add-ons or your servers.")
    }
}
