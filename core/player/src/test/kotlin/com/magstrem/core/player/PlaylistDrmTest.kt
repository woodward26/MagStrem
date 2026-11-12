package com.magstrem.core.player

import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.DrmScheme
import com.magstrem.core.model.StreamDrm
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaylistDrmTest {
    @Test fun `clearkey keys become a W3C licence response with base64url ids and keys`() {
        val json = String(PlaylistDrm.clearKeyResponse(mapOf("0123456789abcdef0123456789abcdef" to "fedcba9876543210fedcba9876543210")))
        assertThat(json).isEqualTo("""{"keys":[{"kty":"oct","kid":"ASNFZ4mrze8BI0VniavN7w","k":"_ty6mHZUMhD-3LqYdlQyEA"}],"type":"temporary"}""")
    }

    @Test fun `licence server, headers and system go into the media item`() {
        val c = PlaylistDrm.configuration(StreamDrm(DrmScheme.WIDEVINE, "https://lic.example/wv", mapOf("X-Auth" to "a")))
        assertThat(c.scheme).isEqualTo(C.WIDEVINE_UUID)
        assertThat(c.licenseUri.toString()).isEqualTo("https://lic.example/wv")
        assertThat(c.licenseRequestHeaders).containsExactly("X-Auth", "a")
        assertThat(PlaylistDrm.configuration(StreamDrm(DrmScheme.CLEARKEY, clearKeys = mapOf("a" to "b"))).licenseUri).isNull()
    }

    @Test fun `mime hints come from the path only, so a bare manifest URL has none`() {
        assertThat(LivePlayerController.mimeHint("https://cdn.example/live/manifest")).isNull()
        assertThat(LivePlayerController.mimeHint("https://cdn.example/a.mpd?t=1")).isEqualTo(androidx.media3.common.MimeTypes.APPLICATION_MPD)
    }
}
