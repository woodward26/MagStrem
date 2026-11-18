package com.magstrem.data.mediaservers

import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.PlexLinkCode
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant

data class PlexServer(val name: String, val machineId: String, val accessToken: String, val connections: List<PlexConnection>)
data class PlexConnection(val uri: String, val local: Boolean, val relay: Boolean)

/**
 * plex.tv account API: the documented PIN flow (`plex.tv/link`) and server discovery.
 * The user types the short code on another device; no password ever touches the TV.
 */
class PlexAccountClient(
    private val http: OkHttpClient,
    private val clientId: String,
    private val apiBase: HttpUrl = "https://plex.tv/api/v2/".toHttpUrl(),
) {
    private fun req(path: String, token: String? = null, params: Map<String, String> = emptyMap()) = Request.Builder()
        .url(apiBase.newBuilder().addPathSegments(path).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build())
        .header("Accept", "application/json")
        .header("X-Plex-Client-Identifier", clientId)
        .header("X-Plex-Product", "MagStrem AI")
        .header("X-Plex-Device", "Android TV")
        .apply { token?.let { header("X-Plex-Token", it) } }

    fun createPin(): PlexLinkCode {
        val o = http.call(req("pins").post(ByteArray(0).toRequestBody()).build()).objOrNull()
            ?: throw MediaServerException("Unexpected PIN response", MediaServerException.Kind.MALFORMED)
        return PlexLinkCode(
            pinId = o.long("id") ?: throw MediaServerException("PIN without id", MediaServerException.Kind.MALFORMED),
            code = o.str("code") ?: throw MediaServerException("PIN without code", MediaServerException.Kind.MALFORMED),
            expiresAt = o.str("expiresAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: (System.currentTimeMillis() + 15 * 60_000),
        )
    }

    /** Returns the account token once the user has entered the code at plex.tv/link, else null. */
    fun pollPin(pinId: Long): String? = http.call(req("pins/$pinId").build()).objOrNull()?.str("authToken")

    fun servers(accountToken: String): List<PlexServer> {
        val el = http.call(req("resources", accountToken, mapOf("includeHttps" to "1", "includeRelay" to "1")).build())
        return ((el as? kotlinx.serialization.json.JsonArray) ?: emptyList()).mapNotNull { it.objOrNull() }
            .filter { it.str("provides").orEmpty().split(',').contains("server") }
            .mapNotNull { r ->
                PlexServer(
                    name = r.str("name") ?: "Plex",
                    machineId = r.str("clientIdentifier") ?: return@mapNotNull null,
                    accessToken = r.str("accessToken") ?: accountToken,
                    connections = r.arr("connections").mapNotNull { it.objOrNull() }.mapNotNull { c ->
                        PlexConnection(c.str("uri") ?: return@mapNotNull null, c.bool("local") == true, c.bool("relay") == true)
                    }.sortedWith(compareBy({ it.relay }, { !it.local })), // local → remote → relay
                )
            }
    }
}

/** A Plex Media Server, addressed through one chosen connection URI. */
class PlexServerClient(
    private val http: OkHttpClient,
    private val sourceId: Long,
    baseUrl: String,
    private val token: String,
    private val clientId: String,
) : MediaServerClient {
    private val base: HttpUrl = JellyfinClient.normalizeBase(baseUrl)

    private fun url(path: String, params: Map<String, String> = emptyMap()) =
        base.newBuilder().addPathSegments(path.trimStart('/')).apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject =
        http.call(
            Request.Builder().url(url(path, params)).header("Accept", "application/json")
                .header("X-Plex-Token", token).header("X-Plex-Client-Identifier", clientId).build(),
        ).objOrNull()?.obj("MediaContainer") ?: JsonObject(emptyMap())

    /** Cheap reachability check used to choose between a server's connections. */
    fun identity(): String? = get("identity").str("machineIdentifier")

    override fun libraries(): List<MediaLibrary> = get("library/sections").arr("Directory").mapNotNull { it.objOrNull() }.mapNotNull { d ->
        val kind = when (d.str("type")) { "movie" -> MediaType.MOVIE; "show" -> MediaType.SERIES; else -> return@mapNotNull null }
        MediaLibrary(sourceId, d.str("key") ?: return@mapNotNull null, d.str("title") ?: "Library", kind)
    }

    override fun items(libraryId: String, offset: Int, limit: Int): MediaPage {
        val c = get("library/sections/$libraryId/all", mapOf("X-Plex-Container-Start" to "$offset", "X-Plex-Container-Size" to "$limit", "sort" to "titleSort"))
        val items = c.arr("Metadata").mapNotNull { it.objOrNull()?.let(::toItem) }
        val total = c.int("totalSize") ?: (offset + items.size)
        return MediaPage(items, total, (offset + items.size).takeIf { it < total && items.isNotEmpty() })
    }

    override fun children(item: MediaItem): List<MediaItem> =
        get("library/metadata/${item.key.itemId}/children").arr("Metadata").mapNotNull { it.objOrNull()?.let(::toItem) }

    override fun item(itemId: String): MediaItem =
        get("library/metadata/$itemId").arr("Metadata").firstNotNullOfOrNull { it.objOrNull()?.let(::toItem) }
            ?: throw MediaServerException("Unknown item", MediaServerException.Kind.NOT_FOUND)

    override fun search(query: String, limit: Int): List<MediaItem> =
        get("hubs/search", mapOf("query" to query, "limit" to "$limit")).arr("Hub").mapNotNull { it.objOrNull() }
            .flatMap { it.arr("Metadata") }.mapNotNull { it.objOrNull()?.let(::toItem) }

    override fun recentlyAdded(limit: Int): List<MediaItem> =
        get("library/recentlyAdded", mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to "$limit")).arr("Metadata").mapNotNull { it.objOrNull()?.let(::toItem) }

    /** Plex's trailer extras for the title (extraType 1), played here like any file of the server. */
    override fun trailers(item: MediaItem): List<com.magstrem.core.model.Trailer> = runCatching {
        get("library/metadata/${item.key.itemId}/extras").arr("Metadata").mapNotNull { it.objOrNull() }
            .filter { it.int("extraType") == 1 || it.str("subtype") == "trailer" }
            .mapNotNull { m ->
                val part = m.arr("Media").firstOrNull()?.objOrNull()?.arr("Part")?.firstOrNull()?.objOrNull()?.str("key") ?: return@mapNotNull null
                com.magstrem.core.model.Trailer(m.str("title") ?: "Trailer", "Plex", url = url(part, mapOf("X-Plex-Token" to token)).toString())
            }
    }.getOrDefault(emptyList())

    override fun stream(item: MediaItem): StreamInfo {
        val meta = get("library/metadata/${item.key.itemId}").arr("Metadata").firstOrNull()?.objOrNull()
        val partObj = meta?.arr("Media")?.firstOrNull()?.objOrNull()?.arr("Part")?.firstOrNull()?.objOrNull()
        val part = partObj?.str("key") ?: throw MediaServerException("No playable file for this item", MediaServerException.Kind.NOT_FOUND)
        // Direct play of the original file; [transcode] is the fallback when the device cannot decode it.
        return StreamInfo(url(part, mapOf("X-Plex-Token" to token)).toString(), durationMs = meta.long("duration"), subtitles = subtitles(partObj))
    }

    /** Sidecar subtitle files Plex found next to the video (streamType 3 with a downloadable key). */
    private fun subtitles(part: JsonObject): List<ExternalSubtitle> = part.arr("Stream").mapNotNull { it.objOrNull() }
        .filter { it.int("streamType") == 3 }
        .mapNotNull { s ->
            val key = s.str("key") ?: return@mapNotNull null // embedded tracks have no key
            val mime = ExternalSubtitle.mimeForExtension(s.str("codec") ?: s.str("format") ?: "") ?: return@mapNotNull null
            ExternalSubtitle(
                url = url(key, mapOf("X-Plex-Token" to token)).toString(), mimeType = mime,
                language = s.str("languageCode") ?: s.str("languageTag"),
                label = s.str("displayTitle") ?: s.str("language") ?: "Subtitle",
            )
        }

    /** Plex universal transcoder to HLS (H.264/AAC); the profile extra tells Plex what this client accepts. */
    override fun transcode(item: MediaItem): StreamInfo {
        val u = url(
            "video/:/transcode/universal/start.m3u8",
            mapOf(
                "path" to "/library/metadata/${item.key.itemId}", "mediaIndex" to "0", "partIndex" to "0",
                "protocol" to "hls", "fastSeek" to "1", "directPlay" to "0", "directStream" to "1", "directStreamAudio" to "0",
                "videoQuality" to "100", "maxVideoBitrate" to "20000", "subtitles" to "none",
                "session" to java.util.UUID.randomUUID().toString(),
                "X-Plex-Token" to token, "X-Plex-Client-Identifier" to clientId, "X-Plex-Product" to "MagStrem AI", "X-Plex-Platform" to "Android",
                "X-Plex-Client-Profile-Extra" to "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac)",
            ),
        )
        return StreamInfo(u.toString(), durationMs = item.runtimeMs)
    }

    override fun report(item: MediaItem, state: PlaybackState, positionMs: Long, durationMs: Long?) {
        val s = when (state) { PlaybackState.PAUSED -> "paused"; PlaybackState.STOPPED -> "stopped"; else -> "playing" }
        val params = buildMap {
            put("ratingKey", item.key.itemId); put("key", "/library/metadata/${item.key.itemId}")
            put("state", s); put("time", "$positionMs"); durationMs?.let { put("duration", "$it") }
        }
        http.call(Request.Builder().url(url(":/timeline", params)).header("Accept", "application/json")
            .header("X-Plex-Token", token).header("X-Plex-Client-Identifier", clientId).build())
    }

    private fun image(path: String?): String? = path?.let { url(it.trimStart('/'), mapOf("X-Plex-Token" to token)).toString() }

    private fun toItem(m: JsonObject): MediaItem? {
        val key = m.str("ratingKey") ?: return null
        val type = when (m.str("type")) {
            "movie" -> MediaType.MOVIE; "show" -> MediaType.SERIES; "season" -> MediaType.SEASON; "episode" -> MediaType.EPISODE
            else -> return null
        }
        val guids = m.arr("Guid").mapNotNull { it.objOrNull()?.str("id") }
        return MediaItem(
            key = MediaKey(sourceId, key),
            type = type,
            contentType = com.magstrem.core.model.VodContentClassifier.classify(
                com.magstrem.core.model.VodRaw(com.magstrem.core.model.VodSourceKind.PLEX, m.str("title").orEmpty(), declaredType = m.str("type"), sourceKey = sourceId.toString()),
            ).type,
            title = m.str("title") ?: "Untitled",
            quality = QualityInfo.plex(m.arr("Media").firstOrNull()?.objOrNull()),
            year = m.int("year"),
            overview = m.str("summary"),
            posterUrl = image(m.str("thumb") ?: m.str("grandparentThumb") ?: m.str("parentThumb")),
            backdropUrl = image(m.str("art") ?: m.str("grandparentArt")),
            runtimeMs = m.long("duration"),
            genres = m.arr("Genre").mapNotNull { it.objOrNull()?.str("tag") },
            serverRating = m.dbl("audienceRating") ?: m.dbl("rating"),
            contentRating = m.str("contentRating"),
            tmdbId = guids.firstOrNull { it.startsWith("tmdb://") }?.removePrefix("tmdb://")?.toLongOrNull(),
            imdbId = guids.firstOrNull { it.startsWith("imdb://") }?.removePrefix("imdb://"),
            parentKey = m.str("parentRatingKey")?.let { MediaKey(sourceId, it) },
            seriesKey = m.str("grandparentRatingKey")?.let { MediaKey(sourceId, it) } ?: if (type == MediaType.SEASON) m.str("parentRatingKey")?.let { MediaKey(sourceId, it) } else null,
            seriesTitle = m.str("grandparentTitle") ?: if (type == MediaType.SEASON) m.str("parentTitle") else null,
            seasonNumber = if (type == MediaType.SEASON) m.int("index") else m.int("parentIndex"),
            episodeNumber = if (type == MediaType.EPISODE) m.int("index") else null,
            serverPositionMs = m.long("viewOffset")?.takeIf { it > 0 },
            serverPlayedAt = m.long("lastViewedAt")?.times(1000),
            serverCompleted = (m.int("viewCount") ?: 0) > 0 && m.long("viewOffset") == null,
        )
    }
}
