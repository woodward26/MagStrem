package com.magstrem.data.xtream

import com.magstrem.core.common.Redaction
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream

/** Server + credentials for one Xtream Codes account. [toString] never prints the password. */
data class XtreamCredentials(val serverUrl: String, val username: String, val password: String) {
    override fun toString() = "XtreamCredentials(server=${Redaction.url(serverUrl)}, username=***)"
}

data class XtreamAccountInfo(
    val status: String?,
    val expiresAtEpochSeconds: Long?,
    val maxConnections: Int?,
    val activeConnections: Int?,
    val allowedOutputFormats: List<String>,
    val serverTimezone: String?,
    /**
     * The zone the panel reads archive times in: its named [serverTimezone], else the offset between its wall clock
     * (`time_now`) and the real time (`timestamp_now`); null when it says neither.
     */
    val serverZone: java.time.ZoneId? = null,
)

data class XtreamCategory(val id: String, val name: String)

data class XtreamLiveStream(
    val streamId: Long,
    val name: String,
    val number: Int?,
    val iconUrl: String?,
    val epgChannelId: String?,
    val categoryId: String?,
    val tvArchiveDays: Int?,
)

sealed class XtreamException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class InvalidServer(url: String) : XtreamException("Invalid server URL ${Redaction.url(url)}")
    class AuthFailed : XtreamException("Login rejected by the Xtream server (check username/password or account status)")
    class Http(val code: Int) : XtreamException("Xtream server returned HTTP $code")
    class Malformed(detail: String, cause: Throwable? = null) : XtreamException("Unexpected Xtream response: $detail", cause)
}

/**
 * Minimal, tolerant Xtream Codes `player_api.php` client.
 *
 * Xtream panels are inconsistent about JSON types (numbers as strings, "" for null, `false` for empty
 * arrays), so responses are read as [JsonElement] and coerced field by field. Stream lists are decoded
 * as a lazy sequence so a 60k-channel response is never held as one object graph.
 *
 * Blocking: call on an IO dispatcher.
 */
class XtreamClient(private val http: OkHttpClient, private val userAgent: String? = null) {

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun authenticate(c: XtreamCredentials): XtreamAccountInfo {
        val root = getJson(api(c)) as? JsonObject ?: throw XtreamException.Malformed("login response is not an object")
        val user = root["user_info"] as? JsonObject ?: throw XtreamException.AuthFailed()
        if (user.int("auth") == 0) throw XtreamException.AuthFailed()
        val status = user.str("status")
        if (status != null && !status.equals("Active", ignoreCase = true)) throw XtreamException.AuthFailed()
        val server = root["server_info"] as? JsonObject
        return XtreamAccountInfo(
            status = status,
            expiresAtEpochSeconds = user.long("exp_date"),
            maxConnections = user.int("max_connections"),
            activeConnections = user.int("active_cons"),
            allowedOutputFormats = (user["allowed_output_formats"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
            serverTimezone = server?.str("timezone"),
            serverZone = panelZone(server?.str("timezone"), server?.str("time_now"), server?.long("timestamp_now")),
        )
    }

    /**
     * Whether an archive address answers with a stream (not an error page): a short request, closed at once. Used to
     * choose between possible start times when the panel does not say its time zone.
     */
    fun answersWithStream(url: String): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        val quick = http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
        val request = Request.Builder().url(target).header("Range", "bytes=0-1023").header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(userAgent)).build()
        return runCatching {
            quick.newCall(request).execute().use { r ->
                val type = r.header("Content-Type").orEmpty().lowercase()
                r.isSuccessful && !type.startsWith("text/html") && !type.contains("json") && r.body.byteStream().read() != -1
            }
        }.getOrDefault(false)
    }

    fun liveCategories(c: XtreamCredentials): List<XtreamCategory> {
        return xtreamList(getJson(api(c, "get_live_categories"))).mapNotNull { o ->
            val id = o.str("category_id") ?: return@mapNotNull null
            XtreamCategory(id, o.str("category_name") ?: id)
        }
    }

    /** Streams live channels to [sink] without materialising the full array. Returns the count. */
    @OptIn(ExperimentalSerializationApi::class)
    fun liveStreams(c: XtreamCredentials, categoryId: String? = null, sink: (XtreamLiveStream) -> Unit): Int {
        val url = api(c, "get_live_streams") { if (categoryId != null) addQueryParameter("category_id", categoryId) }
        var count = 0
        execute(url) { body ->
            eachObject(body) { o ->
                val id = o.long("stream_id") ?: return@eachObject
                sink(
                    XtreamLiveStream(
                        streamId = id,
                        name = o.str("name")?.trim().orEmpty().ifEmpty { "Channel $id" },
                        number = o.int("num"),
                        iconUrl = o.str("stream_icon"),
                        epgChannelId = o.str("epg_channel_id"),
                        // Newer panels list the groups in `category_ids` and may leave `category_id` empty.
                        categoryId = o.str("category_id") ?: o.firstOf("category_ids"),
                        tvArchiveDays = o.int("tv_archive_duration")?.takeIf { o.int("tv_archive") == 1 },
                    ),
                )
                count++
            }
        }
        return count
    }

    /**
     * Streams each object of an action's array (`get_vod_streams`, `get_series`, ...) to [sink] without holding
     * the whole list: a full catalogue can be tens of thousands of entries. Returns the count.
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun actionStream(c: XtreamCredentials, action: String, params: Map<String, String> = emptyMap(), sink: (JsonObject) -> Unit): Int {
        val url = api(c, action) { params.forEach { (k, v) -> addQueryParameter(k, v) } }
        var count = 0
        execute(url) { body ->
            eachObject(body) { sink(it); count++ }
        }
        return count
    }

    /** Builds a playable live URL. Prefer HLS when the account allows it, else MPEG-TS. */
    fun liveStreamUrl(c: XtreamCredentials, streamId: Long, allowedFormats: List<String> = emptyList()): String {
        val ext = when {
            allowedFormats.isEmpty() || "ts" in allowedFormats -> "ts"
            "m3u8" in allowedFormats -> "m3u8"
            else -> allowedFormats.first()
        }
        return base(c).newBuilder()
            .addPathSegment("live").addPathSegment(c.username).addPathSegment(c.password)
            .addPathSegment("$streamId.$ext").build().toString()
    }

    /**
     * The panel's own listing for one channel (`get_short_epg`): what is on now and next, used when the panel's
     * `xmltv.php` is broken, slow, or leaves channels out. Titles and descriptions arrive Base64-encoded; times
     * as Unix seconds (UTC), which are used in preference to the panel's local-time strings.
     */
    fun shortEpg(c: XtreamCredentials, streamId: Long, limit: Int = 12): List<XtreamEpgEntry> = listings(getJson(api(c, "get_short_epg") {
        addQueryParameter("stream_id", streamId.toString())
        addQueryParameter("limit", limit.toString())
    }))

    /**
     * The panel's whole listing for one channel (`get_simple_data_table`), past programmes included: what its archive
     * can replay. Used for catch-up days the downloaded guide no longer lists. Same encoding as [shortEpg].
     */
    fun archiveEpg(c: XtreamCredentials, streamId: Long): List<XtreamEpgEntry> = listings(getJson(api(c, "get_simple_data_table") {
        addQueryParameter("stream_id", streamId.toString())
    }))

    private fun listings(answer: JsonElement): List<XtreamEpgEntry> {
        val root = answer as? JsonObject ?: return emptyList()
        val listings = root["epg_listings"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return listings.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val start = o.long("start_timestamp")?.times(1000) ?: return@mapNotNull null
            val stop = o.long("stop_timestamp")?.times(1000) ?: return@mapNotNull null
            if (stop <= start) return@mapNotNull null
            XtreamEpgEntry(start, stop, decode64(o.str("title")) ?: return@mapNotNull null, decode64(o.str("description")))
        }.sortedBy { it.startMillis }
    }

    /** Raw `player_api.php` action (VOD/series endpoints); callers coerce fields tolerantly. */
    fun action(c: XtreamCredentials, action: String, params: Map<String, String> = emptyMap()): JsonElement =
        getJson(api(c, action) { params.forEach { (k, v) -> addQueryParameter(k, v) } })

    fun movieUrl(c: XtreamCredentials, streamId: Long, extension: String): String = base(c).newBuilder()
        .addPathSegment("movie").addPathSegment(c.username).addPathSegment(c.password)
        .addPathSegment("$streamId.${extension.ifBlank { "mp4" }}").build().toString()

    fun episodeUrl(c: XtreamCredentials, episodeId: Long, extension: String): String = base(c).newBuilder()
        .addPathSegment("series").addPathSegment(c.username).addPathSegment(c.password)
        .addPathSegment("$episodeId.${extension.ifBlank { "mp4" }}").build().toString()

    /** The panel's address (scheme, host, port), whatever path the viewer pasted. */
    fun serverBase(c: XtreamCredentials): String = base(c).toString().trimEnd('/')

    fun xmltvUrl(c: XtreamCredentials): String = base(c).newBuilder()
        .addPathSegment("xmltv.php")
        .addQueryParameter("username", c.username)
        .addQueryParameter("password", c.password)
        .build().toString()

    // --- internals ---

    /**
     * Each object of a list answer, read one at a time: the usual JSON array, or the object keyed "0", "1", … that
     * some panels send instead (read whole: those are small). Anything else (`{}`, `""`, `false`, an error object,
     * an HTML page) is an empty list.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun eachObject(body: InputStream, sink: (JsonObject) -> Unit) {
        val buffered = body.buffered()
        buffered.mark(1)
        var first = buffered.read()
        while (first != -1 && Character.isWhitespace(first)) { buffered.mark(1); first = buffered.read() }
        buffered.reset()
        when (first) {
            '['.code -> json.decodeToSequence(buffered, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).forEach { el ->
                (el as? JsonObject)?.let(sink)
            }
            '{'.code -> {
                val root = runCatching { json.decodeFromStream(JsonElement.serializer(), buffered) }.getOrNull() ?: return
                xtreamList(root).forEach(sink)
            }
        }
    }

    private fun base(c: XtreamCredentials): HttpUrl {
        val normalized = c.serverUrl.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
        val url = normalized.toHttpUrlOrNull() ?: throw XtreamException.InvalidServer(c.serverUrl)
        // Panels are often given as ".../player_api.php" or ".../get.php?..." — keep scheme/host/port only.
        return url.newBuilder().encodedPath("/").query(null).build()
    }

    private fun api(c: XtreamCredentials, action: String? = null, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        base(c).newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", c.username)
            .addQueryParameter("password", c.password)
            .apply { if (action != null) addQueryParameter("action", action) }
            .apply(extra)
            .build()

    @OptIn(ExperimentalSerializationApi::class)
    private fun getJson(url: HttpUrl): JsonElement {
        var result: JsonElement = JsonNull
        execute(url) { body ->
            result = try {
                json.decodeFromStream(JsonElement.serializer(), body)
            } catch (e: kotlinx.serialization.SerializationException) {
                throw XtreamException.Malformed("invalid JSON", e)
            } catch (e: IllegalArgumentException) {
                throw XtreamException.Malformed("invalid JSON", e)
            }
        }
        return result
    }

    private fun execute(url: HttpUrl, read: (InputStream) -> Unit) {
        val request = Request.Builder().url(url).header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(userAgent)).build()
        http.newCall(request).execute().use { response ->
            when {
                response.code == 401 || response.code == 403 -> throw XtreamException.AuthFailed()
                !response.isSuccessful -> throw XtreamException.Http(response.code)
            }
            read(response.body.byteStream())
        }
    }
}

/**
 * A panel's time zone: the named [timezone] when it is one; else a fixed offset from its wall clock [timeNow]
 * ("2026-11-30 14:05:00") against the real time [timestampNow] (Unix seconds), rounded to a quarter hour; null when
 * neither can be read or the offset is beyond ±18 h.
 */
fun panelZone(timezone: String?, timeNow: String?, timestampNow: Long?): java.time.ZoneId? {
    timezone?.trim()?.takeIf { it.isNotEmpty() }?.let { name -> runCatching { java.time.ZoneId.of(name) }.getOrNull()?.let { return it } }
    val epoch = timestampNow ?: return null
    val wall = timeNow?.trim()?.let { runCatching { java.time.LocalDateTime.parse(it, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) }.getOrNull() } ?: return null
    val offsetSeconds = wall.toEpochSecond(java.time.ZoneOffset.UTC) - epoch
    val quarters = Math.round(offsetSeconds / 900.0)
    if (kotlin.math.abs(quarters) > 18 * 4) return null
    return java.time.ZoneOffset.ofTotalSeconds((quarters * 900).toInt())
}

/**
 * The objects of an Xtream list answer: a JSON array, or an object whose keys are all indexes ("0", "1", …) as some
 * panels send. Other objects (`{"user_info": …}`, an error) and other values are no list: empty.
 */
fun xtreamList(e: JsonElement): List<JsonObject> = when (e) {
    is JsonArray -> e.mapNotNull { it as? JsonObject }
    is JsonObject -> if (e.isNotEmpty() && e.keys.all { k -> k.isNotBlank() && k.trim().all(Char::isDigit) }) {
        e.entries.sortedBy { it.key.trim().toLongOrNull() ?: Long.MAX_VALUE }.mapNotNull { it.value as? JsonObject }
    } else emptyList()
    else -> emptyList()
}

private fun JsonObject.str(key: String): String? = when (val v = this[key]) {
    is JsonPrimitive -> v.content.takeIf { !v.isNullLiteral() && it.isNotBlank() && it != "null" }
    else -> null
}

private fun JsonPrimitive.isNullLiteral() = this is JsonNull

/** The first usable value of an array field (`"category_ids": [12, 40]`), as text. */
private fun JsonObject.firstOf(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonArray)
    ?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content?.takeIf { c -> c.isNotBlank() && c != "null" } }

private fun JsonObject.long(key: String): Long? = str(key)?.toDoubleOrNull()?.toLong()
private fun JsonObject.int(key: String): Int? = long(key)?.toInt()

/** One programme from the panel's per-channel listing. */
data class XtreamEpgEntry(val startMillis: Long, val stopMillis: Long, val title: String, val description: String?)

/** Panels Base64-encode listing text; some send it plain. Blank results count as missing. */
internal fun decode64(v: String?): String? {
    if (v.isNullOrBlank()) return null
    // A plain word can also be valid Base64 ("News"): only accept a decoding that is clean UTF-8 text.
    val decoded = runCatching {
        val bytes = java.util.Base64.getDecoder().decode(v.trim())
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()?.takeIf { text -> text.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } }
    return (decoded ?: v).trim().takeIf { it.isNotEmpty() }
}
