package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/** What the update check found. */
sealed interface UpdateStatus {
    data object Checking : UpdateStatus
    /**
     * A newer release: its version and its page (shown as a QR code for a phone). [apkUrl] and [sumsUrl]: the release's
     * app file and its checksum list, when it publishes them, for installing from the TV itself ([AppUpdater]).
     */
    data class Available(
        val version: String,
        val pageUrl: String,
        val apkUrl: String? = null,
        val apkName: String? = null,
        val apkBytes: Long = 0,
        val sumsUrl: String? = null,
    ) : UpdateStatus {
        val installable: Boolean get() = apkUrl != null && apkName != null && sumsUrl != null
    }
    data class Current(val version: String) : UpdateStatus
    /** No release feed answered (no network, or the project publishes no public releases): said plainly, never guessed. */
    data class Unknown(val reason: String) : UpdateStatus
}

/**
 * Checks the project's public release feed for a newer version. One unauthenticated GET, no identifiers sent. A newer
 * version is shown with its page (a QR code to open on a phone) and can be installed from the TV ([AppUpdater]), which
 * takes the app file only from this project's own release downloads.
 */
@Singleton
class UpdateChecker @Inject constructor(
    private val http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val _status = MutableStateFlow<UpdateStatus?>(null)
    val status: StateFlow<UpdateStatus?> = _status.asStateFlow()
    @Volatile private var checkedAt = 0L

    /**
     * Checks again when the last answer is older than [maxAgeMs] (a TV app can stay open for days). Before the first
     * check (made once, well after launch) it does nothing.
     */
    suspend fun checkIfStale(installed: String, maxAgeMs: Long = RECHECK_MS): UpdateStatus? =
        if (checkedAt > 0 && System.currentTimeMillis() - checkedAt >= maxAgeMs && _status.value != UpdateStatus.Checking) check(installed) else _status.value

    /** For screen tests: what a check would have found (the tests never reach the network). */
    @androidx.annotation.VisibleForTesting
    fun showForTest(status: UpdateStatus?) { _status.value = status }

    suspend fun check(installed: String, feedUrl: String = RELEASES_API): UpdateStatus = withContext(io) {
        checkedAt = System.currentTimeMillis()
        _status.value = UpdateStatus.Checking
        val result = runCatching {
            http.newCall(Request.Builder().url(feedUrl).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
                when {
                    r.code == 404 -> UpdateStatus.Unknown("No public release feed (the project has not published releases publicly)")
                    !r.isSuccessful -> UpdateStatus.Unknown("The release feed answered HTTP ${r.code}")
                    else -> parse(r.body.string(), installed) ?: UpdateStatus.Unknown("The release feed's answer was not understood")
                }
            }
        }.getOrElse { UpdateStatus.Unknown("Could not reach the release feed") }
        _status.value = result
        result
    }

    companion object {
        const val RELEASES_API = "https://api.github.com/repos/woodward26/MagStrem/releases/latest"
        /** Where this project's release files are served from; app files from anywhere else are never used. */
        const val DOWNLOAD_PREFIX = "https://github.com/woodward26/MagStrem/releases/download/"
        const val RECHECK_MS = 12 * 3_600_000L
        private val json = Json { ignoreUnknownKeys = true }

        /** A GitHub "latest release" answer against the installed version. */
        fun parse(body: String, installed: String): UpdateStatus? {
            val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            val page = o["html_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: return null
            val version = tag.removePrefix("v").removePrefix("V")
            if (!isNewer(version, installed)) return UpdateStatus.Current(installed)
            // The signed app file (never the debug build) and the checksum list, from this project's downloads only.
            val assets = (o["assets"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { a ->
                val obj = a as? JsonObject ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val url = obj["browser_download_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith(DOWNLOAD_PREFIX) } ?: return@mapNotNull null
                Triple(name, url, obj["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L)
            }
            val apk = assets.firstOrNull { (name) -> name.endsWith(".apk") && !name.contains("debug", ignoreCase = true) }
            val sums = assets.firstOrNull { (name) -> name == "SHA256SUMS" }
            return UpdateStatus.Available(version, page, apk?.second, apk?.first, apk?.third ?: 0, sums?.second)
        }

        /** Dotted numeric versions, compared part by part ("0.46.0" > "0.45.10" is false; suffixes after "-" are ignored). */
        fun isNewer(candidate: String, installed: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate); val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
