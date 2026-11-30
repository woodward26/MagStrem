package com.magstrem.feature.details

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ProfileLoadTest {
    @Test fun `an empty answer without a TMDB key says no key, not nothing there`() = runTest {
        val load = loadProfile(hasKey = { false }) { null as String? }
        assertThat(load.loading).isFalse()
        assertThat(load.value).isNull()
        assertThat(load.noKey).isTrue()
    }

    @Test fun `an empty answer with a key set is a failed or missing page, which offers a retry`() = runTest {
        val load = loadProfile(hasKey = { true }) { null as String? }
        assertThat(load.value).isNull()
        assertThat(load.noKey).isFalse()
    }

    @Test fun `a found profile does not ask about the key`() = runTest {
        var asked = false
        val load = loadProfile(hasKey = { asked = true; false }) { "profile" }
        assertThat(load.value).isEqualTo("profile")
        assertThat(load.noKey).isFalse()
        assertThat(asked).isFalse()
    }
}
