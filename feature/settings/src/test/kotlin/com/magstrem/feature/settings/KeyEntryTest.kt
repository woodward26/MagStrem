package com.magstrem.feature.settings

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.integrations.SecretKind
import com.magstrem.core.data.integrations.ValidationResult
import org.junit.Test

class KeyEntryTest {
    @Test fun `reveal lasts ten seconds`() {
        val until = 1_000L + REVEAL_MS
        assertThat(revealed(until, 1_000L)).isTrue()
        assertThat(revealed(until, 1_000L + REVEAL_MS - 1)).isTrue()
        assertThat(revealed(until, 1_000L + REVEAL_MS)).isFalse()
        assertThat(revealed(0L, 5L)).isFalse()
    }

    @Test fun `phone is the default, saved keys show masked, add-ons always add another`() {
        assertThat(KeyEntryState(SecretKind.TMDB_API_KEY).mode).isEqualTo(EntryMode.QR)
        assertThat(KeyEntryState(SecretKind.TMDB_API_KEY, saved = true).showSaved).isTrue()
        assertThat(KeyEntryState(SecretKind.TMDB_API_KEY, saved = true, editing = true).showSaved).isFalse()
        assertThat(KeyEntryState(SecretKind.STREMIO_MANIFEST_URL, saved = true).showSaved).isFalse()
        assertThat(EntryMode.entries.map { it.label }).containsExactly("Phone", "Paste", "Type it").inOrder()
    }

    @Test fun `results read differently - saved, refused, could not check`() {
        assertThat(resultText(ValidationResult.Valid("k", "TMDB accepted the key"))).isEqualTo("Saved. TMDB accepted the key")
        assertThat(resultText(ValidationResult.Invalid("TMDB rejected the key"))).isEqualTo("TMDB rejected the key")
        assertThat(resultText(ValidationResult.Unreachable("timeout"))).startsWith("Could not check right now")
    }
}
