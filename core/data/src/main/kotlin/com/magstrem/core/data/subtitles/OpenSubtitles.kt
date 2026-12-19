package com.magstrem.core.data.subtitles

import android.content.Context
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One subtitle file OpenSubtitles offers for a title. */
data class SubtitleResult(
    val fileId: Long,
    val language: String,
    /** The release it was timed for ("Film.2019.1080p.WEB"), the best hint of a match. */
    val release: String,
    val downloads: Int,
    val hearingImpaired: Boolean,
    val fps: Double?,
    val fromTrusted: Boolean,
)

/** Pure parsing and request building for the OpenSubtitles.com REST API (v1), unit-tested. */
object OpenSubtitles {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Search parameters for [item]: a film by its TMDB or IMDb id (title and year without either), an episode by its
     * show's title with season and episode numbers. Names are lower case and sorted, as the API asks.
     */
    fun searchParams(item: MediaItem, languages: List<String>): Map<String, String> {
        val p = sortedMapOf<String, String>()
        if (languages.isNotEmpty()) p["languages"] = languages.map { it.lowercase() }.distinct().sorted().joinToString(",")
        when {
            item.type == MediaType.EPISODE && item.seasonNumber != null && item.episodeNumber != null -> {
                p["query"] = (item.seriesTitle ?: item.title).lowercase()
                p["season_number"] = item.seasonNumber.toString()
                p["episode_number"] = item.episodeNumber.toString()
                p["type"] = "episode"
            }
            item.tmdbId != null -> { p["tmdb_id"] = item.tmdbId.toString(); p["type"] = "movie" }
            item.imdbId?.removePrefix("tt")?.toLongOrNull() != null -> { p["imdb_id"] = item.imdbId!!.removePrefix("tt").toLong().toString(); p["type"] = "movie" }
            else -> {
                p["query"] = item.title.lowercase()
                item.year?.let { p["year"] = it.toString() }
            }
        }
        return p
    }

    /** The `data` list of a `/subtitles` answer: one result per file, most downloaded first. */
    fun parseSearch(body: String): List<SubtitleResult> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val data = runCatching { root["data"]!!.jsonArray }.getOrNull() ?: return emptyList()
        return data.flatMap { el ->
            val a = (el as? JsonObject)?.get("attributes") as? JsonObject ?: return@flatMap emptyList()
            val language = a.str("language") ?: return@flatMap emptyList()
            val files = runCatching { a["files"]!!.jsonArray }.getOrNull() ?: return@flatMap emptyList()
            files.mapNotNull { f ->
                val fo = f as? JsonObject ?: return@mapNotNull null
                val id = fo["file_id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                SubtitleResult(
                    fileId = id, language = language,
                    release = a.str("release")?.takeIf { it.isNotBlank() } ?: fo.str("file_name").orEmpty(),
                    downloads = a["download_count"]?.jsonPrimitive?.intOrNull ?: 0,
                    hearingImpaired = a["hearing_impaired"]?.jsonPrimitive?.booleanOrNull ?: false,
                    fps = a["fps"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 },
                    fromTrusted = a["from_trusted"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }
        }.distinctBy { it.fileId }.sortedByDescending { it.downloads }
    }

    /** A `/download` answer: the temporary link, and how many downloads are left today. */
    data class DownloadTicket(val link: String?, val remaining: Int?, val message: String?, val resetTime: String?)

    fun parseDownload(body: String): DownloadTicket {
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return DownloadTicket(null, null, null, null)
        return DownloadTicket(
            o.str("link")?.takeIf { it.startsWith("https://") }, o["remaining"]?.jsonPrimitive?.intOrNull, o.str("message"), o.str("reset_time"),
        )
    }

    private fun JsonObject.str(k: String): String? = runCatching { this[k]?.jsonPrimitive?.contentOrNull }.getOrNull()
}

/** Why a search or download did not give a subtitle; [message] is for the viewer. */
class SubtitleException(message: String) : Exception(message)

/**
 * Subtitles from OpenSubtitles.com with the viewer's own API key (from the vault; nothing without one). Downloaded
 * files are kept in the cache directory by file id, so picking the same file again costs no download. The key and the
 * temporary download links are never logged.
 */
@Singleton
class OpenSubtitlesRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val vault: ByokCredentialStore,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    var baseUrl: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl()
    internal var cacheDir: File = File(context.cacheDir, "opensubtitles")

    fun hasKey(): Boolean = vault.openSubtitlesKey() != null

    suspend fun search(item: MediaItem, languages: List<String>): List<SubtitleResult> = withContext(io) {
        val key = vault.openSubtitlesKey() ?: throw SubtitleException("Add your OpenSubtitles API key in Settings → API keys")
        val url = baseUrl.newBuilder().addPathSegment("subtitles").apply {
            OpenSubtitles.searchParams(item, languages).forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        http.newCall(request(key).url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw SubtitleException(failure(r.code, null))
            OpenSubtitles.parseSearch(r.body.string())
        }
    }

    /** Downloads [result] (or takes it from the cache) and returns it as a subtitle the player can sideload. */
    suspend fun fetch(result: SubtitleResult): ExternalSubtitle = withContext(io) {
        val file = File(cacheDir, "os-${result.fileId}.srt")
        if (!file.exists() || file.length() == 0L) {
            val key = vault.openSubtitlesKey() ?: throw SubtitleException("Add your OpenSubtitles API key in Settings → API keys")
            val body = """{"file_id":${result.fileId}}""".toRequestBody("application/json".toMediaType())
            val ticket = http.newCall(request(key).url(baseUrl.newBuilder().addPathSegment("download").build()).post(body).build()).execute().use { r ->
                val parsed = OpenSubtitles.parseDownload(r.body.string())
                if (!r.isSuccessful) throw SubtitleException(failure(r.code, parsed))
                parsed
            }
            val link = ticket.link ?: throw SubtitleException(ticket.message ?: "OpenSubtitles gave no file")
            val bytes = http.newCall(Request.Builder().url(link).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) throw SubtitleException("The subtitle file could not be downloaded (HTTP ${r.code})")
                val b = r.body.bytes()
                if (b.size > MAX_BYTES) throw SubtitleException("The subtitle file is too large")
                b
            }
            cacheDir.mkdirs()
            val tmp = File(cacheDir, file.name + ".part")
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
        ExternalSubtitle(file.toURI().toString(), ExternalSubtitle.MIME_SRT, result.language, "${result.language.uppercase()}\u2003OpenSubtitles")
    }

    private fun request(key: String) = Request.Builder().header("Api-Key", key).header("User-Agent", USER_AGENT).header("Accept", "application/json")

    private fun failure(code: Int, ticket: OpenSubtitles.DownloadTicket?): String = when (code) {
        401, 403 -> "OpenSubtitles did not accept the API key"
        406, 429 -> "OpenSubtitles download limit reached" + (ticket?.resetTime?.let { " (resets in $it)" } ?: "") + ". Signing in or a VIP key raises it."
        else -> ticket?.message ?: "OpenSubtitles answered HTTP $code"
    }

    companion object {
        /** The API asks for the app's name and version. */
        const val USER_AGENT = "MagStrem v0.53"
        private const val MAX_BYTES = 5 * 1024 * 1024
    }
}
