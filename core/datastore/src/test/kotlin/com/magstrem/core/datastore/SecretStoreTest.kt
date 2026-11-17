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

    @Test fun `a secret is decrypted once per run, and a new value or a removal is seen at once`() = runTest {
        var decrypts = 0
        val counting = object : SecretCipher {
            private val inner = FakeCipher()
            override fun encrypt(plain: ByteArray) = inner.encrypt(plain)
            override fun decrypt(blob: ByteArray): ByteArray { decrypts++; return inner.decrypt(blob) }
        }
        val ds = storeFile()
        DataStoreSecretStore(ds, counting).put("playlist:1:password", "hunter2")
        // A new run (a fresh store over the same file): the first read goes through the cipher, the next ones do not.
        val store = DataStoreSecretStore(ds, counting)
        repeat(5) { assertThat(store.get("playlist:1:password")).isEqualTo("hunter2") }
        assertThat(decrypts).isEqualTo(1)
        store.put("playlist:1:password", "changed")
        assertThat(store.get("playlist:1:password")).isEqualTo("changed")
        store.remove("playlist:1:password")
        assertThat(store.get("playlist:1:password")).isNull()
        assertThat(decrypts).isEqualTo(1)
        assertThat(ds.data.first()[stringPreferencesKey("playlist:1:password")]).isNull() // and nothing readable is left on disk
    }

    @Test fun `undecryptable secret reads as missing`() = runTest {
        val ds = storeFile()
        DataStoreSecretStore(ds, BrokenCipher()).put("k", "v")
        // A later run, with the key gone: what is on disk can no longer be read.
        assertThat(DataStoreSecretStore(ds, BrokenCipher()).get("k")).isNull()
    }
}
