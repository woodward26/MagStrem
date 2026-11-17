package com.magstrem.feature.settings

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.PlaylistSourceType
import org.junit.Test

class OnboardingTest {
    @Test fun `first launch with no playlists opens the wizard, a returning viewer never sees it`() {
        assertThat(OnboardingGate.shouldStart(playlistCount = 0, wizardDone = false)).isTrue()
        assertThat(OnboardingGate.shouldStart(playlistCount = 1, wizardDone = false)).isFalse() // has playlists
        assertThat(OnboardingGate.shouldStart(playlistCount = 3, wizardDone = true)).isFalse()
        assertThat(OnboardingGate.shouldStart(playlistCount = 0, wizardDone = true)).isFalse() // skipped or finished once
    }

    @Test fun `inline errors name the actual problem`() {
        fun url(type: WizardType, v: String) = WizardValidation.check(type, WizardField.URL, v, "", "", "")
        assertThat(url(WizardType.M3U, "")).isEqualTo("Enter the address")
        assertThat(url(WizardType.M3U, "provider.example/list.m3u")).isEqualTo("Start the address with http:// or https://")
        assertThat(url(WizardType.M3U, "rtmp://provider.example/list")).isEqualTo("Only http:// or https:// addresses work (this one starts with rtmp://)")
        assertThat(url(WizardType.M3U, "https://provider.example/list.m3u")).isNull()
        assertThat(url(WizardType.XTREAM, "provider.example:8080")).isNull() // a bare server is fine for Xtream
        assertThat(WizardValidation.all(WizardType.XTREAM, "http://p.example", "", "")).containsExactly(
            WizardField.USERNAME, "Enter the username your provider gave you", WizardField.PASSWORD, "Enter the password your provider gave you",
        )
        assertThat(WizardValidation.all(WizardType.M3U, "http://p.example/a.m3u", "", "")).isEmpty() // no login for M3U
        assertThat(WizardValidation.check(WizardType.M3U, WizardField.EPG, "", "", "", "")).isNull() // the guide is optional
    }

    @Test fun `the last screen reports import progress and failure from the saved playlist`() {
        fun p(refreshed: Long?, error: String?, channels: Int) = Playlist(1, "P", PlaylistSourceType.M3U_URL, null, null, 24, refreshed, error, channels)
        assertThat(importStatus(null)).isEqualTo("Saving…")
        assertThat(importStatus(p(null, null, 0))).startsWith("Importing channels")
        assertThat(importStatus(p(5, null, 120))).isEqualTo("Imported 120 channels.")
        // Failed: the playlist is still there (Retry needs no typing), and the reason is shown.
        assertThat(importStatus(p(null, "HTTP 503", 0))).isEqualTo("Import failed: HTTP 503")
    }
}
