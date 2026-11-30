package com.magstrem.data.mediaservers

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaLibrary
import com.magstrem.core.model.MediaType
import com.magstrem.data.xtream.XtreamClient
import com.magstrem.data.xtream.XtreamCredentials
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Xtream Codes movies and series exposed through the common media contract.
 *
 * Item ids encode what the URL builder needs: `m<id>.<ext>` movie, `s<id>` series,
 * `s<id>/<season>` season, `e<id>.<ext>` episode. Categories are libraries; a category list is fetched
 * once and paged in memory (panels have no server-side paging).
 */
class XtreamVodClient(
    private val xtream: XtreamClient,
    private val sourceId: Long,
    private val creds: XtreamCredentials,
) : MediaServerClient {
    override val allowsParallelReads: Boolean get() = false


    private val categoryCache = object : LinkedHashMap<String, List<MediaItem>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MediaItem>>?) = size > 6
    }

    override fun libraries(): List<MediaLibrary> {
        fun cats(action: String, kind: MediaType, prefix: String) = array(xtream.action(creds, action)).mapNotNull { o ->
            val id = o.str("category_id") ?: return@mapNotNull null
            MediaLibrary(sourceId, "$prefix$id", o.str("category_name") ?: id, kind)
        }
        return cats("get_vod_categories", MediaType.MOVIE, "vod:") + cats("get_series_categories", MediaType.SERIES, "series:")
    }

    override fun items(libraryId: String, offset: Int, limit: Int): MediaPage {
        val all = synchronized(categoryCache) { categoryCache[libraryId] } ?: load(libraryId).also { synchronized(categoryCache) { categoryCache[libraryId] = it } }
        val slice = all.drop(offset).take(limit)
        val next = offset + slice.size
        return MediaPage(slice, all.size, next.takeIf { it < all.size })
    }

    private fun load(libraryId: String): List<MediaItem> = when {
        libraryId.startsWith("vod:") -> array(xtream.action(creds, "get_vod_streams", mapOf("category_id" to libraryId.removePrefix("vod:")))).mapNotNull(::movie)
        libraryId.startsWith("series:") -> array(xtream.action(creds, "get_series", mapOf("category_id" to libraryId.removePrefix("series:")))).mapNotNull(::series)
        else -> throw MediaServerException("Unknown library", MediaServerException.Kind.NOT_FOUND)
    }

    override fun children(item: MediaItem): List<MediaItem> {
        val id = item.key.itemId
        return when (item.type) {
            MediaType.SERIES -> seriesInfo(id.removePrefix("s")).let { (info, episodes) ->
                episodes.keys.sortedBy { it.toIntOrNull() ?: 0 }.map { season ->
                    MediaItem(
                        key = MediaKey(sourceId, "$id/$season"), type = MediaType.SEASON, title = "Season $season",
                        posterUrl = item.posterUrl, backdropUrl = item.backdropUrl, parentKey = item.key, seriesKey = item.key,
                        seriesTitle = item.title, seasonNumber = season.toIntOrNull(), overview = info?.str("plot"),
                    )
                }
            }
            MediaType.SEASON -> {
                val seriesId = id.substringBefore('/').removePrefix("s")
                val season = id.substringAfter('/')
                val (_, episodes) = seriesInfo(seriesId)
                episodes[season].orEmpty().mapNotNull { ep -> episode(ep, item) }
            }
            else -> emptyList()
        }
    }

    override fun item(itemId: String): MediaItem = when {
        itemId.startsWith("m") -> {
            val streamId = itemId.removePrefix("m").substringBefore('.')
            val root = xtream.action(creds, "get_vod_info", mapOf("vod_id" to streamId)) as? JsonObject
                ?: throw MediaServerException("Unknown movie", MediaServerException.Kind.NOT_FOUND)
            val info = root.obj("info")
            val data = root.obj("movie_data")
            val ext = data?.str("container_extension") ?: itemId.substringAfter('.', "mp4")
            MediaItem(
                key = MediaKey(sourceId, "m$streamId.$ext"), type = MediaType.MOVIE,
                title = data?.str("name") ?: info?.str("name") ?: "Movie",
                year = (info?.str("releasedate") ?: info?.str("release_date"))?.take(4)?.toIntOrNull(),
                overview = info?.str("plot") ?: info?.str("description"),
                posterUrl = info?.str("movie_image") ?: info?.str("cover_big"),
                backdropUrl = backdrop(info),
                runtimeMs = info?.long("duration_secs")?.times(1000),
                genres = info?.str("genre")?.split(',', '/')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                serverRating = info?.dbl("rating"),
                tmdbId = (info?.str("tmdb_id") ?: info?.str("tmdb"))?.toLongOrNull()?.takeIf { it > 0 },
            )
        }
        itemId.startsWith("s") && '/' !in itemId -> {
            val (info, _) = seriesInfo(itemId.removePrefix("s"))
            info?.let { series(JsonObject(it + ("series_id" to JsonPrimitive(itemId.removePrefix("s"))))) } ?: throw MediaServerException("Unknown series", MediaServerException.Kind.NOT_FOUND)
        }
        else -> throw MediaServerException("Item cannot be loaded directly", MediaServerException.Kind.NOT_FOUND)
    }

    // Panels have no "latest" endpoint. The full film and series lists carry the date each was added
    // ("added", "last_modified", Unix seconds); they are streamed once and only the newest few kept, then
    // remembered for half an hour.
    private val recentCache = HashMap<MediaType, Pair<Long, List<MediaItem>>>()
    /** When the full list of a type last came back empty or failed (guarded by [recentCache]). */
    private val fullListUnusable = HashMap<MediaType, Long>()

    override fun recentlyAdded(limit: Int): List<MediaItem> {
        val movies = recentlyAdded(limit, MediaType.MOVIE)
        val series = recentlyAdded(limit, MediaType.SERIES)
        return (movies.zip(series) { a, b -> listOf(a, b) }.flatten() + movies.drop(series.size) + series.drop(movies.size)).take(limit)
    }

    override fun recentlyAdded(limit: Int, type: MediaType): List<MediaItem> {
        synchronized(recentCache) {
            // Kept lists hold RECENT_KEEP titles, or every title when the catalogue is smaller: either answers any
            // request up to that size.
            recentCache[type]?.let { (at, list) -> if (System.currentTimeMillis() - at < RECENT_TTL_MS && limit <= RECENT_KEEP) return list.take(limit) }
        }
        val keep = maxOf(limit, RECENT_KEEP)
        val newest = java.util.PriorityQueue<Pair<Long, MediaItem>>(keep + 1, compareBy { it.first })
        val (action, dateKey) = if (type == MediaType.SERIES) "get_series" to "last_modified" else "get_vod_streams" to "added"
        val consume: (JsonObject) -> Unit = { o ->
            val added = o.long(dateKey)
            val item = if (added == null) null else if (type == MediaType.SERIES) series(o) else movie(o)
            if (added != null && item != null) synchronized(newest) {
                newest.add(added to item)
                if (newest.size > keep) newest.poll()
            }
        }
        // Some panels answer the full list empty, or too slowly to finish; they still answer per category. Such a
        // panel is remembered for a while, so the full list is not asked again on every visit.
        val fullListOk = synchronized(recentCache) { fullListUnusable[type]?.let { System.currentTimeMillis() - it > FULL_LIST_RETRY_MS } ?: true }
        val full = if (!fullListOk) 0 else try {
            xtream.actionStream(creds, action, sink = consume)
        } catch (e: java.io.IOException) {
            if (!FullListFallback.worthPerCategory(e)) throw e
            0
        }
        if (full == 0) {
            synchronized(recentCache) { fullListUnusable[type] = System.currentTimeMillis() }
            val catAction = if (type == MediaType.SERIES) "get_series_categories" else "get_vod_categories"
            val ids = runCatching { array(xtream.action(creds, catAction)).mapNotNull { it.str("category_id") } }.getOrDefault(emptyList())
            FullListFallback.perCategory(ids.take(MAX_CATEGORIES)) { id -> runCatching { xtream.actionStream(creds, action, mapOf("category_id" to id), consume) } }
        }
        val list = synchronized(newest) { newest.sortedByDescending { it.first }.map { it.second } }
        synchronized(recentCache) { recentCache[type] = System.currentTimeMillis() to list }
        return list.take(limit)
    }

    /** Panels have no search endpoint: searches the categories already loaded this session. */
    override fun search(query: String, limit: Int): List<MediaItem> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return synchronized(categoryCache) { categoryCache.values.flatten() }.filter { it.title.lowercase().contains(q) }.take(limit)
    }

    override fun stream(item: MediaItem): StreamInfo {
        val id = item.key.itemId
        val ext = id.substringAfter('.', "mp4")
        val numeric = id.drop(1).substringBefore('.').toLong()
        val url = when (item.type) {
            MediaType.MOVIE -> xtream.movieUrl(creds, numeric, ext)
            MediaType.EPISODE -> xtream.episodeUrl(creds, numeric, ext)
            else -> throw MediaServerException("Not playable", MediaServerException.Kind.NOT_FOUND)
        }
        return StreamInfo(url, durationMs = item.runtimeMs)
    }

    private fun movie(o: JsonObject): MediaItem? {
        val id = o.long("stream_id") ?: return null
        val ext = o.str("container_extension") ?: "mp4"
        val name = o.str("name") ?: return null
        return MediaItem(
            key = MediaKey(sourceId, "m$id.$ext"), type = MediaType.MOVIE, title = name,
            contentType = classify("get_vod_streams", name),
            posterUrl = o.str("stream_icon"), serverRating = o.dbl("rating")?.takeIf { it > 0 },
            tmdbId = (o.str("tmdb") ?: o.str("tmdb_id"))?.toLongOrNull()?.takeIf { it > 0 },
            year = o.str("year")?.toIntOrNull(),
        )
    }

    private fun series(o: JsonObject): MediaItem? {
        val id = o.long("series_id") ?: return null
        return MediaItem(
            key = MediaKey(sourceId, "s$id"), type = MediaType.SERIES, title = o.str("name") ?: return null,
            contentType = classify("get_series", o.str("name").orEmpty()),
            year = (o.str("releaseDate") ?: o.str("release_date"))?.take(4)?.toIntOrNull(),
            overview = o.str("plot"), posterUrl = o.str("cover"), backdropUrl = backdrop(o),
            genres = o.str("genre")?.split(',', '/')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            serverRating = o.dbl("rating")?.takeIf { it > 0 },
            tmdbId = (o.str("tmdb") ?: o.str("tmdb_id"))?.toLongOrNull()?.takeIf { it > 0 },
        )
    }

    private fun episode(o: JsonObject, season: MediaItem): MediaItem? {
        val id = o.long("id") ?: return null
        val ext = o.str("container_extension") ?: "mp4"
        val info = o.obj("info")
        return MediaItem(
            key = MediaKey(sourceId, "e$id.$ext"), type = MediaType.EPISODE,
            contentType = classify("get_series_info", o.str("title").orEmpty()),
            title = o.str("title") ?: "Episode ${o.str("episode_num")}",
            overview = info?.str("plot"), posterUrl = info?.str("movie_image") ?: season.posterUrl, backdropUrl = season.backdropUrl,
            runtimeMs = info?.long("duration_secs")?.times(1000), parentKey = season.key, seriesKey = season.seriesKey,
            seriesTitle = season.seriesTitle, seasonNumber = o.int("season") ?: season.seasonNumber, episodeNumber = o.int("episode_num"),
        )
    }

    private fun seriesInfo(seriesId: String): Pair<JsonObject?, Map<String, List<JsonObject>>> {
        val root = xtream.action(creds, "get_series_info", mapOf("series_id" to seriesId)) as? JsonObject
            ?: throw MediaServerException("Unknown series", MediaServerException.Kind.NOT_FOUND)
        // "episodes" is an object keyed by season number on most panels, an array of arrays on some.
        val episodes: Map<String, List<JsonObject>> = when (val e = root["episodes"]) {
            is JsonObject -> e.mapValues { (_, v) -> array(v) }
            is JsonArray -> e.mapNotNull { (it as? JsonArray)?.let(::array) }.filter { it.isNotEmpty() }
                .associateBy({ it.first().str("season") ?: "1" }) { it }
            else -> emptyMap()
        }
        return root.obj("info") to episodes
    }

    private fun backdrop(o: JsonObject?): String? = when (val b = o?.get("backdrop_path")) {
        is JsonArray -> (b.firstOrNull() as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        is JsonPrimitive -> b.content.takeIf { it.isNotBlank() && it != "null" }
        else -> null
    }

    private fun array(e: JsonElement): List<JsonObject> = com.magstrem.data.xtream.xtreamList(e)

    private companion object {
        const val RECENT_TTL_MS = 30 * 60_000L
        const val RECENT_KEEP = 40
        const val FULL_LIST_RETRY_MS = 6 * 60 * 60_000L
        const val MAX_CATEGORIES = 300
    }

    /** Xtream says what a title is by the endpoint it comes from. */
    private fun classify(endpoint: String, title: String) =
        com.magstrem.core.model.VodContentClassifier.classify(
            com.magstrem.core.model.VodRaw(com.magstrem.core.model.VodSourceKind.XTREAM, title, endpoint = endpoint, sourceKey = sourceId.toString()),
        ).type

}

/** Loading a panel's catalogue category by category, for panels whose full list is empty or too slow. */
internal object FullListFallback {
    const val PARALLEL = 3

    /**
     * Whether a failed full list is worth retrying per category: a timeout or a broken/garbled answer is; a refused
     * login or an HTTP error is the same for every category.
     */
    fun worthPerCategory(e: java.io.IOException): Boolean = when (e) {
        is com.magstrem.data.xtream.XtreamException.AuthFailed, is com.magstrem.data.xtream.XtreamException.Http -> false
        is com.magstrem.data.xtream.XtreamException.InvalidServer -> false
        else -> true
    }

    /** Runs [load] for every category id, [PARALLEL] at a time, and waits for all of them. */
    fun perCategory(ids: List<String>, load: (String) -> Unit) {
        if (ids.isEmpty()) return
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(PARALLEL, ids.size))
        try {
            pool.invokeAll(ids.map { id -> java.util.concurrent.Callable { load(id) } })
        } finally {
            pool.shutdownNow()
        }
    }
}
