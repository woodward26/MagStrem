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
    /** A newer release: its version and the page to download it from (shown as a QR code for a phone). */
    data class Available(val version: String, val pageUrl: String) : UpdateStatus
    data class Current(val version: String) : UpdateStatus
    /** No release feed answered (no network, or the project publishes no public releases): said plainly, never guessed. */
    data class Unknown(val reason: String) : UpdateStatus
}

/**
 * Checks the project's public release feed for a newer version. One unauthenticated GET, no identifiers sent; the
 * app never downloads or installs anything itself (no install permission): a newer version is shown with its page,
 * as a QR code to open on a phone.
 */
@Singleton
class UpdateChecker @Inject constructor(
    private val http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val _status = MutableStateFlow<UpdateStatus?>(null)
    val status: StateFlow<UpdateStatus?> = _status.asStateFlow()

    suspend fun check(installed: String, feedUrl: String = RELEASES_API): UpdateStatus = withContext(io) {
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
        private val json = Json { ignoreUnknownKeys = true }

        /** A GitHub "latest release" answer against the installed version. */
        fun parse(body: String, installed: String): UpdateStatus? {
            val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            val page = o["html_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: return null
            val version = tag.removePrefix("v").removePrefix("V")
            return if (isNewer(version, installed)) UpdateStatus.Available(version, page) else UpdateStatus.Current(installed)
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
