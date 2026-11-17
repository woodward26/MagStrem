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
 * [strongBox]: when the key is first created, ask for it to live in the device's separate security chip
 * (StrongBox, Android 9+). Few TVs have one; where it is missing or refuses, the key is created in the ordinary
 * hardware-backed Keystore instead. A key that already exists is used as it is, whichever kind it is.
 *
 * Replaces the deprecated androidx.security EncryptedSharedPreferences.
 */
class KeystoreSecretCipher(private val strongBox: Boolean = false) : SecretCipher {
    private val alias = "magstrem.secrets.v1"

    /** True when this run created the key in StrongBox (so a key that then proves unusable can be made again without it). */
    @Volatile var createdInStrongBox: Boolean = false
        private set

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        fun spec(inStrongBox: Boolean) = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply { if (inStrongBox && android.os.Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true) }
            .build()
        if (strongBox && strongBoxAllowed && android.os.Build.VERSION.SDK_INT >= 28) {
            // StrongBoxUnavailableException (a ProviderException) or any other refusal: fall through to the ordinary key.
            runCatching { generator.init(spec(true)); generator.generateKey() }.onSuccess { createdInStrongBox = true; return it }
        }
        generator.init(spec(false))
        return generator.generateKey()
    }

    /**
     * Removes a StrongBox key this run created, so the next use creates an ordinary one. Only ever called before
     * anything was stored under it (see [ResilientSecretCipher]); a key from an earlier run is never touched.
     */
    fun dropStrongBoxKeyCreatedNow(): Boolean {
        if (!createdInStrongBox) return false
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
        createdInStrongBox = false
        strongBoxAllowed = false
        return true
    }

    @Volatile private var strongBoxAllowed = true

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

/**
 * The Keystore cipher, with a fallback for TVs whose Keystore does not work (some budget sticks fail to create or
 * use AES keys). Decided once per install and remembered: if the Keystore works the first time, it is always
 * used; if it fails, a random AES-256 key kept in the app's private no-backup storage is used instead, which
 * protects stored secrets less (anyone able to read the app's private files could read it) but keeps them out of
 * plain text and out of backups. Secrets saved under one mode are never read under the other.
 */
class ResilientSecretCipher(private val context: Context) : SecretCipher {
    private val keystore = KeystoreSecretCipher(
        strongBox = android.os.Build.VERSION.SDK_INT >= 28 && context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_STRONGBOX_KEYSTORE),
    )
    private val marker get() = java.io.File(context.noBackupFilesDir, "secrets.software")
    private val keyFile get() = java.io.File(context.noBackupFilesDir, "secrets.key")

    private val delegate: SecretCipher by lazy {
        if (marker.exists()) return@lazy software()
        fun roundTrip() = runCatching { keystore.decrypt(keystore.encrypt(byteArrayOf(1, 2, 3))).contentEquals(byteArrayOf(1, 2, 3)) }.getOrDefault(false)
        // A security chip that made the key but cannot use it: make an ordinary Keystore key and try once more.
        val works = roundTrip() || (keystore.dropStrongBoxKeyCreatedNow() && roundTrip())
        if (works) keystore else { marker.writeText("1"); software() }
    }

    /** True when the hardware-backed Keystore could not be used on this TV. */
    val usingSoftwareKey: Boolean get() = delegate !== keystore

    private fun software(): SecretCipher {
        val bytes = if (keyFile.exists()) keyFile.readBytes() else ByteArray(32).also { java.security.SecureRandom().nextBytes(it); keyFile.writeBytes(it) }
        return SoftwareSecretCipher(javax.crypto.spec.SecretKeySpec(bytes, "AES"))
    }

    override fun encrypt(plain: ByteArray): ByteArray = delegate.encrypt(plain)
    override fun decrypt(blob: ByteArray): ByteArray = delegate.decrypt(blob)
}

/** AES-256-GCM with a key held in memory (see [ResilientSecretCipher]). Same blob layout as [KeystoreSecretCipher]. */
class SoftwareSecretCipher(private val key: SecretKey) : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 12) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
        return cipher.doFinal(blob, 12, blob.size - 12)
    }
}

private val Context.secretStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

@Singleton
class DataStoreSecretStore internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
) : SecretStore {

    @Inject constructor(@ApplicationContext context: Context) : this(context.secretStore, ResilientSecretCipher(context))

    /**
     * Values already read or written in this run. Every channel change needs the playlist's login, and each read
     * through the Keystore is a round trip to the TV's secure hardware (slower still on a StrongBox chip); what is
     * on disk stays encrypted exactly as before, and nothing here outlives the process.
     */
    private val decrypted = java.util.concurrent.ConcurrentHashMap<String, String>()

    override suspend fun put(key: String, value: String) {
        val blob = Base64.encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        store.edit { it[stringPreferencesKey(key)] = blob }
        decrypted[key] = value
    }

    override suspend fun get(key: String): String? {
        decrypted[key]?.let { return it }
        val blob = store.data.first()[stringPreferencesKey(key)] ?: return null
        return runCatching { String(cipher.decrypt(Base64.decode(blob, Base64.NO_WRAP)), Charsets.UTF_8) }
            // A key invalidated by the OS (e.g. lock-screen reset on some OEMs) makes the secret
            // unrecoverable; surface "missing" so the UI asks the user to re-enter it.
            .getOrNull()?.also { decrypted[key] = it }
    }

    override suspend fun remove(key: String) {
        store.edit { it.remove(stringPreferencesKey(key)) }
        decrypted.remove(key)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SecretStoreModule {
    @Binds abstract fun bind(impl: DataStoreSecretStore): SecretStore
}
