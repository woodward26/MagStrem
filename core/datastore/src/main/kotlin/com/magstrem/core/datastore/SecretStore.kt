package com.magstrem.core.datastore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Stores credentials (Xtream passwords, tokenised playlist URLs). Values never leave this API in logs. */
interface SecretStore {
    suspend fun put(key: String, value: String)
    suspend fun get(key: String): String?
    suspend fun remove(key: String)
}

/** Symmetric cipher abstraction so the store is testable off-device (Robolectric has no AndroidKeyStore). */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a non-exportable key held by the Android Keystore (hardware-backed where the
 * device supports it). Blob layout: [12-byte IV][ciphertext+tag].
 *
 * Replaces the deprecated androidx.security EncryptedSharedPreferences.
 */
class KeystoreSecretCipher : SecretCipher {
    private val alias = "magstrem.secrets.v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > IV_SIZE) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV_SIZE))
        return cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
    }

    private companion object { const val IV_SIZE = 12 }
}

private val Context.secretStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

@Singleton
class DataStoreSecretStore internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
) : SecretStore {

    @Inject constructor(@ApplicationContext context: Context) : this(context.secretStore, KeystoreSecretCipher())

    override suspend fun put(key: String, value: String) {
        val blob = Base64.encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        store.edit { it[stringPreferencesKey(key)] = blob }
    }

    override suspend fun get(key: String): String? {
        val blob = store.data.first()[stringPreferencesKey(key)] ?: return null
        return runCatching { String(cipher.decrypt(Base64.decode(blob, Base64.NO_WRAP)), Charsets.UTF_8) }
            // A key invalidated by the OS (e.g. lock-screen reset on some OEMs) makes the secret
            // unrecoverable; surface "missing" so the UI asks the user to re-enter it.
            .getOrNull()
    }

    override suspend fun remove(key: String) {
        store.edit { it.remove(stringPreferencesKey(key)) }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SecretStoreModule {
    @Binds abstract fun bind(impl: DataStoreSecretStore): SecretStore
}
