package com.magstrem.core.data.integrations

import com.google.common.truth.Truth.assertThat
import com.magstrem.data.addons.AddonManifests
import org.junit.Test

class IntegrationsTest {
    private fun manifest(resources: String, catalogs: String = "[]", types: String = "[\"movie\",\"series\"]") =
        AddonManifests.parse("""{"id":"org.x","version":"1.0.0","name":"X","resources":$resources,"types":$types,"catalogs":$catalogs}""")

    private val twoCatalogs = """[{"type":"movie","id":"top","name":"Top movies"},{"type":"series","id":"new","name":"New shows"},{"type":"channel","id":"tv","name":"Channels"}]"""

    @Test fun `addon shape - catalog-only, stream-only, both, and nothing usable`() {
        val catalogOnly = manifest("[\"catalog\",\"meta\"]", twoCatalogs)
        assertThat(AddonShapes.of(catalogOnly)).isEqualTo(AddonShape.CATALOGS)
        // A channel catalog is not a row: only movie and series ones count.
        assertThat(AddonShapes.rowCatalogs(catalogOnly).map { it.id }).containsExactly("top", "new").inOrder()
        assertThat(AddonShapes.of(manifest("[\"stream\"]"))).isEqualTo(AddonShape.STREAMS)
        assertThat(AddonShapes.of(manifest("[\"catalog\",\"stream\"]", twoCatalogs))).isEqualTo(AddonShape.BOTH)
        assertThat(AddonShapes.of(manifest("[\"catalog\"]", """[{"type":"channel","id":"tv","name":"Channels"}]"""))).isEqualTo(AddonShape.NOTHING)
        assertThat(AddonShapes.summary(catalogOnly)).isEqualTo("X: 2 catalog rows")
    }

    @Test fun `sanitising trims, adds a scheme, and refuses what cannot be a key or address`() {
        assertThat(SecretSanitizer.clean(SecretKind.TMDB_API_KEY, "  0123456789abcdef0123456789abcdef\n").getOrThrow()).isEqualTo("0123456789abcdef0123456789abcdef")
        assertThat(SecretSanitizer.clean(SecretKind.TMDB_API_KEY, "abc").exceptionOrNull()?.message).contains("too short")
        assertThat(SecretSanitizer.clean(SecretKind.TMDB_API_KEY, "0123456789 abcdef0123").exceptionOrNull()?.message).contains("no spaces")
        assertThat(SecretSanitizer.clean(SecretKind.TMDB_API_KEY, "\n").exceptionOrNull()?.message).isEqualTo("Nothing was entered")
        // A v4 read-access token (a JWT) is accepted: the app authenticates with it.
        assertThat(SecretSanitizer.clean(SecretKind.TMDB_API_KEY, "eyJhbGciOiJIUzI1NiJ9." + "a".repeat(80) + ".sig").isSuccess).isTrue()
        assertThat(SecretSanitizer.clean(SecretKind.STREMIO_MANIFEST_URL, "addon.example/abc/manifest.json\n").getOrThrow()).isEqualTo("https://addon.example/abc/manifest.json")
        assertThat(SecretSanitizer.clean(SecretKind.STREMIO_MANIFEST_URL, "stremio://addon.example/manifest.json").getOrThrow()).isEqualTo("https://addon.example/manifest.json")
        assertThat(SecretSanitizer.clean(SecretKind.STREMIO_MANIFEST_URL, "https://user:pass@addon.example/manifest.json").exceptionOrNull()?.message).contains("user:pass@")
        assertThat(SecretSanitizer.clean(SecretKind.STREMIO_MANIFEST_URL, "https://x/" + "a".repeat(2100)).exceptionOrNull()?.message).contains("longer than")
        assertThat(SecretSanitizer.clean(SecretKind.SPATIALPOSTERS_KEY, "posters.example").getOrThrow()).isEqualTo("https://posters.example")
    }

    @Test fun `keyboards follow the kind, and every kind describes itself`() {
        assertThat(SecretSanitizer.isUrlKeyboard(SecretKind.TMDB_API_KEY)).isFalse()
        assertThat(SecretSanitizer.isUrlKeyboard(SecretKind.STREMIO_MANIFEST_URL)).isTrue()
        SecretKind.entries.forEach { k ->
            assertThat(k.label).isNotEmpty(); assertThat(k.hint).isNotEmpty(); assertThat(k.providerHelpUrl).startsWith("https://")
        }
    }
}
