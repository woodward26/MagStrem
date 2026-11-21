package com.magstrem.data.metadata

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * TMDB v3 API client. The user supplies their own credential (no key is embedded in the app): a v3 API key
 * (sent as `api_key`) and/or a v4 read-access token (sent as a Bearer header; preferred when both are set).
 * The credential is read at request time by [TmdbAuthInterceptor], so a key added, changed or cleared applies to
 * the next request without rebuilding anything.
 *
 * Blocking: call on an IO dispatcher.
 */
class TmdbClient(
    http: OkHttpClient,
    credentials: () -> TmdbCredential?,
    private val language: String = "en-US",
    private val apiBase: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
    private val imageBase: String = "https://image.tmdb.org/t/p/",
) {
    /** A fixed credential (either kind, told apart by its shape). */
    constructor(
        http: OkHttpClient,
        credential: String,
        language: String = "en-US",
        apiBase: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
        imageBase: String = "https://image.tmdb.org/t/p/",
    ) : this(http, { TmdbCredential.of(credential) }, language, apiBase, imageBase)

    private val http: OkHttpClient = http.newBuilder().addInterceptor(TmdbAuthInterceptor(credentials)).build()
    private val json = Json { ignoreUnknownKeys = true }

    /** Checks the credential with TMDB's cheapest call (`/configuration`); throws [MetadataException] when refused. */
    fun validate() { get("configuration") }

    fun searchMovie(query: String, year: Int?): List<TitleDto> =
        results(get("search/movie") { addQueryParameter("query", query); year?.let { addQueryParameter("year", it.toString()) } }, isTv = false)

    fun searchTv(query: String, year: Int?): List<TitleDto> =
        results(get("search/tv") { addQueryParameter("query", query); year?.let { addQueryParameter("first_air_date_year", it.toString()) } }, isTv = true)

    /** TMDB's trending titles this week (the closest thing to "trending" any of our sources offers). */
    fun trending(isTv: Boolean): List<TitleDto> = results(get(if (isTv) "trending/tv/week" else "trending/movie/week"), isTv)

    /** Resolves an IMDb id (as Jellyfin/Plex often provide) to a TMDB title. */
    fun findByImdb(imdbId: String): TitleDto? {
        val root = get("find/$imdbId") { addQueryParameter("external_source", "imdb_id") }.jsonObject
        root["movie_results"]?.jsonArray?.firstOrNull()?.let { return title(it.jsonObject, false) }
        root["tv_results"]?.jsonArray?.firstOrNull()?.let { return title(it.jsonObject, true) }
        return null
    }

    private fun studio(o: kotlinx.serialization.json.JsonObject, isTv: Boolean): kotlinx.serialization.json.JsonObject? {
        val list = o[if (isTv) "networks" else "production_companies"]?.jsonArray.orEmpty().map { it.jsonObject }
        return list.firstOrNull { it.str("logo_path") != null } ?: list.firstOrNull()
    }

    fun details(tmdbId: Long, isTv: Boolean): TmdbDetails {
        val append = if (isTv) "credits,similar,external_ids,content_ratings,videos" else "credits,similar,external_ids,release_dates,videos"
        val o = get("${if (isTv) "tv" else "movie"}/$tmdbId") {
            addQueryParameter("append_to_response", append)
            // Trailers in the viewer's language, else the untagged and English ones.
            addQueryParameter("include_video_language", "${language.substringBefore('-')},null,en")
        }.jsonObject
        val credits = o["credits"]?.jsonObject
        val crew = credits?.get("crew")?.jsonArray.orEmpty().map { it.jsonObject }
        val date = o.str(if (isTv) "first_air_date" else "release_date")
        return TmdbDetails(
            tmdbId = tmdbId,
            isTv = isTv,
            title = o.str(if (isTv) "name" else "title") ?: "",
            year = date?.take(4)?.toIntOrNull(),
            overview = o.str("overview"),
            tagline = o.str("tagline"),
            runtimeMinutes = if (isTv) o["episode_run_time"]?.jsonArray?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull } else o.int("runtime"),
            genres = o["genres"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject.str("name") },
            posterUrl = image("w500", o.str("poster_path")),
            backdropUrl = image("w1280", o.str("backdrop_path")),
            releaseDate = date,
            voteAverage = o.dbl("vote_average")?.takeIf { (o.int("vote_count") ?: 0) > 0 },
            voteCount = o.int("vote_count"),
            imdbId = o["external_ids"]?.jsonObject?.str("imdb_id") ?: o.str("imdb_id"),
            certification = if (isTv) tvCertification(o) else movieCertification(o),
            cast = credits?.get("cast")?.jsonArray.orEmpty().take(20).map { c ->
                val co = c.jsonObject
                CreditDto(co.str("name") ?: "", co.str("character"), image("w185", co.str("profile_path")), co.long("id"))
            },
            directors = crew.filter { it.str("job") == "Director" }.map { CreditDto(it.str("name") ?: "", "Director", image("w185", it.str("profile_path")), it.long("id")) },
            writers = crew.filter { it.str("department") == "Writing" }.distinctBy { it.str("name") }.take(4)
                .map { CreditDto(it.str("name") ?: "", it.str("job"), image("w185", it.str("profile_path")), it.long("id")) },
            similar = o["similar"]?.jsonObject?.get("results")?.jsonArray.orEmpty().take(20).mapNotNull { title(it.jsonObject, isTv) },
            studioName = studio(o, isTv)?.str("name"),
            // SVG logos would need an SVG decoder; TMDB's PNG logos are used, SVG-only ones are skipped.
            studioLogoUrl = studio(o, isTv)?.str("logo_path")?.takeIf { it.endsWith(".png", ignoreCase = true) }?.let { image("w300", it) },
            videos = videos(o),
            studioId = if (isTv) null else studio(o, false)?.long("id"),
            genreList = o["genres"]?.jsonArray.orEmpty().mapNotNull { g -> g.jsonObject.let { j -> j.long("id")?.let { id -> GenreDto(id, j.str("name") ?: return@mapNotNull null) } } },
        )
    }

    /** YouTube trailers and teasers, official trailers first, at most five. */
    internal fun videos(o: JsonObject): List<VideoDto> =
        o["videos"]?.jsonObject?.get("results")?.jsonArray.orEmpty().map { it.jsonObject }
            .filter { it.str("site") == "YouTube" && it.str("type") in setOf("Trailer", "Teaser") && it.str("key") != null }
            .map { VideoDto(it.str("name") ?: "Trailer", it.str("key")!!, it.str("type")!!, (it["official"] as? JsonPrimitive)?.booleanOrNull == true) }
            .sortedWith(compareBy<VideoDto> { if (it.type == "Trailer") 0 else 1 }.thenBy { if (it.official) 0 else 1 })
            .take(5)

    private fun movieCertification(o: JsonObject): String? {
        val countries = o["release_dates"]?.jsonObject?.get("results")?.jsonArray.orEmpty().map { it.jsonObject }
        val region = language.substringAfter('-', "US")
        val pick = countries.firstOrNull { it.str("iso_3166_1") == region } ?: countries.firstOrNull { it.str("iso_3166_1") == "US" }
        return pick?.get("release_dates")?.jsonArray.orEmpty().mapNotNull { it.jsonObject.str("certification") }.firstOrNull { it.isNotBlank() }
    }

    private fun tvCertification(o: JsonObject): String? {
        val list = o["content_ratings"]?.jsonObject?.get("results")?.jsonArray.orEmpty().map { it.jsonObject }
        val region = language.substringAfter('-', "US")
        return (list.firstOrNull { it.str("iso_3166_1") == region } ?: list.firstOrNull { it.str("iso_3166_1") == "US" })?.str("rating")
    }

    /**
     * Films and series a person appeared in or made (`/person/{id}/combined_credits`), each title once, most
     * popular first. Talk-show and news appearances (no poster, no date) are left out.
     */
    fun personCredits(personId: Long): List<TitleDto> {
        val root = get("person/$personId/combined_credits").jsonObject
        val all = listOf("cast", "crew").flatMap { k -> root[k]?.jsonArray.orEmpty() }.mapNotNull { el ->
            val o = el.jsonObject
            val isTv = o.str("media_type") == "tv"
            title(o, isTv)?.takeIf { it.posterUrl != null && it.year != null }
        }
        return all.distinctBy { it.isTv to it.tmdbId }.sortedByDescending { it.popularity }
    }

    /**
     * A person's page in one request (`/person/{id}` with `combined_credits,images,external_ids` appended): details,
     * portraits and every credit, cast and crew, each kept with its role and department.
     */
    fun person(personId: Long): PersonDto {
        val o = get("person/$personId") { addQueryParameter("append_to_response", "combined_credits,images,external_ids") }.jsonObject
        val cc = o["combined_credits"]?.jsonObject
        fun credit(e: JsonElement, cast: Boolean): PersonCreditDto? {
            val c = e.jsonObject
            val isTv = c.str("media_type") == "tv"
            val id = c.long("id") ?: return null
            val title = c.str(if (isTv) "name" else "title") ?: return null
            val date = c.str(if (isTv) "first_air_date" else "release_date")
            return PersonCreditDto(
                tmdbId = id, isTv = isTv, title = title, year = date?.take(4)?.toIntOrNull(), releaseDate = date,
                posterUrl = image("w342", c.str("poster_path")), backdropUrl = image("w1280", c.str("backdrop_path")),
                rating = c.dbl("vote_average")?.takeIf { (c.int("vote_count") ?: 0) > 0 }, voteCount = c.int("vote_count") ?: 0,
                popularity = c.dbl("popularity") ?: 0.0,
                character = if (cast) c.str("character") else null, job = if (cast) null else c.str("job"),
                department = if (cast) "Acting" else c.str("department") ?: "Crew",
            )
        }
        return PersonDto(
            id = personId, name = o.str("name") ?: "", biography = o.str("biography"),
            birthday = o.str("birthday"), deathday = o.str("deathday"), placeOfBirth = o.str("place_of_birth"),
            knownForDepartment = o.str("known_for_department"),
            profileUrl = image("w300", o.str("profile_path")), profileUrlLarge = image("h632", o.str("profile_path")),
            imdbId = o["external_ids"]?.jsonObject?.str("imdb_id") ?: o.str("imdb_id"),
            images = o["images"]?.jsonObject?.get("profiles")?.jsonArray.orEmpty().mapNotNull { image("h632", it.jsonObject.str("file_path")) }.take(30),
            credits = cc?.get("cast")?.jsonArray.orEmpty().mapNotNull { credit(it, true) } + cc?.get("crew")?.jsonArray.orEmpty().mapNotNull { credit(it, false) },
        )
    }

    /** A production company's details (`/company/{id}`). */
    fun company(companyId: Long): CompanyDto {
        val o = get("company/$companyId").jsonObject
        return CompanyDto(
            id = companyId, name = o.str("name") ?: "", description = o.str("description"), headquarters = o.str("headquarters"),
            originCountry = o.str("origin_country"),
            logoUrl = o.str("logo_path")?.takeIf { it.endsWith(".png", ignoreCase = true) }?.let { image("w300", it) },
            parentName = (o["parent_company"] as? JsonObject)?.str("name"),
        )
    }

    /** Films (or series) by a company or of a genre, most popular first (`/discover/{movie|tv}`), one page of 20. */
    fun discover(isTv: Boolean, companyId: Long? = null, genreId: Long? = null, page: Int = 1): List<TitleDto> =
        results(get("discover/${if (isTv) "tv" else "movie"}") {
            companyId?.let { addQueryParameter("with_companies", it.toString()) }
            genreId?.let { addQueryParameter("with_genres", it.toString()) }
            addQueryParameter("sort_by", "popularity.desc")
            addQueryParameter("include_adult", "false")
            addQueryParameter("page", page.toString())
        }, isTv)

    /** TMDB's genres for films or series (`/genre/{movie|tv}/list`). */
    fun genres(isTv: Boolean): List<GenreDto> =
        get("genre/${if (isTv) "tv" else "movie"}/list").jsonObject["genres"]?.jsonArray.orEmpty()
            .mapNotNull { e -> e.jsonObject.let { g -> g.long("id")?.let { id -> GenreDto(id, g.str("name") ?: return@mapNotNull null) } } }

    private fun results(root: JsonElement, isTv: Boolean): List<TitleDto> =
        root.jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { title(it.jsonObject, isTv) }

    private fun title(o: JsonObject, isTv: Boolean): TitleDto? {
        val id = o.long("id") ?: return null
        val name = o.str(if (isTv) "name" else "title") ?: return null
        val date = o.str(if (isTv) "first_air_date" else "release_date")
        return TitleDto(id, isTv, name, date?.take(4)?.toIntOrNull(), image("w342", o.str("poster_path")), o.dbl("popularity") ?: 0.0)
    }

    private fun image(size: String, path: String?): String? = path?.takeIf { it.startsWith("/") }?.let { "$imageBase$size$it" }

    private fun get(path: String, params: HttpUrl.Builder.() -> Unit = {}): JsonElement {
        val url = apiBase.newBuilder().addPathSegments(path).addQueryParameter("language", language).apply(params).build()
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        http.newCall(req).execute().use { r ->
            when (r.code) {
                401 -> throw MetadataException("TMDB rejected the API key", MetadataException.Kind.INVALID_KEY)
                404 -> throw MetadataException("Not found on TMDB", MetadataException.Kind.NOT_FOUND)
                429 -> throw MetadataException("TMDB rate limit reached", MetadataException.Kind.RATE_LIMITED)
            }
            if (!r.isSuccessful) throw MetadataException("TMDB HTTP ${r.code}", MetadataException.Kind.HTTP)
            return runCatching { json.parseToJsonElement(r.body.string()) }
                .getOrElse { throw MetadataException("Malformed TMDB response", MetadataException.Kind.MALFORMED, it) }
        }
    }
}

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.dbl(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
