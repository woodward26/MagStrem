package com.magstrem.data.mediaservers

import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant

enum class JellyfinFlavor { JELLYFIN, EMBY }

data class JellyfinLogin(val accessToken: String, val userId: String, val serverName: String?)

data class ServerIdentity(val name: String?, val version: String?, val flavor: JellyfinFlavor)

/**
 * Jellyfin and Emby share the MediaBrowser REST API; the differences handled here are the
 * authorisation header and product detection. Playback uses direct streaming (`static=true`);
 * server-side transcoding negotiation is Phase 5.
 */
class JellyfinClient(
    private val http: OkHttpClient,
    private val sourceId: Long,
    baseUrl: String,
    private val flavor: JellyfinFlavor,
    private val deviceId: String,
    private val token: String? = null,
    private val userId: String? = null,
) : MediaServerClient {

    private val base: HttpUrl = normalizeBase(baseUrl)

    private fun authValue(withToken: Boolean) = buildString {
        append("""MediaBrowser Client="MagStrem AI", Device="Android TV", DeviceId="$deviceId", Version="0.3.0"""")
        if (withToken && token != null) append(""", Token="$token"""")
    }

    private fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).header("Accept", "application/json").apply {
        when (flavor) {
            JellyfinFlavor.JELLYFIN -> header("Authorization", authValue(withToken = true))
            JellyfinFlavor.EMBY -> {
                header("X-Emby-Authorization", authValue(withToken = false))
                token?.let { header("X-Emby-Token", it) }
            }
        }
    }

    private fun url(path: String, params: Map<String, String?> = emptyMap()): HttpUrl =
        base.newBuilder().addPathSegments(path.trimStart('/')).apply { params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) } }.build()

    private fun get(path: String, params: Map<String, String?> = emptyMap()): JsonObject =
        http.call(request(url(path, params)).build()).objOrNull() ?: JsonObject(emptyMap())

    private val uid: String get() = userId ?: throw MediaServerException("Not signed in", MediaServerException.Kind.AUTH)

    fun identity(): ServerIdentity {
        val o = get("System/Info/Public")
        val product = o.str("ProductName").orEmpty()
        val f = if (product.contains("Emby", ignoreCase = true)) JellyfinFlavor.EMBY else JellyfinFlavor.JELLYFIN
        return ServerIdentity(o.str("ServerName"), o.str("Version"), f)
    }

    fun login(username: String, password: String): JellyfinLogin {
        val body = buildJsonObject { put("Username", username); put("Pw", password) }.toString()
        val o = http.call(request(url("Users/AuthenticateByName")).post(jsonBody(body)).build()).objOrNull()
            ?: throw MediaServerException("Unexpected login response", MediaServerException.Kind.MALFORMED)
        val tokenValue = o.str("AccessToken") ?: throw MediaServerException("Login rejected", MediaServerException.Kind.AUTH)
        val user = o.obj("User")?.str("Id") ?: throw MediaServerException("Login response without user", MediaServerException.Kind.MALFORMED)
        return JellyfinLogin(tokenValue, user, o.obj("SessionInfo")?.str("ServerName"))
    }

    override fun libraries(): List<MediaLibrary> = get("Users/$uid/Views").arr("Items").mapNotNull { it.objOrNull() }.mapNotNull { v ->
        val kind = when (v.str("CollectionType")) {
            "movies" -> MediaType.MOVIE
            "tvshows" -> MediaType.SERIES
            "homevideos", "mixed", null -> MediaType.FOLDER
            else -> return@mapNotNull null // music, books, live tv, playlists: not video libraries
        }
        MediaLibrary(sourceId, v.str("Id") ?: return@mapNotNull null, v.str("Name") ?: "Library", kind)
    }

    override fun items(libraryId: String, offset: Int, limit: Int): MediaPage {
        val o = get(
            "Users/$uid/Items",
            mapOf(
                "ParentId" to libraryId, "Recursive" to "true", "IncludeItemTypes" to "Movie,Series,Video",
                "SortBy" to "SortName", "SortOrder" to "Ascending", "StartIndex" to "$offset", "Limit" to "$limit",
                "Fields" to FIELDS, "EnableImageTypes" to "Primary,Backdrop",
            ),
        )
        val items = o.arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }
        val total = o.int("TotalRecordCount") ?: items.size
        return MediaPage(items, total, (offset + items.size).takeIf { it < total && items.isNotEmpty() })
    }

    override fun children(item: MediaItem): List<MediaItem> = when (item.type) {
        MediaType.SERIES -> get("Shows/${item.key.itemId}/Seasons", mapOf("userId" to uid, "Fields" to FIELDS)).arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }
        MediaType.SEASON -> {
            val seriesId = item.seriesKey?.itemId ?: item.parentKey?.itemId ?: throw MediaServerException("Season without series", MediaServerException.Kind.MALFORMED)
            get("Shows/$seriesId/Episodes", mapOf("seasonId" to item.key.itemId, "userId" to uid, "Fields" to FIELDS)).arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }
        }
        else -> get("Users/$uid/Items", mapOf("ParentId" to item.key.itemId, "Fields" to FIELDS, "SortBy" to "SortName")).arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }
    }

    override fun item(itemId: String): MediaItem = toItem(get("Users/$uid/Items/$itemId", mapOf("Fields" to "$FIELDS,MediaSources,MediaStreams")))
        ?: throw MediaServerException("Unknown item", MediaServerException.Kind.MALFORMED)

    override fun search(query: String, limit: Int): List<MediaItem> = get(
        "Users/$uid/Items",
        mapOf("SearchTerm" to query, "Recursive" to "true", "IncludeItemTypes" to "Movie,Series,Episode", "Limit" to "$limit", "Fields" to FIELDS),
    ).arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }

    /** Jellyfin/Emby "Upcoming": future episodes of series in the library (needs the server's guide data). */
    override fun upcoming(limit: Int): List<MediaItem> = get(
        "Shows/Upcoming",
        mapOf("UserId" to uid, "Limit" to "$limit", "Fields" to "$FIELDS,PremiereDate", "EnableImageTypes" to "Primary,Backdrop,Thumb"),
    ).arr("Items").mapNotNull { it.objOrNull()?.let(::toItem) }

    override fun recentlyAdded(limit: Int): List<MediaItem> {
        val el = http.call(request(url("Users/$uid/Items/Latest", mapOf("Limit" to "$limit", "Fields" to FIELDS))).build())
        return (el as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it.objOrNull()?.let(::toItem) }
    }

    /**
     * The server's own trailer files (LocalTrailers, played here like any file of the server) and the YouTube trailers
     * it lists (RemoteTrailers, handed to the YouTube app).
     */
    override fun trailers(item: MediaItem): List<com.magstrem.core.model.Trailer> {
        val t = token ?: return emptyList()
        val local = runCatching {
            (http.call(request(url("Users/$uid/Items/${item.key.itemId}/LocalTrailers")).build()) as? kotlinx.serialization.json.JsonArray).orEmpty()
                .mapNotNull { it.objOrNull() }.mapNotNull { o ->
                    val id = o.str("Id") ?: return@mapNotNull null
                    com.magstrem.core.model.Trailer(o.str("Name") ?: "Trailer", "Jellyfin", url = url("Videos/$id/stream", mapOf("static" to "true", "api_key" to t, "DeviceId" to deviceId)).toString())
                }
        }.getOrDefault(emptyList())
        val remote = runCatching {
            get("Users/$uid/Items/${item.key.itemId}", mapOf("Fields" to "RemoteTrailers")).arr("RemoteTrailers").mapNotNull { it.objOrNull() }.mapNotNull { o ->
                com.magstrem.core.model.Trailer.youtubeIdOf(o.str("Url"))?.let { com.magstrem.core.model.Trailer(o.str("Name") ?: "Trailer", "Jellyfin", youtubeId = it) }
            }
        }.getOrDefault(emptyList())
        return local + remote
    }

    override fun stream(item: MediaItem): StreamInfo {
        val t = token ?: throw MediaServerException("Not signed in", MediaServerException.Kind.AUTH)
        val u = url("Videos/${item.key.itemId}/stream", mapOf("static" to "true", "api_key" to t, "DeviceId" to deviceId))
        // Subtitles are a bonus: a server that refuses the detail call still plays the file.
        val subs = runCatching { subtitles(item.key.itemId, t) }.getOrDefault(emptyList())
        return StreamInfo(u.toString(), durationMs = item.runtimeMs, subtitles = subs)
    }

    /**
     * Text subtitle streams as WebVTT (the server converts SRT/ASS). External files are offered as extra
     * tracks; embedded text tracks become AutoSync references. Image subtitles (PGS/VobSub) cannot be
     * converted to text and are left to the player's own handling of the container.
     */
    internal fun subtitles(itemId: String, t: String): List<ExternalSubtitle> {
        val source = get("Users/$uid/Items/$itemId", mapOf("Fields" to "MediaSources,MediaStreams")).arr("MediaSources").firstOrNull()?.objOrNull()
            ?: return emptyList()
        val sourceId = source.str("Id") ?: itemId
        return source.arr("MediaStreams").mapNotNull { it.objOrNull() }
            .filter { it.str("Type") == "Subtitle" && it.bool("IsTextSubtitleStream") == true }
            .mapNotNull { s ->
                val index = s.int("Index") ?: return@mapNotNull null
                val external = s.bool("IsExternal") == true
                ExternalSubtitle(
                    url = url("Videos/$itemId/$sourceId/Subtitles/$index/Stream.vtt", mapOf("api_key" to t)).toString(),
                    mimeType = ExternalSubtitle.MIME_VTT,
                    language = s.str("Language"),
                    label = s.str("DisplayTitle") ?: s.str("Title") ?: s.str("Language") ?: "Subtitle $index",
                    embeddedCopy = !external,
                )
            }
    }

    /** Jellyfin/Emby dynamic HLS: H.264 + AAC that every Android TV decodes; seeking restarts the encode. */
    override fun transcode(item: MediaItem): StreamInfo {
        val t = token ?: throw MediaServerException("Not signed in", MediaServerException.Kind.AUTH)
        val u = url(
            "Videos/${item.key.itemId}/master.m3u8",
            mapOf(
                "MediaSourceId" to item.key.itemId, "api_key" to t, "DeviceId" to deviceId,
                "PlaySessionId" to java.util.UUID.randomUUID().toString().replace("-", ""),
                "VideoCodec" to "h264", "AudioCodec" to "aac", "TranscodingMaxAudioChannels" to "6",
                "MaxStreamingBitrate" to "20000000", "SegmentContainer" to "ts", "BreakOnNonKeyFrames" to "true",
            ),
        )
        return StreamInfo(u.toString(), durationMs = item.runtimeMs)
    }

    override fun report(item: MediaItem, state: PlaybackState, positionMs: Long, durationMs: Long?) {
        val path = when (state) {
            PlaybackState.STARTED -> "Sessions/Playing"
            PlaybackState.PROGRESS, PlaybackState.PAUSED -> "Sessions/Playing/Progress"
            PlaybackState.STOPPED -> "Sessions/Playing/Stopped"
        }
        val body = buildJsonObject {
            put("ItemId", item.key.itemId)
            put("PositionTicks", positionMs * TICKS_PER_MS)
            put("IsPaused", state == PlaybackState.PAUSED)
            put("PlayMethod", "DirectStream")
            put("CanSeek", true)
        }.toString()
        http.call(request(url(path)).post(jsonBody(body)).build())
    }

    private fun image(id: String, type: String, tag: String?, maxHeight: Int): String? =
        tag?.let { url("Items/$id/Images/$type", mapOf("tag" to it, "maxHeight" to "$maxHeight", "quality" to "90")).toString() }

    private fun toItem(o: JsonObject): MediaItem? {
        val id = o.str("Id") ?: return null
        val type = when (o.str("Type")) {
            "Movie" -> MediaType.MOVIE
            "Series" -> MediaType.SERIES
            "Season" -> MediaType.SEASON
            "Episode" -> MediaType.EPISODE
            "Video" -> MediaType.VIDEO
            "Folder", "CollectionFolder", "BoxSet" -> MediaType.FOLDER
            else -> return null
        }
        val ud = o.obj("UserData")
        val providers = o.obj("ProviderIds")
        val seriesId = o.str("SeriesId")
        val primaryTag = o.obj("ImageTags")?.str("Primary")
        val backdropTag = (o["BackdropImageTags"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        val poster = image(id, "Primary", primaryTag, 600)
            ?: seriesId?.let { sid -> image(sid, "Primary", o.str("SeriesPrimaryImageTag"), 600) }
        val backdrop = image(id, "Backdrop/0", backdropTag, 1080)
            ?: o.str("ParentBackdropItemId")?.let { pid -> image(pid, "Backdrop/0", (o["ParentBackdropImageTags"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }, 1080) }
        return MediaItem(
            contentType = com.magstrem.core.model.VodContentClassifier.classify(
                com.magstrem.core.model.VodRaw(com.magstrem.core.model.VodSourceKind.JELLYFIN, o.str("Name").orEmpty(), declaredType = o.str("Type"), sourceKey = sourceId.toString()),
            ).type,
            key = MediaKey(sourceId, id),
            type = type,
            title = o.str("Name") ?: "Untitled",
            premiereAt = o.str("PremiereDate")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() },
            quality = o.arr("MediaSources").firstOrNull()?.objOrNull().let { src ->
                QualityInfo.jellyfin(src?.arr("MediaStreams").orEmpty().mapNotNull { it.objOrNull() }, src)
            },
            year = o.int("ProductionYear"),
            overview = o.str("Overview"),
            posterUrl = poster,
            backdropUrl = backdrop,
            runtimeMs = o.long("RunTimeTicks")?.div(TICKS_PER_MS),
            genres = o.arr("Genres").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
            serverRating = o.dbl("CommunityRating"),
            contentRating = o.str("OfficialRating"),
            tmdbId = providers?.str("Tmdb")?.toLongOrNull(),
            imdbId = providers?.str("Imdb"),
            parentKey = (o.str("SeasonId") ?: o.str("ParentId"))?.let { MediaKey(sourceId, it) },
            seriesKey = seriesId?.let { MediaKey(sourceId, it) },
            seriesTitle = o.str("SeriesName"),
            seasonNumber = if (type == MediaType.SEASON) o.int("IndexNumber") else o.int("ParentIndexNumber"),
            episodeNumber = if (type == MediaType.EPISODE) o.int("IndexNumber") else null,
            serverPositionMs = ud?.long("PlaybackPositionTicks")?.div(TICKS_PER_MS)?.takeIf { it > 0 },
            serverPlayedAt = ud?.str("LastPlayedDate")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
            serverCompleted = ud?.bool("Played") == true,
        )
    }

    companion object {
        const val TICKS_PER_MS = 10_000L
        private const val FIELDS = "Overview,Genres,ProviderIds,ProductionYear,OfficialRating,CommunityRating,RunTimeTicks,ParentId"

        fun normalizeBase(raw: String): HttpUrl {
            val v = raw.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
            val url = v.toHttpUrlOrNull() ?: throw MediaServerException("Invalid server address", MediaServerException.Kind.UNREACHABLE)
            return url.newBuilder().query(null).build().let { if (it.encodedPath.endsWith("/")) it else it.newBuilder().addPathSegment("").build() }
        }
    }
}
