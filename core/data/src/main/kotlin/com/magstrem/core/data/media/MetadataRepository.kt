package com.magstrem.core.data.media

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.MetadataCacheDao
import com.magstrem.core.database.MetadataCacheEntity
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

/** The answer of a key check. [invalid]: the service refused the key itself (not a network problem). */
data class KeyTestResult(val ok: Boolean, val message: String, val invalid: Boolean = false)

/**
 * Enriches items with TMDB details and OMDb ratings using keys the user enters. Results are cached in
 * Room (details 7 days, ratings 3 days, title matches 30 days; negative matches 2 days) so browsing does
 * not hammer the APIs. Without keys, details come from the source alone and nothing is invented.
 */
@Singleton
class MetadataRepository @Inject constructor(
    private val http: OkHttpClient,
    private val vault: com.magstrem.core.data.ByokCredentialStore,
    private val cache: MetadataCacheDao,
    private val endpoints: MetadataEndpoints,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _keys = MutableStateFlow(MetadataKeys(false, false))
    val keys: StateFlow<MetadataKeys> = _keys.asStateFlow()

    suspend fun refreshKeyState() = withContext(io) {
        vault.awaitLoaded()
        val st = vault.state.value
        _keys.value = _keys.value.copy(hasTmdb = st.isTmdbConfigured, hasOmdb = st.omdbMask != null)
    }

    /**
     * TMDB: a v3 API key or a v4 read-access token (told apart by shape); OMDb: its key. null leaves a key as it
     * is, blank removes it.
     */
    suspend fun setKeys(tmdb: String?, omdb: String?) = withContext(io) {
        tmdb?.trim()?.let { t ->
            when {
                t.isEmpty() -> vault.clearTmdb()
                com.magstrem.data.metadata.TmdbCredential.looksLikeReadToken(t) -> vault.setTmdb(null, t)
                else -> vault.setTmdb(t, null)
            }
        }
        omdb?.let { vault.setOmdb(it.trim().ifEmpty { "" }) }
        refreshKeyState()
    }

    /**
     * Checks TMDB credentials with `GET /configuration`. With [apiKey] or [readToken] given, those are checked and
     * saved only if TMDB accepts them; with neither, the saved ones are checked. The result is remembered as the
     * key's status ("Connected" / "Invalid key").
     */
    suspend fun testTmdb(apiKey: String? = null, readToken: String? = null): KeyTestResult = withContext(io) {
        vault.awaitLoaded()
        val candidate = if (apiKey.isNullOrBlank() && readToken.isNullOrBlank()) vault.tmdbCredential()
            else com.magstrem.data.metadata.TmdbCredential(apiKey?.trim()?.takeIf { it.isNotEmpty() }, readToken?.trim()?.takeIf { it.isNotEmpty() })
        if (candidate == null) return@withContext KeyTestResult(false, "Enter a TMDB API key or read-access token first")
        val saving = !apiKey.isNullOrBlank() || !readToken.isNullOrBlank()
        val result = try {
            TmdbClient(http, { candidate }, language(), endpoints.tmdbApi, endpoints.tmdbImages).validate()
            KeyTestResult(true, "TMDB accepted the key")
        } catch (e: MetadataException) {
            if (e.kind == MetadataException.Kind.INVALID_KEY) KeyTestResult(false, "TMDB refused this key", invalid = true)
            else KeyTestResult(false, "Could not check with TMDB: ${e.message}")
        } catch (e: java.io.IOException) {
            KeyTestResult(false, "Could not reach TMDB (${e.javaClass.simpleName})")
        }
        if (saving && result.ok) vault.setTmdb(candidate.apiKey.orEmpty(), candidate.readToken.orEmpty())
        if (result.ok || result.invalid) {
            if (!saving || result.ok) vault.setTmdbStatus(if (result.ok) com.magstrem.core.data.KeyStatus.CONNECTED else com.magstrem.core.data.KeyStatus.INVALID, result.message)
        }
        refreshKeyState()
        result
    }

    suspend fun details(item: MediaItem): MediaDetails = withContext(io) {
        val base = MediaDetails(item = item, ratings = listOfNotNull(item.serverRating?.takeIf { it > 0 }?.let { serverRating(it) }), metadataSource = null)
        val tmdb = tmdbClient() ?: return@withContext base
        try {
            val isTv = item.type == MediaType.SERIES || item.type == MediaType.SEASON || item.type == MediaType.EPISODE
            val tmdbId = resolveTmdbId(tmdb, item, isTv) ?: return@withContext base
            val d = cached("tmdb3:${if (isTv) "tv" else "movie"}:$tmdbId:${language()}", DETAILS_TTL, TmdbDetails.serializer().nullable) {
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
                studioId = d.studioId,
                genreIds = if (d.isTv) emptyList() else d.genreList.map { it.id to it.name },
                trailers = d.videos.map { com.magstrem.core.model.Trailer(it.name, "TMDB", youtubeId = it.key) },
                logoUrl = d.logoUrl,
                // A series' own network first (its wordmark), else where it streams in the viewer's country.
                watchOn = d.network?.let { com.magstrem.core.model.WatchOn(it.name, it.logoUrl, wordmark = true, fromJustWatch = false) }
                    ?: d.streaming?.let { com.magstrem.core.model.WatchOn(it.name, it.logoUrl, wordmark = false, fromJustWatch = true) },
            )
        } catch (e: MetadataException) {
            Log.w(TAG, "metadata unavailable: ${e.kind}")
            _keys.value = _keys.value.copy(lastError = e.message)
            // A key TMDB refuses shows as "Invalid key" in Settings straight away.
            if (e.kind == MetadataException.Kind.INVALID_KEY) vault.setTmdbStatus(com.magstrem.core.data.KeyStatus.INVALID, "TMDB refused the key")
            base
        } catch (e: java.io.IOException) {
            base // offline: show what the source provided
        }
    }

    private suspend fun ratings(imdbId: String): List<Rating> {
        val key = vault.omdbKey() ?: return emptyList()
        val list = cached("omdb:$imdbId", RATINGS_TTL, ListSerializer(RatingDto.serializer()).nullable) {
            runCatching { OmdbClient(http, key, endpoints.omdbApi).ratings(imdbId) }.getOrElse { e ->
                if (e is MetadataException && e.kind == MetadataException.Kind.INVALID_KEY) throw e
                emptyList()
            }
        }
        return list.orEmpty().map { it.toModel() }
    }

    /** A person's TMDB page (details, portraits, every credit), kept 7 days; null without a key or when TMDB fails. */
    suspend fun person(personId: Long): com.magstrem.data.metadata.PersonDto? = withContext(io) {
        val tmdb = tmdbClient() ?: return@withContext null
        runCatching { cached("person2:$personId:${language()}", DETAILS_TTL, com.magstrem.data.metadata.PersonDto.serializer().nullable) { tmdb.person(personId) } }.getOrNull()
    }

    /** A company's details, kept 7 days. */
    suspend fun company(companyId: Long): com.magstrem.data.metadata.CompanyDto? = withContext(io) {
        val tmdb = tmdbClient() ?: return@withContext null
        runCatching { cached("company:$companyId:${language()}", DETAILS_TTL, com.magstrem.data.metadata.CompanyDto.serializer().nullable) { tmdb.company(companyId) } }.getOrNull()
    }

    /** Popular films (or series) of a company or genre, two pages, kept a day. */
    suspend fun discover(isTv: Boolean, companyId: Long? = null, genreId: Long? = null): List<com.magstrem.core.model.MetadataTitle> = withContext(io) {
        val tmdb = tmdbClient() ?: return@withContext emptyList()
        val key = "discover:${if (isTv) "tv" else "movie"}:c$companyId:g$genreId:${language()}"
        runCatching {
            cached(key, 86_400_000L, kotlinx.serialization.builtins.ListSerializer(TitleDto.serializer()).nullable) {
                (tmdb.discover(isTv, companyId, genreId, 1) + runCatching { tmdb.discover(isTv, companyId, genreId, 2) }.getOrDefault(emptyList())).distinctBy { it.tmdbId }
            }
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

    /**
     * TMDB's trending titles of one kind as (TMDB id, title, year), or null when the viewer has no TMDB key: no
     * source we read says what is trending, so without TMDB there is no Trending row rather than an invented one.
     */
    suspend fun trending(isTv: Boolean): List<VodShelves.Trend>? = withContext(io) {
        val tmdb = tmdbClient() ?: return@withContext null
        runCatching { tmdb.trending(isTv).map { VodShelves.Trend(it.tmdbId, it.title, it.year) } }.getOrNull()
    }

    /** Whether a TMDB credential is set, so an empty answer can say "no key" rather than "nothing there". */
    suspend fun hasTmdbKey(): Boolean { vault.awaitLoaded(); return vault.tmdbCredential() != null }

    /** Null without a TMDB credential: callers then keep the source's own details and artwork, sending nothing. */
    private suspend fun tmdbClient(): TmdbClient? {
        vault.awaitLoaded()
        if (vault.tmdbCredential() == null) return null
        // The credential is read at request time (TmdbAuthInterceptor): a key cleared meanwhile stops requests at once.
        return TmdbClient(http, vault::tmdbCredential, language(), endpoints.tmdbApi, endpoints.tmdbImages)
    }

    private fun language() = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }

    private fun serverRating(v: Double) = Rating(RatingSource.SERVER, "%.1f/10".format(Locale.US, v), (v * 10).toInt())

    private companion object {
        const val TAG = "MagMetadata"
        const val NEGATIVE = "null"
        const val DETAILS_TTL = 7 * 86_400_000L
        const val RATINGS_TTL = 3 * 86_400_000L
        const val MATCH_TTL = 30 * 86_400_000L
        const val NEGATIVE_TTL = 2 * 86_400_000L
    }
}

