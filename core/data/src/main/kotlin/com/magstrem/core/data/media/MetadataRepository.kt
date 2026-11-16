package com.magstrem.core.data.media

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.MetadataCacheDao
import com.magstrem.core.database.MetadataCacheEntity
import com.magstrem.core.datastore.SecretStore
import com.magstrem.core.model.MediaDetails
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.Rating
import com.magstrem.core.model.RatingSource
import com.magstrem.data.metadata.MetadataException
import com.magstrem.data.metadata.MetadataMatcher
import com.magstrem.data.metadata.OmdbClient
import com.magstrem.data.metadata.RatingDto
import com.magstrem.data.metadata.TitleCleaner
import com.magstrem.data.metadata.TitleDto
import com.magstrem.data.metadata.TmdbClient
import com.magstrem.data.metadata.TmdbDetails
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class MetadataEndpoints(
    val tmdbApi: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
    val tmdbImages: String = "https://image.tmdb.org/t/p/",
    val omdbApi: HttpUrl = "https://www.omdbapi.com/".toHttpUrl(),
)

data class MetadataKeys(val hasTmdb: Boolean, val hasOmdb: Boolean, val lastError: String? = null)

/**
 * Enriches items with TMDB details and OMDb ratings using keys the user enters. Results are cached in
 * Room (details 7 days, ratings 3 days, title matches 30 days; negative matches 2 days) so browsing does
 * not hammer the APIs. Without keys, details come from the source alone and nothing is invented.
 */
@Singleton
class MetadataRepository @Inject constructor(
    private val http: OkHttpClient,
    private val secrets: SecretStore,
    private val cache: MetadataCacheDao,
    private val endpoints: MetadataEndpoints,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _keys = MutableStateFlow(MetadataKeys(false, false))
    val keys: StateFlow<MetadataKeys> = _keys.asStateFlow()

    suspend fun refreshKeyState() = withContext(io) {
        _keys.value = _keys.value.copy(hasTmdb = secrets.get(TMDB_KEY) != null, hasOmdb = secrets.get(OMDB_KEY) != null)
    }

    suspend fun setKeys(tmdb: String?, omdb: String?) = withContext(io) {
        tmdb?.trim()?.let { if (it.isEmpty()) secrets.remove(TMDB_KEY) else secrets.put(TMDB_KEY, it) }
        omdb?.trim()?.let { if (it.isEmpty()) secrets.remove(OMDB_KEY) else secrets.put(OMDB_KEY, it) }
        _keys.value = MetadataKeys(secrets.get(TMDB_KEY) != null, secrets.get(OMDB_KEY) != null)
    }

    suspend fun details(item: MediaItem): MediaDetails = withContext(io) {
        val base = MediaDetails(item = item, ratings = listOfNotNull(item.serverRating?.takeIf { it > 0 }?.let { serverRating(it) }), metadataSource = null)
        val tmdb = tmdbClient() ?: return@withContext base
        try {
            val isTv = item.type == MediaType.SERIES || item.type == MediaType.SEASON || item.type == MediaType.EPISODE
            val tmdbId = resolveTmdbId(tmdb, item, isTv) ?: return@withContext base
            val d = cached("tmdb:${if (isTv) "tv" else "movie"}:$tmdbId:${language()}", DETAILS_TTL, TmdbDetails.serializer().nullable) {
                tmdb.details(tmdbId, isTv)
            } ?: return@withContext base
            val imdb = item.imdbId ?: d.imdbId
            val omdbRatings = imdb?.let { ratings(it) }.orEmpty()
            val ratings = buildList {
                addAll(omdbRatings)
                d.voteAverage?.let { add(Rating(RatingSource.TMDB, "%.1f/10".format(Locale.US, it), (it * 10).toInt())) }
                addAll(base.ratings)
            }
            _keys.value = _keys.value.copy(lastError = null)
            MediaDetails(
                item = item.copy(
                    overview = item.overview ?: d.overview,
                    posterUrl = item.posterUrl ?: d.posterUrl,
                    backdropUrl = item.backdropUrl ?: d.backdropUrl,
                    year = item.year ?: d.year,
                    runtimeMs = item.runtimeMs ?: d.runtimeMinutes?.let { it * 60_000L },
                    genres = item.genres.ifEmpty { d.genres },
                    contentRating = item.contentRating ?: d.certification,
                    tmdbId = tmdbId,
                    imdbId = imdb,
                ),
                ratings = ratings,
                cast = d.cast.map { it.toModel() },
                directors = d.directors.map { it.toModel() },
                writers = d.writers.map { it.toModel() },
                similar = d.similar.map { it.toModel() },
                tagline = d.tagline,
                releaseDate = d.releaseDate,
                metadataSource = "TMDB",
                studioName = d.studioName,
                studioLogoUrl = d.studioLogoUrl,
            )
        } catch (e: MetadataException) {
            Log.w(TAG, "metadata unavailable: ${e.kind}")
            _keys.value = _keys.value.copy(lastError = e.message)
            base
        } catch (e: java.io.IOException) {
            base // offline: show what the source provided
        }
    }

    private suspend fun ratings(imdbId: String): List<Rating> {
        val key = secrets.get(OMDB_KEY) ?: return emptyList()
        val list = cached("omdb:$imdbId", RATINGS_TTL, ListSerializer(RatingDto.serializer()).nullable) {
            runCatching { OmdbClient(http, key, endpoints.omdbApi).ratings(imdbId) }.getOrElse { e ->
                if (e is MetadataException && e.kind == MetadataException.Kind.INVALID_KEY) throw e
                emptyList()
            }
        }
        return list.orEmpty().map { it.toModel() }
    }

    /** A person's films and series from TMDB (cached a day); empty without a TMDB key. */
    suspend fun personCredits(personId: Long): List<com.magstrem.core.model.MetadataTitle> = withContext(io) {
        val tmdb = tmdbClient() ?: return@withContext emptyList()
        runCatching {
            cached("person:$personId:${language()}", DETAILS_TTL, kotlinx.serialization.builtins.ListSerializer(TitleDto.serializer()).nullable) { tmdb.personCredits(personId) }
        }.getOrNull().orEmpty().map { it.toModel() }
    }

    private suspend fun resolveTmdbId(tmdb: TmdbClient, item: MediaItem, isTv: Boolean): Long? {
        // Episodes/seasons: the series carries the identity.
        if (item.tmdbId != null && item.type != MediaType.EPISODE && item.type != MediaType.SEASON) return item.tmdbId
        item.imdbId?.takeIf { item.type != MediaType.EPISODE }?.let { imdb ->
            cached("find:$imdb", MATCH_TTL, TitleDto.serializer().nullable) { tmdb.findByImdb(imdb) }?.let { return it.tmdbId }
        }
        val title = if (item.type == MediaType.EPISODE || item.type == MediaType.SEASON) item.seriesTitle ?: return null else item.title
        val clean = TitleCleaner.clean(title).let { if (item.year != null && it.year == null) it.copy(year = item.year) else it }
        val cacheKey = "match:${if (isTv) "tv" else "movie"}:${clean.title.lowercase()}:${clean.year}"
        val hit = cachedOrNegative(cacheKey) {
            val results = if (isTv) tmdb.searchTv(clean.title, clean.year) else tmdb.searchMovie(clean.title, clean.year)
            MetadataMatcher.best(clean, results)
        }
        return hit?.tmdbId
    }

    /** Like [cached], but also remembers "no match" for a short time to avoid repeated searches. */
    private suspend fun cachedOrNegative(key: String, load: () -> TitleDto?): TitleDto? {
        cache.get(key)?.let { e ->
            val age = System.currentTimeMillis() - e.fetchedAt
            if (e.json == NEGATIVE && age < NEGATIVE_TTL) return null
            if (e.json != NEGATIVE && age < MATCH_TTL) return json.decodeFromString(TitleDto.serializer(), e.json)
        }
        val v = load()
        cache.put(MetadataCacheEntity(key, v?.let { json.encodeToString(TitleDto.serializer(), it) } ?: NEGATIVE, System.currentTimeMillis()))
        return v
    }

    private suspend fun <T : Any> cached(key: String, ttl: Long, serializer: kotlinx.serialization.KSerializer<T?>, load: () -> T?): T? {
        cache.get(key)?.takeIf { System.currentTimeMillis() - it.fetchedAt < ttl }?.let { return json.decodeFromString(serializer, it.json) }
        val v = load() ?: return null
        cache.put(MetadataCacheEntity(key, json.encodeToString(serializer, v), System.currentTimeMillis()))
        return v
    }

    private suspend fun tmdbClient(): TmdbClient? =
        secrets.get(TMDB_KEY)?.let { TmdbClient(http, it, language(), endpoints.tmdbApi, endpoints.tmdbImages) }

    private fun language() = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }

    private fun serverRating(v: Double) = Rating(RatingSource.SERVER, "%.1f/10".format(Locale.US, v), (v * 10).toInt())

    private companion object {
        const val TAG = "MagMetadata"
        const val TMDB_KEY = "metadata:tmdb"
        const val OMDB_KEY = "metadata:omdb"
        const val NEGATIVE = "null"
        const val DETAILS_TTL = 7 * 86_400_000L
        const val RATINGS_TTL = 3 * 86_400_000L
        const val MATCH_TTL = 30 * 86_400_000L
        const val NEGATIVE_TTL = 2 * 86_400_000L
    }
}

