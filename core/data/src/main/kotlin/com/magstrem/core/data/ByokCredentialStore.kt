package com.magstrem.core.data

import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.datastore.SecretStore
import com.magstrem.data.metadata.TmdbCredential
import com.magstrem.data.wetrakr.WeTrakrCredentials
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Where a viewer-supplied key stands. */
enum class KeyStatus(val label: String) {
    NOT_CONFIGURED("Not configured"),
    SAVED("Saved, not tested"),
    CONNECTED("Connected"),
    INVALID("Invalid key"),
}

/**
 * What the screens may know about the viewer's own keys: whether each is set, a masked preview (`••••a8f9`), and
 * the result of the last test. Never the keys themselves.
 */
data class ByokConfigState(
    val loaded: Boolean = false,
    val tmdbApiKeyMask: String? = null,
    val tmdbTokenMask: String? = null,
    val tmdbStatus: KeyStatus = KeyStatus.NOT_CONFIGURED,
    val tmdbMessage: String? = null,
    val omdbMask: String? = null,
    val youtubeMask: String? = null,
    val openSubtitlesMask: String? = null,
    /** Masked debrid keys by service (Real-Debrid, TorBox, Premiumize). */
    val debridMasks: Map<com.magstrem.core.data.debrid.DebridProvider, String> = emptyMap(),
    val weTrakrAppKeyMask: String? = null,
    /** A WeTrakr account is signed in on this TV (tokens from the device sign-in are stored). */
    val weTrakrSignedIn: Boolean = false,
    val weTrakrStatus: KeyStatus = KeyStatus.NOT_CONFIGURED,
    val weTrakrMessage: String? = null,
) {
    val isTmdbConfigured: Boolean get() = tmdbApiKeyMask != null || tmdbTokenMask != null
    val hasWeTrakrAppKey: Boolean get() = weTrakrAppKeyMask != null
    /** Scrobbling and sync can run: an app key and a signed-in account. */
    val isWeTrakrConfigured: Boolean get() = hasWeTrakrAppKey && weTrakrSignedIn
}

/**
 * The viewer's own ("bring your own key") credentials for TMDB, OMDb and WeTrakr, encrypted at rest by
 * [SecretStore] (AES-256-GCM with an Android Keystore key, or the software fallback on TVs whose Keystore fails;
 * see ResilientSecretCipher). None is built into the app.
 *
 * Values are decrypted once into memory so request interceptors can read them without blocking; [state] exposes
 * only masks and statuses, so screens and repositories react the moment a key is added, changed or cleared.
 */
@Singleton
class ByokCredentialStore @Inject constructor(
    private val secrets: SecretStore,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val values = HashMap<String, String>()
    private val lock = Mutex()
    private val ready = CompletableDeferred<Unit>()
    private val _state = MutableStateFlow(ByokConfigState())
    val state: StateFlow<ByokConfigState> = _state.asStateFlow()

    init {
        scope.launch(io) {
            lock.withLock {
                migrateLegacyTmdbKey()
                ALL.forEach { k -> secrets.get(k)?.let { values[k] = it } }
                publish()
            }
            ready.complete(Unit)
        }
    }

    /** Waits until the stored keys have been read (a few milliseconds after start). */
    suspend fun awaitLoaded() = ready.await()

    // ---------- Reads for requests (memory only, never blocking) ----------

    fun tmdbCredential(): TmdbCredential? = synchronized(values) { TmdbCredential(values[TMDB_KEY], values[TMDB_TOKEN]) }.takeIf { it.isUsable }
    fun omdbKey(): String? = synchronized(values) { values[OMDB_KEY] }
    /** The viewer's YouTube Data API key (sports highlights search); null when none was given. */
    fun youtubeKey(): String? = synchronized(values) { values[YOUTUBE_KEY] }
    /** The viewer's OpenSubtitles.com API consumer key (subtitle search and download); null when none was given. */
    fun openSubtitlesKey(): String? = synchronized(values) { values[OPENSUBTITLES_KEY] }
    /** The viewer's own key for a debrid service; null when none was given. */
    fun debridKey(p: com.magstrem.core.data.debrid.DebridProvider): String? = synchronized(values) { values[debridName(p)] }
    fun weTrakrCredentials(): WeTrakrCredentials? = synchronized(values) {
        values[WT_APP_KEY]?.let { WeTrakrCredentials(it, values[WT_ACCESS]) }
    }
    fun weTrakrRefreshToken(): String? = synchronized(values) { values[WT_REFRESH] }
    fun weTrakrAccessExpiresAt(): Long? = synchronized(values) { values[WT_EXPIRES]?.toLongOrNull() }

    // ---------- Writes ----------

    /** Sets TMDB credentials. null leaves one as it is, blank clears it. A change resets the status to "not tested". */
    suspend fun setTmdb(apiKey: String?, readToken: String?) = edit {
        put(TMDB_KEY, apiKey); put(TMDB_TOKEN, readToken)
        if (apiKey != null || readToken != null) { remove(TMDB_STATUS); remove(TMDB_MESSAGE) }
    }

    suspend fun clearTmdb() = edit { listOf(TMDB_KEY, TMDB_TOKEN, TMDB_STATUS, TMDB_MESSAGE).forEach { remove(it) } }
    suspend fun setTmdbStatus(status: KeyStatus, message: String?) = edit { put(TMDB_STATUS, status.name); put(TMDB_MESSAGE, message.orEmpty()) }
    suspend fun setOmdb(key: String?) = edit { put(OMDB_KEY, key) }
    suspend fun setYoutube(key: String?) = edit { put(YOUTUBE_KEY, key) }
    suspend fun setOpenSubtitles(key: String?) = edit { put(OPENSUBTITLES_KEY, key) }
    suspend fun setDebrid(p: com.magstrem.core.data.debrid.DebridProvider, key: String?) = edit { put(debridName(p), key) }

    /** A new WeTrakr app key signs out the account (tokens belong to the app that issued them). */
    suspend fun setWeTrakrAppKey(key: String) = edit {
        if (values[WT_APP_KEY] != key.trim()) listOf(WT_ACCESS, WT_REFRESH, WT_EXPIRES, WT_STATUS, WT_MESSAGE).forEach { remove(it) }
        put(WT_APP_KEY, key)
    }

    suspend fun setWeTrakrTokens(access: String, refresh: String, expiresAtMs: Long) = edit {
        put(WT_ACCESS, access); put(WT_REFRESH, refresh); put(WT_EXPIRES, expiresAtMs.toString())
    }

    suspend fun clearWeTrakrTokens() = edit { listOf(WT_ACCESS, WT_REFRESH, WT_EXPIRES).forEach { remove(it) } }
    suspend fun clearWeTrakr() = edit { listOf(WT_APP_KEY, WT_ACCESS, WT_REFRESH, WT_EXPIRES, WT_STATUS, WT_MESSAGE).forEach { remove(it) } }
    suspend fun setWeTrakrStatus(status: KeyStatus, message: String?) = edit { put(WT_STATUS, status.name); put(WT_MESSAGE, message.orEmpty()) }

    // ---------- Plumbing ----------

    private inner class Editor {
        suspend fun put(key: String, value: String?) {
            val v = value?.trim() ?: return
            if (v.isEmpty()) remove(key) else { secrets.put(key, v); synchronized(values) { values[key] = v } }
        }
        suspend fun remove(key: String) { secrets.remove(key); synchronized(values) { values.remove(key) } }
    }

    private suspend fun edit(block: suspend Editor.() -> Unit) = withContext(io) {
        ready.await()
        lock.withLock {
            Editor().block()
            publish()
        }
    }

    private fun publish() = synchronized(values) {
        fun status(k: String, configured: Boolean) = if (!configured) KeyStatus.NOT_CONFIGURED
            else values[k]?.let { s -> KeyStatus.entries.firstOrNull { it.name == s } } ?: KeyStatus.SAVED
        val tmdb = values[TMDB_KEY] != null || values[TMDB_TOKEN] != null
        val wt = values[WT_APP_KEY] != null
        _state.value = ByokConfigState(
            loaded = true,
            tmdbApiKeyMask = values[TMDB_KEY]?.let(::mask), tmdbTokenMask = values[TMDB_TOKEN]?.let(::mask),
            tmdbStatus = status(TMDB_STATUS, tmdb), tmdbMessage = values[TMDB_MESSAGE]?.takeIf { tmdb && it.isNotEmpty() },
            omdbMask = values[OMDB_KEY]?.let(::mask),
            youtubeMask = values[YOUTUBE_KEY]?.let(::mask),
            openSubtitlesMask = values[OPENSUBTITLES_KEY]?.let(::mask),
            debridMasks = com.magstrem.core.data.debrid.DebridProvider.entries.mapNotNull { p -> values[debridName(p)]?.let { p to mask(it) } }.toMap(),
            weTrakrAppKeyMask = values[WT_APP_KEY]?.let(::mask), weTrakrSignedIn = values[WT_REFRESH] != null,
            weTrakrStatus = status(WT_STATUS, wt), weTrakrMessage = values[WT_MESSAGE]?.takeIf { wt && it.isNotEmpty() },
        )
    }

    /** Before 0.29 the TMDB key or token was one value; it moves to the field matching its shape. */
    private suspend fun migrateLegacyTmdbKey() {
        val legacy = secrets.get(LEGACY_TMDB) ?: return
        val target = if (TmdbCredential.looksLikeReadToken(legacy)) TMDB_TOKEN else TMDB_KEY
        if (secrets.get(target) == null) secrets.put(target, legacy)
        secrets.remove(LEGACY_TMDB)
    }

    companion object {
        /** `••••` and the last four characters. */
        fun mask(value: String): String = "••••" + value.takeLast(4)

        private const val LEGACY_TMDB = "metadata:tmdb"
        private const val TMDB_KEY = "byok:tmdb:apiKey"
        private const val TMDB_TOKEN = "byok:tmdb:readToken"
        private const val TMDB_STATUS = "byok:tmdb:status"
        private const val TMDB_MESSAGE = "byok:tmdb:message"
        /** Same name as before 0.29, so existing OMDb keys stay. */
        private const val OMDB_KEY = "metadata:omdb"
        private const val YOUTUBE_KEY = "highlights:youtube"
        private const val OPENSUBTITLES_KEY = "byok:opensubtitles:apiKey"
        private fun debridName(p: com.magstrem.core.data.debrid.DebridProvider) = "byok:debrid:${p.name.lowercase()}"
        private const val WT_APP_KEY = "byok:wetrakr:appKey"
        private const val WT_ACCESS = "byok:wetrakr:access"
        private const val WT_REFRESH = "byok:wetrakr:refresh"
        private const val WT_EXPIRES = "byok:wetrakr:expiresAt"
        private const val WT_STATUS = "byok:wetrakr:status"
        private const val WT_MESSAGE = "byok:wetrakr:message"
        private val ALL = com.magstrem.core.data.debrid.DebridProvider.entries.map { debridName(it) } + listOf(TMDB_KEY, TMDB_TOKEN, TMDB_STATUS, TMDB_MESSAGE, OMDB_KEY, YOUTUBE_KEY, OPENSUBTITLES_KEY, WT_APP_KEY, WT_ACCESS, WT_REFRESH, WT_EXPIRES, WT_STATUS, WT_MESSAGE)
    }
}
