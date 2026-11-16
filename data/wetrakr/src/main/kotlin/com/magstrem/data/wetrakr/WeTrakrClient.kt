package com.magstrem.data.wetrakr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * The viewer's own WeTrakr credentials: the app key of the WeTrakr app they registered ([appKey], sent as
 * `wetrakr-api-key` on every request) and, once they signed in on this TV, the access token. Never logged.
 */
class WeTrakrCredentials(val appKey: String, val accessToken: String?) {
    override fun toString() = "WeTrakrCredentials(<redacted>, signedIn=${accessToken != null})"
}

/**
 * Adds WeTrakr's required headers to every request as it is sent, from the credentials current at that moment:
 * the app key, `wetrakr-api-version: 1`, this app's own User-Agent (the API refuses default library agents) and,
 * for account requests, `Authorization: Bearer`. Without an app key nothing is sent
 * ([WeTrakrException.Kind.NOT_CONFIGURED]).
 */
class WeTrakrAuthInterceptor(private val credentials: () -> WeTrakrCredentials?, private val userAgent: String) : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
        val c = credentials() ?: throw WeTrakrException("No WeTrakr app key is set", WeTrakrException.Kind.NOT_CONFIGURED)
        val r = chain.request()
        val b = r.newBuilder()
            .header("wetrakr-api-key", c.appKey)
            .header("wetrakr-api-version", "1")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
        if (r.tag(UserAuth::class.java) != null) {
            val token = c.accessToken ?: throw WeTrakrException("Not signed in to WeTrakr", WeTrakrException.Kind.SIGNED_OUT)
            b.header("Authorization", "Bearer $token")
        }
        return chain.proceed(b.build())
    }

    /** Marks a request that acts for the signed-in account. */
    object UserAuth
}

/**
 * Client for the public WeTrakr REST API (https://api.wetrakr.com, documented at api.wetrakr.com). Credentials
 * come from [credentials] at request time through [WeTrakrAuthInterceptor].
 *
 * - Sign-in is the documented device flow: [deviceCode], then [pollDevice] every `interval` seconds. There is no
 *   client secret: the docs say installed apps must not ship one.
 * - Scrobbling sends events ([scrobble] start / pause / stop), never heartbeats, with one `min_progress` for all.
 *
 * Blocking calls: run them off the main thread. Nothing here logs; [Tokens] and [DeviceCode] hide their secrets.
 */
class WeTrakrClient(
    http: OkHttpClient,
    private val credentials: () -> WeTrakrCredentials?,
    userAgent: String,
    private val base: HttpUrl = DEFAULT_BASE,
) {
    private val http: OkHttpClient = http.newBuilder().addInterceptor(WeTrakrAuthInterceptor(credentials, userAgent)).build()

    private fun appKey(): String = credentials()?.appKey ?: throw WeTrakrException("No WeTrakr app key is set", WeTrakrException.Kind.NOT_CONFIGURED)

    // ---------- Checks ----------

    /** Checks the app key with a public read (a film page); throws [WeTrakrException] when refused. */
    fun validateAppKey() { call(request(url("movies/126")).get().build()) }

    /** Checks the signed-in account (`/account/settings`); throws when the token is refused. */
    fun validateAccount() { call(request(url("account/settings"), user = true).get().build()) }

    // ---------- Device flow ----------

    fun deviceCode(): DeviceCode {
        val o = call(post("oauth/device/code", buildJsonObject { put("client_id", appKey()) })).obj()
        return DeviceCode(
            deviceCode = o.str("device_code") ?: malformed("device code"),
            userCode = o.str("user_code") ?: malformed("user code"),
            verificationUrl = o.str("verification_url") ?: ACTIVATE_URL,
            expiresInSec = o.int("expires_in") ?: 600,
            intervalSec = (o.int("interval") ?: 5).coerceAtLeast(1),
        )
    }

    /** One poll. Pending answers are not errors: they come back as [DevicePoll.Pending] / [DevicePoll.SlowDown]. */
    fun pollDevice(deviceCode: String): DevicePoll {
        val body = buildJsonObject { put("code", deviceCode); put("client_id", appKey()) }
        execute(post("oauth/device/token", body)).use {
            val text = it.body.string()
            return when (it.code) {
                200 -> DevicePoll.Granted(tokens(parse(text).obj()))
                400 -> {
                    val error = runCatching { parse(text).obj().str("error") }.getOrNull()
                    if (error == null || error == "authorization_pending") DevicePoll.Pending
                    else throw WeTrakrException("WeTrakr refused the request ($error)", WeTrakrException.Kind.HTTP)
                }
                404 -> DevicePoll.Invalid
                409 -> DevicePoll.AlreadyUsed
                410 -> DevicePoll.Expired
                418 -> DevicePoll.Denied
                429 -> DevicePoll.SlowDown
                else -> throw failure(it.code, text, it)
            }
        }
    }

    /** New access token and rotated refresh token. A 401 means the sign-in is over: [WeTrakrException.Kind.SIGNED_OUT]. */
    fun refresh(refreshToken: String): Tokens = tokens(call(post("oauth/token/refresh", buildJsonObject { put("refresh_token", refreshToken) })).obj())

    /** Revokes the refresh token on WeTrakr. */
    fun logout(refreshToken: String) { call(post("oauth/logout", buildJsonObject { put("refresh_token", refreshToken) }, user = true)) }

    // ---------- Scrobble ----------

    /**
     * One playback event. [progress] is 0–100. A title WeTrakr cannot resolve answers 404, which the docs say
     * changes nothing: that comes back as [ScrobbleOutcome.NotFound] rather than an error.
     */
    fun scrobble(action: ScrobbleAction, media: ScrobbleMedia, progress: Double, minProgress: Int, appVersion: String?): ScrobbleOutcome {
        val body = buildJsonObject {
            media.writeTo(this)
            put("progress", progress.coerceIn(0.0, 100.0))
            appVersion?.let { put("app_version", it) }
        }
        val url = url("scrobble/${action.path}").newBuilder().apply {
            if (action != ScrobbleAction.PAUSE) addQueryParameter("min_progress", minProgress.coerceIn(50, 100).toString())
        }.build()
        execute(request(url, user = true).post(body.toString().toRequestBody(JSON)).build()).use {
            val text = it.body.string()
            if (it.code == 404) return ScrobbleOutcome.NotFound
            if (!it.isSuccessful) throw failure(it.code, text, it)
            val actionTaken = runCatching { parse(text).obj().str("action") }.getOrNull()
            return ScrobbleOutcome.Recorded(watched = action == ScrobbleAction.STOP && it.code == 201, action = actionTaken)
        }
    }

    // ---------- Sync ----------

    /** Entries of one tracking list (`planning`, `playing`, `watched`, ...) for `movies`, `shows` or `episodes`, newest first. */
    fun trackingList(status: String, target: String, maxItems: Int = 300): List<TrackedTitle> =
        paged(maxItems) { page -> url("sync/tracking/$status/$target").newBuilder().addQueryParameter("page", "$page").addQueryParameter("limit", "$PAGE").build() }
            .mapNotNull { TrackedTitle.parse(it, targetType(target)) }

    /** The viewer's ratings of one target (`movies`, `shows`, `episodes`), most recent first. */
    fun ratings(target: String, maxItems: Int = 500): List<TrackedTitle> =
        paged(maxItems) { page -> url("sync/ratings/$target").newBuilder().addQueryParameter("page", "$page").addQueryParameter("limit", "$PAGE").build() }
            .mapNotNull { TrackedTitle.parse(it, targetType(target)) }

    /** Puts a movie or show on a tracking list (`planning` is the watchlist), or takes it off. */
    fun setTracking(kind: TitleKind, ids: WeTrakrIds, status: String, add: Boolean) {
        val item = buildJsonObject { putIds(ids); put("status", status) }
        val body = buildJsonObject { put(kind.listKey, buildJsonArray { add(item) }) }
        call(request(url(if (add) "sync/tracking" else "sync/tracking/remove"), user = true).post(body.toString().toRequestBody(JSON)).build())
    }

    // ---------- Plumbing ----------

    private fun paged(maxItems: Int, pageUrl: (Int) -> HttpUrl): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var page = 1
        while (out.size < maxItems) {
            val (rows, pageCount) = execute(request(pageUrl(page), user = true).get().build()).use {
                val text = it.body.string()
                if (!it.isSuccessful) throw failure(it.code, text, it)
                val arr = runCatching { parse(text) as? JsonArray }.getOrNull() ?: malformed("list")
                arr.mapNotNull { e -> e as? JsonObject } to it.header("X-Pagination-Page-Count")?.toIntOrNull()
            }
            out += rows
            if (rows.size < PAGE || (pageCount != null && page >= pageCount)) break
            page++
        }
        return out.take(maxItems)
    }

    private fun targetType(target: String) = when (target) { "movies" -> "movie"; "shows" -> "show"; else -> "episode" }

    private fun url(path: String): HttpUrl = base.resolve(path) ?: error("bad path")

    private fun request(url: HttpUrl, user: Boolean = false): Request.Builder =
        Request.Builder().url(url).apply { if (user) tag(WeTrakrAuthInterceptor.UserAuth::class.java, WeTrakrAuthInterceptor.UserAuth) }

    private fun post(path: String, body: JsonObject, user: Boolean = false): Request =
        request(url(path), user).post(body.toString().toRequestBody(JSON)).build()

    private fun execute(request: Request): Response = try {
        http.newCall(request).execute()
    } catch (e: WeTrakrException) {
        throw e
    } catch (e: IOException) {
        throw WeTrakrException("WeTrakr unreachable", WeTrakrException.Kind.NETWORK, cause = e)
    }

    private fun call(request: Request): JsonElement = execute(request).use {
        val text = it.body.string()
        if (!it.isSuccessful) throw failure(it.code, text, it)
        if (text.isBlank()) JsonObject(emptyMap()) else parse(text)
    }

    private fun failure(code: Int, body: String, r: Response): WeTrakrException {
        val error = runCatching { parse(body).obj().str("error") }.getOrNull()
        val path = r.request.url.encodedPath
        return when (code) {
            401 -> if (r.request.tag(WeTrakrAuthInterceptor.UserAuth::class.java) != null || path.endsWith("token/refresh")) WeTrakrException("WeTrakr sign-in is no longer valid", WeTrakrException.Kind.SIGNED_OUT, error)
                   else WeTrakrException("WeTrakr does not know this app key", WeTrakrException.Kind.BAD_APP_KEY, error)
            403 -> WeTrakrException("WeTrakr refused the request", WeTrakrException.Kind.FORBIDDEN, error)
            423 -> WeTrakrException("This app is suspended on WeTrakr", WeTrakrException.Kind.BAD_APP_KEY, error)
            429 -> WeTrakrException("WeTrakr rate limit reached", WeTrakrException.Kind.RATE_LIMITED, error, r.header("Retry-After")?.toLongOrNull())
            in 500..599 -> WeTrakrException("WeTrakr server error ($code)", WeTrakrException.Kind.SERVER, error)
            else -> WeTrakrException("WeTrakr HTTP $code", WeTrakrException.Kind.HTTP, error)
        }
    }

    private fun tokens(o: JsonObject) = Tokens(
        accessToken = o.str("access_token") ?: malformed("access token"),
        refreshToken = o.str("refresh_token") ?: o.str("new_refresh_token") ?: malformed("refresh token"),
        expiresInSec = o.int("expires_in")?.toLong() ?: (7 * 24 * 3600L),
    )

    companion object {
        val DEFAULT_BASE: HttpUrl = "https://api.wetrakr.com/".toHttpUrl()
        const val ACTIVATE_URL = "https://wetrakr.com/activate"
        /** Where viewers register their own WeTrakr app and find its app key. */
        const val DEVELOPER_URL = "https://api.wetrakr.com"
        /** The documented QR target: opens the activation page with the code filled in. */
        fun activateUrl(userCode: String) = "$ACTIVATE_URL?code=$userCode"
        /** WeTrakr's own watched threshold, the one asked for. */
        const val MIN_PROGRESS = 80
        private const val PAGE = 100
        private val JSON = "application/json; charset=utf-8".toMediaType()
        internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** TMDB image paths, which WeTrakr returns for posters and backdrops. */
        fun imageUrl(path: String?, size: String = "w342"): String? = when {
            path.isNullOrBlank() -> null
            path.startsWith("http") -> path
            else -> "https://image.tmdb.org/t/p/$size${if (path.startsWith("/")) path else "/$path"}"
        }
    }
}

private fun parse(text: String): JsonElement = runCatching { WeTrakrClient.json.parseToJsonElement(text) }
    .getOrElse { throw WeTrakrException("Unexpected WeTrakr response", WeTrakrException.Kind.MALFORMED, cause = it) }

private fun JsonElement.obj(): JsonObject = this as? JsonObject ?: malformed("object")
private fun malformed(what: String): Nothing = throw WeTrakrException("WeTrakr response without $what", WeTrakrException.Kind.MALFORMED)

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
internal fun JsonObject.int(k: String): Int? = str(k)?.toDoubleOrNull()?.toInt()
internal fun JsonObject.long(k: String): Long? = str(k)?.toDoubleOrNull()?.toLong()
internal fun JsonObject.double(k: String): Double? = str(k)?.toDoubleOrNull()
internal fun JsonObject.child(k: String): JsonObject? = this[k] as? JsonObject

private fun JsonObjectBuilder.putIds(ids: WeTrakrIds) {
    putJsonObject("ids") {
        ids.tmdb?.let { put("tmdb", it) }
        ids.imdb?.let { put("imdb", it) }
        ids.tvdb?.let { put("tvdb", it) }
    }
}

// ---------- Types ----------

class DeviceCode(
    /** Private to this app: polled with, never shown. */
    val deviceCode: String,
    /** The six characters the viewer types at [verificationUrl]. */
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
) {
    val qrUrl: String get() = WeTrakrClient.activateUrl(userCode)
    override fun toString() = "DeviceCode(expiresIn=$expiresInSec, interval=$intervalSec)"
}

class Tokens(val accessToken: String, val refreshToken: String, val expiresInSec: Long) {
    override fun toString() = "Tokens(<redacted>, expiresIn=$expiresInSec)"
}

sealed interface DevicePoll {
    class Granted(val tokens: Tokens) : DevicePoll
    data object Pending : DevicePoll
    data object SlowDown : DevicePoll
    data object Invalid : DevicePoll
    data object AlreadyUsed : DevicePoll
    data object Expired : DevicePoll
    data object Denied : DevicePoll
}

class WeTrakrException(
    message: String,
    val kind: Kind,
    /** The API's `error` code, such as TOKEN_REVOKED. */
    val code: String? = null,
    val retryAfterSec: Long? = null,
    cause: Throwable? = null,
) : IOException(message, cause) {
    enum class Kind { NOT_CONFIGURED, NETWORK, SIGNED_OUT, BAD_APP_KEY, FORBIDDEN, RATE_LIMITED, SERVER, HTTP, MALFORMED }
    /** Worth trying again later (queued scrobbles stay queued). */
    val transient: Boolean get() = kind == Kind.NETWORK || kind == Kind.RATE_LIMITED || kind == Kind.SERVER
}

data class WeTrakrIds(val tmdb: Long? = null, val imdb: String? = null, val tvdb: Long? = null) {
    val isEmpty: Boolean get() = tmdb == null && imdb == null && tvdb == null
}

enum class TitleKind(val listKey: String) { MOVIE("movies"), SHOW("shows") }

enum class ScrobbleAction(val path: String) { START("start"), PAUSE("pause"), STOP("stop") }

/** What is playing, identified the way the scrobble endpoints read it: ids first, title and year as hints. */
sealed interface ScrobbleMedia {
    fun writeTo(b: JsonObjectBuilder)

    data class Movie(val title: String, val year: Int?, val ids: WeTrakrIds) : ScrobbleMedia {
        override fun writeTo(b: JsonObjectBuilder) {
            b.putJsonObject("movie") { put("title", title); year?.let { put("year", it) }; putIds(ids) }
        }
    }

    data class Episode(val showTitle: String, val showYear: Int?, val showIds: WeTrakrIds, val season: Int, val number: Int) : ScrobbleMedia {
        override fun writeTo(b: JsonObjectBuilder) {
            b.putJsonObject("show") { put("title", showTitle); showYear?.let { put("year", it) }; putIds(showIds) }
            b.putJsonObject("episode") { put("season", season); put("number", number) }
        }
    }
}

sealed interface ScrobbleOutcome {
    data class Recorded(val watched: Boolean, val action: String?) : ScrobbleOutcome
    /** WeTrakr could not match the title; nothing changed on the account. */
    data object NotFound : ScrobbleOutcome
}

/** Where the viewer left a title, from the `playing` list (shared with their other devices). */
data class Playback(val status: String?, val progressPercent: Double, val runtimeSec: Int?, val trackedAt: String?) {
    val positionMs: Long? get() = runtimeSec?.let { (it * 1000L * progressPercent / 100.0).toLong() }
}

/** One entry of a tracking list or of the ratings: a movie, a show or an episode. */
data class TrackedTitle(
    val wetrakrId: Long,
    /** movie, show or episode. */
    val type: String,
    val title: String,
    val year: Int?,
    val ids: WeTrakrIds,
    val posterPath: String?,
    val backdropPath: String?,
    val trackedAt: String?,
    val playback: Playback?,
    /** Episodes: season and number, and the parent show. */
    val season: Int? = null,
    val number: Int? = null,
    val showTitle: String? = null,
    val showIds: WeTrakrIds? = null,
    val watchedAt: String? = null,
    /** The viewer's own rating (0–10), from the ratings endpoints. */
    val userRating: Double? = null,
) {
    companion object {
        fun parse(o: JsonObject, defaultType: String): TrackedTitle? {
            val id = o.long("id") ?: return null
            val type = o.str("type") ?: defaultType
            val idsObj = o.child("ids")
            val show = o.child("show")
            val playback = o.child("playback")?.let { p ->
                Playback(p.str("status"), p.double("progress_percent") ?: 0.0, p.int("runtime_seconds"), p.str("tracked_at"))
            }
            val rating = o.child("interactions")?.child("user")?.child("rating")?.double("rating") ?: o.double("user_rating")
            val date = o.str("release_date") ?: o.str("first_air_date") ?: o.str("air_date")
            return TrackedTitle(
                wetrakrId = id,
                type = type,
                title = o.str("title") ?: o.str("name") ?: "",
                year = date?.take(4)?.toIntOrNull(),
                ids = ids(idsObj),
                posterPath = o.str("poster_path") ?: o.str("season_poster_path"),
                backdropPath = o.str("backdrop_path") ?: o.str("still_path"),
                trackedAt = o.str("tracked_at") ?: playback?.trackedAt ?: o.str("watched_at"),
                playback = playback,
                season = o.int("season_number"),
                number = if (type == "episode") o.int("number") else null,
                showTitle = show?.str("title"),
                showIds = show?.child("ids")?.let(::ids),
                watchedAt = o.str("watched_at"),
                userRating = rating,
            )
        }

        private fun ids(o: JsonObject?) = WeTrakrIds(o?.long("tmdb"), o?.str("imdb"), o?.long("tvdb"))
    }
}
