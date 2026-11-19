package com.magstrem.core.data.highlights

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.sports.SportsRepository
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.MediaLibrary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

enum class HighlightSource(val badge: String) { YOUTUBE("YouTube"), ADDON("Add-on") }

/** How a highlight plays: a YouTube video (opened in the YouTube app) or an add-on title (in the app's player). */
sealed interface HighlightPlayback {
    data class YouTube(val videoId: String) : HighlightPlayback
    /** [key]: the encoded media key of the add-on title. */
    data class Media(val key: String) : HighlightPlayback
}

data class HighlightItem(
    val id: String,
    val title: String,
    val source: HighlightSource,
    /** The YouTube channel, or the add-on's name. */
    val sourceName: String,
    val imageUrl: String?,
    /** When it was published, when the source says; items without a date come after dated ones. */
    val publishedAt: Long?,
    val playback: HighlightPlayback,
)

/** Where a highlight is played. The app never plays YouTube itself (no web view, no YouTube player in the app). */
object PlaybackRouter {
    sealed interface Route {
        data class OpenYouTubeApp(val videoId: String) : Route
        data class PlayInPlayer(val mediaKey: String) : Route
    }

    fun route(item: HighlightItem): Route = when (val p = item.playback) {
        is HighlightPlayback.YouTube -> Route.OpenYouTubeApp(p.videoId)
        is HighlightPlayback.Media -> Route.PlayInPlayer(p.key)
    }
}

/** Pure rules (unit-tested): which add-on catalogs hold sports replays, the YouTube answer, and the merged order. */
object Highlights {
    private val SPORTS_WORDS = Regex("""(?i)\b(highlights?|replays?|sports?|football|soccer|nba|nfl|nhl|mlb|ufc|f1|formula 1|rugby|cricket|tennis|boxing)\b""")

    fun isSportsCatalog(lib: MediaLibrary): Boolean = SPORTS_WORDS.containsMatchIn(lib.name) || SPORTS_WORDS.containsMatchIn(lib.id.replace('_', ' ').replace('-', ' '))

    /** Newest first; undated items after the dated ones, in the order they came. */
    fun merge(vararg lists: List<HighlightItem>): List<HighlightItem> =
        lists.toList().flatten().distinctBy { it.id }.sortedWith(compareBy<HighlightItem> { it.publishedAt == null }.thenByDescending { it.publishedAt ?: 0 })

    /** "Detroit Pistons vs Los Angeles Lakers highlights": what is searched for a finished game. */
    fun query(f: Fixture): String = "${f.home.name} vs ${f.away.name} highlights"

    private val json = Json { ignoreUnknownKeys = true }

    /** A YouTube Data API v3 search answer (`search?part=snippet&type=video`) as highlight items. */
    fun parseYouTube(body: String): List<HighlightItem> {
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val items = o["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { e ->
            val it = e as? JsonObject ?: return@mapNotNull null
            val id = ((it["id"] as? JsonObject)?.get("videoId"))?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (!id.matches(Regex("[A-Za-z0-9_-]{6,20}"))) return@mapNotNull null
            val sn = it["snippet"] as? JsonObject ?: return@mapNotNull null
            val title = sn["title"]?.jsonPrimitive?.contentOrNull?.let(::unescape) ?: return@mapNotNull null
            val thumbs = sn["thumbnails"] as? JsonObject
            val image = listOf("high", "medium", "default").firstNotNullOfOrNull { k -> ((thumbs?.get(k) as? JsonObject)?.get("url"))?.jsonPrimitive?.contentOrNull }
            HighlightItem(
                id = "yt:$id", title = title, source = HighlightSource.YOUTUBE,
                sourceName = sn["channelTitle"]?.jsonPrimitive?.contentOrNull ?: "YouTube", imageUrl = image?.takeIf { u -> u.startsWith("https://") },
                publishedAt = sn["publishedAt"]?.jsonPrimitive?.contentOrNull?.let { t -> runCatching { Instant.parse(t).toEpochMilli() }.getOrNull() },
                playback = HighlightPlayback.YouTube(id),
            )
        }
    }

    /** YouTube's titles come HTML-escaped ("&amp;", "&#39;"). */
    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
}

/**
 * One list of sports highlights from two places: YouTube (the viewer's own YouTube Data API key, from the key vault;
 * nothing without one) for today's and yesterday's finished games, and the viewer's Stremio add-ons' sports and replay
 * catalogs. Either source failing (no key, quota, an add-on offline) leaves the other's items; nothing throws.
 */
@Singleton
class HighlightsRepository @Inject constructor(
    private val http: OkHttpClient,
    private val vault: ByokCredentialStore,
    private val sports: SportsRepository,
    private val library: LibraryRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    @Volatile private var cached: Pair<Long, List<HighlightItem>>? = null
    var searchEndpoint: HttpUrl = "https://www.googleapis.com/youtube/v3/search".toHttpUrl()

    suspend fun highlights(now: Long = System.currentTimeMillis()): List<HighlightItem> = withContext(io) {
        // YouTube search costs 100 units of the viewer's daily quota each: the answer is kept for half an hour.
        cached?.takeIf { now - it.first < CACHE_MS }?.let { return@withContext it.second }
        val merged = coroutineScope {
            val yt = async { runCatching { youtube() }.getOrDefault(emptyList()) }
            val addons = async { runCatching { addonItems() }.getOrDefault(emptyList()) }
            Highlights.merge(yt.await(), addons.await())
        }
        cached = now to merged
        merged
    }

    fun hasYouTubeKey(): Boolean = vault.youtubeKey() != null

    private suspend fun youtube(): List<HighlightItem> {
        val key = vault.youtubeKey() ?: return emptyList()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val finished = (sports.fixtures(today, zone) + sports.fixtures(today.minusDays(1), zone))
            .filter { it.status == MatchStatus.FINISHED }.sortedByDescending { it.startMillis }.take(MAX_GAMES)
        return finished.flatMap { f ->
            val url = searchEndpoint.newBuilder()
                .addQueryParameter("part", "snippet").addQueryParameter("type", "video").addQueryParameter("maxResults", "2")
                .addQueryParameter("order", "relevance").addQueryParameter("q", Highlights.query(f))
                .addQueryParameter("publishedAfter", Instant.ofEpochMilli(f.startMillis).toString())
                .addQueryParameter("key", key).build()
            runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) Highlights.parseYouTube(r.body.string()) else emptyList() }
            }.getOrDefault(emptyList())
        }
    }

    private suspend fun addonItems(): List<HighlightItem> = coroutineScope {
        library.orderedAddons().flatMap { src ->
            runCatching { library.libraries(src.id) }.getOrDefault(emptyList()).filter(Highlights::isSportsCatalog).map { lib -> src to lib }
        }.take(MAX_CATALOGS).map { (src, lib) ->
            async {
                runCatching { library.catalogPage(src.id, lib.id, 0).items }.getOrDefault(emptyList()).take(12).map { m ->
                    HighlightItem(
                        id = "addon:${m.key.encode()}", title = m.title, source = HighlightSource.ADDON, sourceName = src.name,
                        imageUrl = m.backdropUrl ?: m.posterUrl, publishedAt = null, playback = HighlightPlayback.Media(m.key.encode()),
                    )
                }
            }
        }.awaitAll().flatten()
    }

    private companion object {
        const val CACHE_MS = 30 * 60_000L
        const val MAX_GAMES = 5
        const val MAX_CATALOGS = 4
    }
}
