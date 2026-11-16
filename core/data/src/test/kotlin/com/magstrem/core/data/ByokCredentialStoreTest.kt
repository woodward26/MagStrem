package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.datastore.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ByokCredentialStoreTest {
    private class Secrets : SecretStore {
        val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun get(key: String): String? = map[key]
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private fun store(secrets: Secrets) = ByokCredentialStore(secrets, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO)

    @Test fun `the old single TMDB value moves to the right field and only masks are exposed`() = runBlocking {
        val token = "eyJhbGciOiJIUzI1NiJ9." + "a".repeat(60) + ".sig9f2a"
        val secrets = Secrets().apply { map["metadata:tmdb"] = token; map["metadata:omdb"] = "omdbkey1" }
        val vault = store(secrets)
        vault.awaitLoaded()
        val s = vault.state.value
        assertThat(s.isTmdbConfigured).isTrue()
        assertThat(s.tmdbTokenMask).isEqualTo("••••" + token.takeLast(4))
        assertThat(s.tmdbApiKeyMask).isNull()
        assertThat(s.omdbMask).isEqualTo("••••key1")
        assertThat(s.toString()).doesNotContain(token)
        assertThat(secrets.map).doesNotContainKey("metadata:tmdb")
        assertThat(vault.tmdbCredential()!!.readToken).isEqualTo(token)
    }

    @Test fun `statuses, clearing, and a new WeTrakr app key signs the account out`() = runBlocking {
        val vault = store(Secrets())
        vault.awaitLoaded()
        assertThat(vault.state.value.tmdbStatus).isEqualTo(KeyStatus.NOT_CONFIGURED)
        vault.setTmdb("abcd1234", null)
        assertThat(vault.state.value.tmdbStatus).isEqualTo(KeyStatus.SAVED)
        vault.setTmdbStatus(KeyStatus.CONNECTED, "ok")
        assertThat(vault.state.value.tmdbStatus).isEqualTo(KeyStatus.CONNECTED)
        vault.clearTmdb()
        assertThat(vault.state.value.isTmdbConfigured).isFalse()
        assertThat(vault.tmdbCredential()).isNull()

        vault.setWeTrakrAppKey("app-one")
        vault.setWeTrakrTokens("a", "r", 1L)
        assertThat(vault.state.value.isWeTrakrConfigured).isTrue()
        vault.setWeTrakrAppKey("app-one") // same key: still signed in
        assertThat(vault.state.value.weTrakrSignedIn).isTrue()
        vault.setWeTrakrAppKey("app-two")
        assertThat(vault.state.value.weTrakrSignedIn).isFalse()
        assertThat(vault.weTrakrCredentials()!!.accessToken).isNull()
    }
}
