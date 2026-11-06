package com.magstrem.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** XOR "cipher" stands in for the Keystore (unavailable under Robolectric); verifies storage wiring. */
private class FakeCipher : SecretCipher {
    override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    override fun decrypt(blob: ByteArray) = encrypt(blob)
}

private class BrokenCipher : SecretCipher {
    override fun encrypt(plain: ByteArray) = plain
    override fun decrypt(blob: ByteArray): ByteArray = throw javax.crypto.AEADBadTagException("key invalidated")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecretStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun storeFile() = PreferenceDataStoreFactory.create(scope = TestScope(UnconfinedTestDispatcher())) { tmp.newFile("s.preferences_pb") }

    @Test fun `round trips and never stores plaintext`() = runTest {
        val ds = storeFile()
        val store = DataStoreSecretStore(ds, FakeCipher())
        store.put("playlist:1:password", "hunter2")
        assertThat(store.get("playlist:1:password")).isEqualTo("hunter2")
        assertThat(ds.data.first()[stringPreferencesKey("playlist:1:password")]).doesNotContain("hunter2")
        store.remove("playlist:1:password")
        assertThat(store.get("playlist:1:password")).isNull()
    }

    @Test fun `undecryptable secret reads as missing`() = runTest {
        val store = DataStoreSecretStore(storeFile(), BrokenCipher())
        store.put("k", "v")
        assertThat(store.get("k")).isNull()
    }
}
