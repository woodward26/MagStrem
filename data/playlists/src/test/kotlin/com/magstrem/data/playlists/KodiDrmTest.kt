package com.magstrem.data.playlists

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.DrmScheme
import com.magstrem.core.model.PlaylistEntry
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream

/** DRM declarations in the forms Kodi's inputstream.adaptive accepts, as IPTV playlists write them. */
class KodiDrmTest {
    private val parser = PlaylistParser { KXmlParser() }
    private val kid = "0123456789abcdef0123456789abcdef"
    private val key = "fedcba9876543210fedcba9876543210"

    private fun entries(m3u: String): List<PlaylistEntry> {
        val out = mutableListOf<PlaylistEntry>()
        parser.parse(ByteArrayInputStream(m3u.trimIndent().toByteArray()), null) { out += it }
        return out
    }

    @Test fun `widevine licence server with headers, clearkey hex pairs, and a clear stream after them`() {
        val e = entries(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="a",Protected One
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #KODIPROP:inputstream.adaptive.license_key=https://lic.example/wv?t=1|User-Agent=Box%2F1.0&X-Auth=abc|R{SSM}|
            https://cdn.example/a/manifest.mpd
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key=$kid:$key
            #EXTINF:-1,Protected Two
            https://cdn.example/b/manifest.mpd
            #EXTINF:-1,Clear
            https://cdn.example/c.m3u8
            """,
        )
        val wv = e[0].drm!!
        assertThat(wv.scheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(wv.licenseUrl).isEqualTo("https://lic.example/wv?t=1")
        assertThat(wv.licenseHeaders).containsExactly("User-Agent", "Box/1.0", "X-Auth", "abc")
        assertThat(e[1].drm!!.scheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(e[1].drm!!.clearKeys).containsExactly(kid, key)
        assertThat(e[2].drm).isNull()
        // Licence servers and keys are secrets: they must not show up in logs through toString.
        assertThat(wv.toString()).doesNotContain("lic.example")
        assertThat(e[1].drm.toString()).doesNotContain(key)
    }

    @Test fun `clearkey as json, jwk set with base64url, drm_legacy and the newer drm json`() {
        val b64Kid = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(kid.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val b64Key = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val e = entries(
            """
            #EXTM3U
            #EXTINF:-1,Json map
            #KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey
            #KODIPROP:inputstream.adaptive.license_key={"$kid":"$key"}
            https://cdn.example/1.mpd
            #EXTINF:-1,Jwk set
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key={"keys":[{"kty":"oct","kid":"$b64Kid","k":"$b64Key"}],"type":"temporary"}
            https://cdn.example/2.mpd
            #EXTINF:-1,Legacy
            #KODIPROP:inputstream.adaptive.drm_legacy=org.w3.clearkey|${kid.uppercase()}:$key
            https://cdn.example/3.mpd
            #EXTINF:-1,New json
            #KODIPROP:inputstream.adaptive.drm={"com.widevine.alpha":{"license":{"server_url":"https://lic.example/x","req_headers":"Origin=https%3A%2F%2Fsite.example"}}}
            https://cdn.example/4.mpd
            #EXTINF:-1,New json keys
            #KODIPROP:inputstream.adaptive.drm={"org.w3.clearkey":{"license":{"keyids":{"$kid":"$key"}}}}
            https://cdn.example/5.mpd
            """,
        )
        e.take(3).forEach { assertThat(it.drm!!.clearKeys).containsExactly(kid, key) }
        assertThat(e[3].drm!!.licenseUrl).isEqualTo("https://lic.example/x")
        assertThat(e[3].drm!!.licenseHeaders).containsExactly("Origin", "https://site.example")
        assertThat(e[4].drm!!.clearKeys).containsExactly(kid, key)
    }

    @Test fun `unusable declarations are ignored, not guessed`() {
        val e = entries(
            """
            #EXTM3U
            #EXTINF:-1,Unknown system
            #KODIPROP:inputstream.adaptive.license_type=com.example.drm
            #KODIPROP:inputstream.adaptive.license_key=https://lic.example/
            https://cdn.example/1.mpd
            #EXTINF:-1,Widevine without a server
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #KODIPROP:inputstream.adaptive.license_key=$kid:$key
            https://cdn.example/2.mpd
            #EXTINF:-1,Short key
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key=abcd:1234
            https://cdn.example/3.mpd
            """,
        )
        assertThat(e.map { it.drm }).containsExactly(null, null, null)
    }

    @Test fun `stored form round-trips`() {
        val d = KodiDrm.parse("com.widevine.alpha", "https://lic.example/a|X-A=1", null, null)!!
        assertThat(com.magstrem.core.model.StreamDrm.fromMap(d.toMap())).isEqualTo(d)
        val c = KodiDrm.parse("clearkey", "$kid:$key", null, null)!!
        assertThat(com.magstrem.core.model.StreamDrm.fromMap(c.toMap())).isEqualTo(c)
    }
}
