package com.magstrem.core.data.wetrakr

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.KeyStatus
import com.magstrem.core.data.media.KeyTestResult
import com.magstrem.core.database.WeTrakrDao
import com.magstrem.core.database.WeTrakrScrobbleEntity
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.data.wetrakr.DeviceCode
import com.magstrem.data.wetrakr.DevicePoll
import com.magstrem.data.wetrakr.ScrobbleAction
import com.magstrem.data.wetrakr.ScrobbleMedia
import com.magstrem.data.wetrakr.ScrobbleOutcome
import com.magstrem.data.wetrakr.WeTrakrClient
import com.magstrem.data.wetrakr.WeTrakrCredentials
import com.magstrem.data.wetrakr.WeTrakrException
import com.magstrem.data.wetrakr.WeTrakrIds
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Where the WeTrakr API is (tests point it at a local server). */
data class WeTrakrEndpoints(val base: HttpUrl = WeTrakrClient.DEFAULT_BASE)

/** One step of the TV sign-in. */
sealed interface SignInStep {
    data object Waiting : SignInStep
    /** Polled too fast: wait longer between polls. */
    data object SlowDown : SignInStep
    data object SignedIn : SignInStep
    data object Expired : SignInStep
    data object Denied : SignInStep
    data class Failed(val message: String) : SignInStep
}

/** What a queue flush did (see [WeTrakrRepository.flush]). */
enum class FlushResult { DONE, RETRY_LATER, PAUSED }

/**
 * WeTrakr with the viewer's own app key ("bring your own key": the viewer registers their own WeTrakr app and
 * enters its app key; none ships with MagStrem) and their account, signed in on the TV with WeTrakr's device
 * flow. Tokens live in [ByokCredentialStore]; the access token is renewed before it runs out.
 *
 * Scrobbles are queued in the database first and sent by [WeTrakrScrobbleWorker] when there is a network: offline
 * viewing is reported later, in order. Without an app key and a signed-in account the queue waits (nothing is sent)
 * and resumes on its own once both are there.
 */
@Singleton
class WeTrakrRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    http: OkHttpClient,
    private val vault: ByokCredentialStore,
    private val dao: WeTrakrDao,
    endpoints: WeTrakrEndpoints,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val http = http
    private val base = endpoints.base
    private val userAgent: String = run {
        val v = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev"
        "MagStremAI/$v (Android TV)"
    }
    val appVersion: String get() = userAgent.substringAfter('/').substringBefore(' ')
    private val client = WeTrakrClient(http, vault::weTrakrCredentials, userAgent, base)
    private val flushLock = Mutex()
    private val refreshLock = Mutex()

    /** Events waiting to be sent. */
    val queued: Flow<Int> = dao.observeCount()

    /** Events reach the database one at a time, in the order they happened (a start is never stored after its stop). */
    private val outbox = kotlinx.coroutines.channels.Channel<WeTrakrScrobbleEntity>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    init {
        scope.launch(io) { for (e in outbox) store(e) }
        // The queue resumes by itself when the viewer finishes setting WeTrakr up.
        scope.launch {
            vault.state.map { it.isWeTrakrConfigured }.distinctUntilChanged().collect { ready -> if (ready) scheduleFlush() }
        }
    }

    // ---------- Keys and sign-in ----------

    /**
     * Checks an app key ([appKey], or the saved one when null) with a public WeTrakr read. A new key is saved only
     * when WeTrakr accepts it; changing the key signs the account out (its tokens belong to the old app). With a
     * signed-in account, the account is checked too.
     */
    suspend fun testAppKey(appKey: String? = null): KeyTestResult = withContext(io) {
        vault.awaitLoaded()
        val key = appKey?.trim()?.takeIf { it.isNotEmpty() } ?: vault.weTrakrCredentials()?.appKey
            ?: return@withContext KeyTestResult(false, "Enter your WeTrakr app key first")
        val probe = WeTrakrClient(http, { WeTrakrCredentials(key, null) }, userAgent, base)
        val result = try {
            probe.validateAppKey()
            KeyTestResult(true, "WeTrakr accepted the app key")
        } catch (e: WeTrakrException) {
            when (e.kind) {
                WeTrakrException.Kind.BAD_APP_KEY, WeTrakrException.Kind.FORBIDDEN -> KeyTestResult(false, "WeTrakr does not know this app key", invalid = true)
                else -> KeyTestResult(false, "Could not check with WeTrakr: ${e.message}")
            }
        }
        val saving = appKey != null
        if (saving && result.ok) vault.setWeTrakrAppKey(key)
        if (result.ok || (result.invalid && !saving)) vault.setWeTrakrStatus(if (result.ok) KeyStatus.CONNECTED else KeyStatus.INVALID, result.message)
        if (!result.ok || !vault.state.value.weTrakrSignedIn) return@withContext result
        // The account too.
        try {
            freshToken()
            client.validateAccount()
            KeyTestResult(true, "WeTrakr accepted the app key and the signed-in account")
        } catch (e: WeTrakrException) {
            if (e.kind == WeTrakrException.Kind.SIGNED_OUT) signedOutByWeTrakr()
            KeyTestResult(false, if (e.kind == WeTrakrException.Kind.SIGNED_OUT) "The app key works, but the account must sign in again" else "Could not check the account: ${e.message}")
        }
    }

    /** Starts the device sign-in: the code to show (and the QR link to the activation page). */
    suspend fun startSignIn(): DeviceCode = withContext(io) { client.deviceCode() }

    /** One poll of the sign-in; store the tokens when the viewer approved. Call every [DeviceCode.intervalSec]. */
    suspend fun pollSignIn(code: DeviceCode): SignInStep = withContext(io) {
        try {
            when (val r = client.pollDevice(code.deviceCode)) {
                is DevicePoll.Granted -> {
                    vault.setWeTrakrTokens(r.tokens.accessToken, r.tokens.refreshToken, System.currentTimeMillis() + r.tokens.expiresInSec * 1000)
                    vault.setWeTrakrStatus(KeyStatus.CONNECTED, "Signed in")
                    SignInStep.SignedIn
                }
                DevicePoll.Pending -> SignInStep.Waiting
                DevicePoll.SlowDown -> SignInStep.SlowDown
                DevicePoll.Expired, DevicePoll.Invalid, DevicePoll.AlreadyUsed -> SignInStep.Expired
                DevicePoll.Denied -> SignInStep.Denied
            }
        } catch (e: WeTrakrException) {
            if (e.transient) SignInStep.Waiting else SignInStep.Failed(e.message ?: "WeTrakr refused the sign-in")
        }
    }

    /** Signs the account out on WeTrakr (best effort) and forgets its tokens; the app key stays. */
    suspend fun signOut() = withContext(io) {
        vault.weTrakrRefreshToken()?.let { r -> runCatching { freshToken(); client.logout(r) } }
        vault.clearWeTrakrTokens()
    }

    /** Signs out, forgets the app key and drops events waiting to be sent. */
    suspend fun clearAll() = withContext(io) {
        signOut()
        vault.clearWeTrakr()
        dao.clear()
    }

    /** Renews the access token when it has less than a day left. False when the account must sign in again. */
    private suspend fun freshToken(): Boolean = refreshLock.withLock {
        val refresh = vault.weTrakrRefreshToken() ?: return false
        val expires = vault.weTrakrAccessExpiresAt() ?: 0
        if (expires - System.currentTimeMillis() > DAY_MS) return true
        return try {
            val t = client.refresh(refresh)
            vault.setWeTrakrTokens(t.accessToken, t.refreshToken, System.currentTimeMillis() + t.expiresInSec * 1000)
            true
        } catch (e: WeTrakrException) {
            if (e.kind == WeTrakrException.Kind.SIGNED_OUT) { signedOutByWeTrakr(); false } else !e.transient
        }
    }

    private suspend fun signedOutByWeTrakr() {
        vault.clearWeTrakrTokens()
        vault.setWeTrakrStatus(KeyStatus.INVALID, "WeTrakr ended the sign-in; sign in again")
    }

    // ---------- Scrobbling ----------

    /**
     * A scrobble session for [item] (films and episodes with something WeTrakr can match: ids, or a title), or null.
     * [show] is the series an episode belongs to, for its ids. Events go to the queue; nothing blocks the player.
     */
    fun session(item: MediaItem, show: MediaItem?): ScrobbleSession? {
        val media = mediaFor(item, show) ?: return null
        return ScrobbleSession(media)
    }

    inner class ScrobbleSession internal constructor(private val media: ScrobbleMedia) {
        private val tracker = ScrobbleTracker()
        fun tick(isPlaying: Boolean, positionMs: Long, durationMs: Long?, nowMs: Long = android.os.SystemClock.elapsedRealtime()) =
            tracker.tick(nowMs, isPlaying, positionMs, durationMs).forEach { enqueue(it.action, media, it.progress) }
        fun stop(positionMs: Long?, durationMs: Long?) { tracker.stop(positionMs, durationMs)?.let { enqueue(it.action, media, it.progress) } }
    }

    private fun enqueue(action: ScrobbleAction, media: ScrobbleMedia, progress: Double) {
        outbox.trySend(WeTrakrScrobbleEntity(action = action.path, media = encode(media), progress = progress, createdAt = System.currentTimeMillis()))
    }

    private suspend fun store(e: WeTrakrScrobbleEntity) {
        runCatching {
            dao.insert(e)
            dao.trim(before = System.currentTimeMillis() - KEEP_MS, keep = MAX_QUEUE)
        }
        if (vault.state.value.isWeTrakrConfigured) scheduleFlush()
    }

    /** Sends queued events, oldest first. Called by [WeTrakrScrobbleWorker]. */
    suspend fun flush(): FlushResult = withContext(io) {
        flushLock.withLock {
            vault.awaitLoaded()
            if (!vault.state.value.isWeTrakrConfigured) return@withLock FlushResult.PAUSED
            if (!freshToken()) return@withLock FlushResult.PAUSED
            compact()
            var result: FlushResult? = null
            while (result == null) {
                val batch = dao.oldest(50)
                if (batch.isEmpty()) { result = FlushResult.DONE; break }
                for (e in batch) {
                    result = send(e)
                    if (result != null) break
                }
            }
            result ?: FlushResult.DONE
        }
    }

    /** Before a backlog is sent: drop what [ScrobbleQueue] calls redundant (in-between pauses and resumes, exact repeats). */
    private suspend fun compact() {
        val waiting = dao.oldest(MAX_QUEUE)
        if (waiting.size < 2) return
        val drop = ScrobbleQueue.redundant(waiting.map { ScrobbleQueue.Entry(it.id, it.action, it.media, it.progress) })
        if (drop.isNotEmpty()) dao.deleteAll(drop.toList())
    }

    /** Sends one queued event; null to carry on with the next, or why the flush stops here. */
    private suspend fun send(e: WeTrakrScrobbleEntity): FlushResult? {
        val media = decode(e.media)
        val action = ScrobbleAction.entries.firstOrNull { it.path == e.action }
        if (media == null || action == null) { dao.delete(e.id); return null }
        return try {
            val outcome = client.scrobble(action, media, e.progress, WeTrakrClient.MIN_PROGRESS, appVersion)
            if (outcome == ScrobbleOutcome.NotFound) Log.i(TAG, "scrobble: title not matched on WeTrakr")
            dao.delete(e.id)
            null
        } catch (we: WeTrakrException) {
            when {
                we.transient -> { dao.bumpAttempts(e.id); FlushResult.RETRY_LATER }
                we.kind == WeTrakrException.Kind.SIGNED_OUT -> { signedOutByWeTrakr(); FlushResult.PAUSED }
                we.kind == WeTrakrException.Kind.BAD_APP_KEY || we.kind == WeTrakrException.Kind.NOT_CONFIGURED -> {
                    vault.setWeTrakrStatus(KeyStatus.INVALID, "WeTrakr refused the app key")
                    FlushResult.PAUSED
                }
                // WeTrakr will never take this one (malformed): drop it rather than block the queue.
                else -> { dao.delete(e.id); null }
            }
        }
    }

    fun scheduleFlush() {
        val request = OneTimeWorkRequestBuilder<WeTrakrScrobbleWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        runCatching { WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request) }
    }

    // ---------- Titles ----------

    private fun mediaFor(item: MediaItem, show: MediaItem?): ScrobbleMedia? = when (item.type) {
        MediaType.MOVIE -> {
            val ids = WeTrakrIds(item.tmdbId, item.imdbId?.takeIf { it.startsWith("tt") })
            if (ids.isEmpty && item.title.isBlank()) null else ScrobbleMedia.Movie(item.title, item.year, ids)
        }
        MediaType.EPISODE -> {
            val season = item.seasonNumber
            val number = item.episodeNumber
            val showTitle = show?.title ?: item.seriesTitle
            if (season == null || number == null || showTitle.isNullOrBlank()) null
            else ScrobbleMedia.Episode(showTitle, show?.year, WeTrakrIds(show?.tmdbId, show?.imdbId?.takeIf { it.startsWith("tt") }), season, number)
        }
        else -> null // live TV, catch-up, recordings, home videos: nothing WeTrakr tracks
    }

    private fun encode(m: ScrobbleMedia): String = when (m) {
        is ScrobbleMedia.Movie -> buildJsonObject { put("k", "movie"); put("t", m.title); m.year?.let { put("y", it) }; ids(m.ids) }
        is ScrobbleMedia.Episode -> buildJsonObject { put("k", "episode"); put("t", m.showTitle); m.showYear?.let { put("y", it) }; ids(m.showIds); put("s", m.season); put("n", m.number) }
    }.toString()

    private fun kotlinx.serialization.json.JsonObjectBuilder.ids(ids: WeTrakrIds) {
        ids.tmdb?.let { put("tmdb", it) }; ids.imdb?.let { put("imdb", it) }; ids.tvdb?.let { put("tvdb", it) }
    }

    private fun decode(raw: String): ScrobbleMedia? = runCatching {
        val o = json.parseToJsonElement(raw) as JsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val ids = WeTrakrIds(s("tmdb")?.toLongOrNull(), s("imdb"), s("tvdb")?.toLongOrNull())
        when (s("k")) {
            "movie" -> ScrobbleMedia.Movie(s("t").orEmpty(), s("y")?.toIntOrNull(), ids)
            "episode" -> ScrobbleMedia.Episode(s("t").orEmpty(), s("y")?.toIntOrNull(), ids, s("s")!!.toInt(), s("n")!!.toInt())
            else -> null
        }
    }.getOrNull()

    private companion object {
        const val TAG = "MagWeTrakr"
        const val WORK = "wetrakr-scrobble"
        const val DAY_MS = 86_400_000L
        const val KEEP_MS = 7 * DAY_MS
        const val MAX_QUEUE = 200
        val json = Json { ignoreUnknownKeys = true }
    }
}
