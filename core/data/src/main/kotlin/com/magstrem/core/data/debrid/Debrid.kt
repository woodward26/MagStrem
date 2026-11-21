package com.magstrem.core.data.debrid

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/** The debrid services the app can use with the viewer's own account key. */
enum class DebridProvider(val label: String) {
    REAL_DEBRID("Real-Debrid"),
    TORBOX("TorBox"),
    PREMIUMIZE("Premiumize"),
}

/** A file inside a torrent, as a debrid service lists it. */
data class DebridFile(val id: String, val name: String, val bytes: Long, val link: String? = null)

/** Why a debrid stream could not play; [message] is for the viewer (never contains the key, hash or links). */
class DebridException(message: String) : Exception(message)

/** Pure rules shared by the clients (unit-tested). */
object Debrid {
    private val json = Json { ignoreUnknownKeys = true }
    private val VIDEO = Regex("""\.(mkv|mp4|m4v|avi|mov|ts|m2ts|webm|wmv|mpg|mpeg)$""", RegexOption.IGNORE_CASE)

    /** A 40-character hex (or 32-character base32) BitTorrent info hash, lower-cased; null for anything else. */
    fun normalizeHash(raw: String?): String? {
        val h = raw?.trim() ?: return null
        return when {
            h.length == 40 && h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } -> h.lowercase()
            h.length == 32 && h.all { it.isLetter() || it in '2'..'7' } -> h.lowercase()
            else -> null
        }
    }

    fun magnet(hash: String): String = "magnet:?xt=urn:btih:$hash"

    fun isVideo(name: String): Boolean = VIDEO.containsMatchIn(name.substringAfterLast('/'))

    /**
     * Which file of the torrent the add-on meant: the one with the add-on's file name, else the [fileIdx]-th file
     * (Stremio counts from 0 in the torrent's own order), else the largest video file.
     */
    fun pick(files: List<DebridFile>, fileIdx: Int?, fileName: String?): DebridFile? {
        if (files.isEmpty()) return null
        fileName?.takeIf { it.isNotBlank() }?.let { n ->
            files.firstOrNull { it.name.substringAfterLast('/').equals(n, ignoreCase = true) }?.let { return it }
        }
        fileIdx?.let { i -> files.getOrNull(i)?.takeIf { isVideo(it.name) }?.let { return it } }
        return files.filter { isVideo(it.name) }.maxByOrNull { it.bytes } ?: files.maxByOrNull { it.bytes }
    }

    internal fun obj(body: String): JsonObject? = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    internal fun arr(body: String): JsonArray? = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull()
    internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull
    internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
    internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
}

/** One provider's API. Every call runs on the caller's (IO) thread. */
interface DebridClient {
    val provider: DebridProvider
    /** Which of [hashes] the service already has (plays at once); null when the service cannot tell. */
    fun cached(hashes: List<String>): Map<String, Boolean>?
    /** A direct, playable link for the chosen file of [hash], adding the torrent to the viewer's account if needed. */
    suspend fun resolve(hash: String, fileIdx: Int?, fileName: String?): String
}
