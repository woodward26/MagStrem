package com.magstrem.core.data.artwork

import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.PosterRef
import com.magstrem.core.model.SpatialPostersPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** The SpatialPosters choices with the server address already checked; [base] is null until one is usable. */
data class SpatialPostersConfig(val prefs: SpatialPostersPrefs = SpatialPostersPrefs(), val base: HttpUrl? = null) {
    /** Posters are asked from the server only when the switch is on and the address is usable. */
    val active: Boolean get() = prefs.enabled && base != null

    companion object {
        fun of(prefs: SpatialPostersPrefs) = SpatialPostersConfig(prefs, SpatialPostersUrlBuilder.normalizeBase(prefs.baseUrl))
    }
}

/** What is known about the server right now (from real poster requests and from the connection test). */
enum class SpatialHealth { UNKNOWN, REACHABLE, UNREACHABLE }

data class SpatialStatus(val health: SpatialHealth = SpatialHealth.UNKNOWN, val message: String? = null)

/** Why a poster request to the server did not give an image. */
enum class SpatialFailure {
    /** No answer in time, no connection, or the server itself is failing or busy: stop asking it for a while. */
    SERVER,
    /** The server answered, but has no poster for this title: only this title falls back. */
    TITLE,
}

data class SpatialTestResult(val ok: Boolean, val message: String)

/**
 * Stops asking a server that is not answering: after a failure nothing is sent for a while (30 s, doubling up to
 * 10 minutes while it keeps failing), then a single request is let through to see whether it is back. Without
 * this every poster on screen would wait out the timeout before showing its ordinary artwork.
 */
class SpatialBreaker(private val now: () -> Long = System::currentTimeMillis) {
    private var failures = 0
    private var blockedUntil = 0L
    private var probing = false

    /** True when a request may go to the server now. After a pause only one caller at a time gets a yes. */
    @Synchronized fun tryAcquire(): Boolean {
        if (failures == 0) return true
        if (now() < blockedUntil || probing) return false
        probing = true
        return true
    }

    @Synchronized fun success() { failures = 0; blockedUntil = 0; probing = false }

    @Synchronized fun failure() {
        failures = (failures + 1).coerceAtMost(8)
        blockedUntil = now() + (BASE_PAUSE_MS shl (failures - 1).coerceAtMost(5)).coerceAtMost(MAX_PAUSE_MS)
        probing = false
    }

    /** A request that ended without telling anything about the server (cancelled, or a title it does not have). */
    @Synchronized fun release() { probing = false }

    @get:Synchronized val isOpen: Boolean get() = failures > 0

    private companion object {
        const val BASE_PAUSE_MS = 30_000L
        const val MAX_PAUSE_MS = 600_000L
    }
}

/**
 * SpatialPosters for the rest of the app: the current [config], where a title's poster lives on the server
 * ([posterUrl]), what happened to requests ([loaded], [failed]) and the connection test for Settings. Nothing here
 * ever blocks artwork: when the feature is off, not set up, or the server is paused by the [SpatialBreaker],
 * [posterUrl] is null and the caller shows the title's own artwork.
 */
@Singleton
class SpatialPosters @Inject constructor(
    private val settings: SettingsRepository,
    private val http: OkHttpClient,
    private val vault: ByokCredentialStore,
    @ApplicationScope scope: CoroutineScope,
) {
    val config: StateFlow<SpatialPostersConfig> = settings.settings.map { it.spatialPosters }.distinctUntilChanged()
        .map { SpatialPostersConfig.of(it) }
        .stateIn(scope, SharingStarted.Eagerly, SpatialPostersConfig())

    private val _status = MutableStateFlow(SpatialStatus())
    val status: StateFlow<SpatialStatus> = _status.asStateFlow()

    private val breaker = SpatialBreaker()

    /** The address to load [ref]'s poster from, or null when the title's own artwork should be used. */
    fun posterUrl(ref: PosterRef): String? {
        val c = config.value
        val base = c.base?.takeIf { c.active } ?: return null
        val url = SpatialPostersUrlBuilder.poster(base, ref, c.prefs, Locale.getDefault().language, Locale.getDefault().country) ?: return null
        return if (breaker.tryAcquire()) url.toString() else null
    }

    /** A known film's poster (TMDB 550) with the current choices, for the sample in Settings; null without a server. */
    fun samplePosterUrl(): String? {
        val c = config.value
        val base = c.base ?: return null
        return SpatialPostersUrlBuilder.poster(base, PosterRef(tv = false, tmdbId = 550), c.prefs, Locale.getDefault().language, Locale.getDefault().country)?.toString()
    }

    fun loaded() {
        breaker.success()
        if (_status.value.health != SpatialHealth.REACHABLE) _status.value = SpatialStatus(SpatialHealth.REACHABLE, "Posters are coming from your server")
    }

    fun failed(kind: SpatialFailure?) {
        when (kind) {
            SpatialFailure.SERVER -> {
                breaker.failure()
                _status.value = SpatialStatus(SpatialHealth.UNREACHABLE, "No answer from your server: showing ordinary artwork and trying again later")
            }
            SpatialFailure.TITLE, null -> breaker.release()
        }
    }

    /** The TMDB key to send to [url], when the viewer agreed to that and [url] is their server over a safe link. */
    fun tmdbKeyFor(url: HttpUrl): String? {
        val c = config.value
        val base = c.base?.takeIf { c.active && c.prefs.shareTmdbKey } ?: return null
        if (url.host != base.host || url.port != base.port || url.scheme != base.scheme) return null
        if (!url.isHttps && !SpatialKeyInterceptor.isPrivateHost(url.host)) return null
        return vault.tmdbCredential()?.apiKey?.takeIf { it.isNotBlank() }
    }

    suspend fun save(prefs: SpatialPostersPrefs) {
        settings.setSpatialPosters(prefs)
        breaker.success()
        _status.value = SpatialStatus()
    }

    /**
     * Checks [prefs]' server for real: its status page must answer, then it must render one known poster (TMDB
     * film 550) with these choices. The test waits longer than everyday loading does (a server waking from sleep
     * can take seconds), and says which of the two steps failed.
     */
    suspend fun test(prefs: SpatialPostersPrefs): SpatialTestResult = withContext(Dispatchers.IO) {
        val base = SpatialPostersUrlBuilder.normalizeBase(prefs.baseUrl)
            ?: return@withContext SpatialTestResult(false, "That is not a web address. Example: https://posters.example.com")
        // Redirects are not followed: a finished poster may live on an image host, and the key must never travel there.
        val client = http.newBuilder().callTimeout(TEST_TIMEOUT_S, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
        val key = vault.tmdbCredential()?.apiKey?.takeIf { prefs.shareTmdbKey && it.isNotBlank() && (base.isHttps || SpatialKeyInterceptor.isPrivateHost(base.host)) }
        fun Request.Builder.withKey() = apply { if (key != null) header(SpatialKeyInterceptor.HEADER, key) }
        val result = try {
            val reachable = client.newCall(Request.Builder().url(SpatialPostersUrlBuilder.health(base)).build()).execute().use { r ->
                // 503 is the server's own "degraded" answer: it is there, which is all this step asks.
                (r.isSuccessful || r.code == 503) && r.peekBody(4096).string().contains("\"status\"")
            }
            if (!reachable) return@withContext done(false, "${base.host} answers, but not like a SpatialPosters server. Check the address.")
            val poster = SpatialPostersUrlBuilder.poster(base, PosterRef(tv = false, tmdbId = 550), prefs, Locale.getDefault().language, Locale.getDefault().country)!!
            val started = System.nanoTime()
            client.newCall(Request.Builder().url(poster).withKey().build()).execute().use { r ->
                val ms = (System.nanoTime() - started) / 1_000_000
                val image = r.header("Content-Type").orEmpty().startsWith("image/")
                when {
                    (r.isSuccessful && image) || r.isRedirect -> SpatialTestResult(true, "Connected: a poster was rendered in $ms ms")
                    r.code == 429 -> SpatialTestResult(false, "The server is there but says it is too busy right now (429). Try again in a minute.")
                    else -> SpatialTestResult(
                        false,
                        "The server is there but could not render a poster (${r.code}). It most likely has no TMDB key: " +
                            if (prefs.shareTmdbKey) "check your TMDB key under API keys." else "set one on the server, or switch on \"Send my TMDB key\".",
                    )
                }
            }
        } catch (e: IOException) {
            SpatialTestResult(false, "No answer from ${base.host} (${e.javaClass.simpleName.removeSuffix("Exception")}). Check the address and that the server is running.")
        }
        done(result.ok, result.message)
    }

    private fun done(ok: Boolean, message: String): SpatialTestResult {
        if (ok) breaker.success()
        _status.value = SpatialStatus(if (ok) SpatialHealth.REACHABLE else SpatialHealth.UNREACHABLE, message)
        return SpatialTestResult(ok, message)
    }

    private companion object {
        const val TEST_TIMEOUT_S = 15L
    }
}

/**
 * Adds the viewer's TMDB key (`x-api-key`) to poster requests, only when they switched that on and only on the hop
 * that actually goes to their own server: it runs per network hop, so a redirect to an image host never carries
 * the key. Over plain http the key is sent only inside the home network.
 */
class SpatialKeyInterceptor(private val posters: SpatialPosters) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val key = posters.tmdbKeyFor(request.url) ?: return chain.proceed(request)
        if (!request.url.encodedPath.contains("/api/poster/")) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(HEADER, key).build())
    }

    companion object {
        const val HEADER = "x-api-key"

        /** Home-network names and addresses: localhost, *.local / *.lan / *.home.arpa, single-label names, RFC 1918 and link-local IPv4. */
        fun isPrivateHost(host: String): Boolean {
            val h = host.lowercase()
            if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
            val parts = h.split('.')
            val octets = parts.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
            if (parts.size == 4 && octets.size == 4) {
                return octets[0] == 10 || octets[0] == 127 || (octets[0] == 192 && octets[1] == 168) ||
                    (octets[0] == 172 && octets[1] in 16..31) || (octets[0] == 169 && octets[1] == 254)
            }
            return !h.contains('.') && !h.contains(':')
        }
    }
}
