package com.magstrem.data.metadata

import com.magstrem.core.model.Credit
import com.magstrem.core.model.MetadataTitle
import com.magstrem.core.model.Rating
import kotlinx.serialization.Serializable

/** Normalised TMDB details (movie or TV). */
@Serializable
data class TmdbDetails(
    val tmdbId: Long,
    val isTv: Boolean,
    val title: String,
    val year: Int?,
    val overview: String?,
    val tagline: String?,
    val runtimeMinutes: Int?,
    val genres: List<String>,
    val posterUrl: String?,
    val backdropUrl: String?,
    val releaseDate: String?,
    val voteAverage: Double?,
    val voteCount: Int?,
    val imdbId: String?,
    val certification: String?,
    val cast: List<CreditDto>,
    val directors: List<CreditDto>,
    val writers: List<CreditDto>,
    val similar: List<TitleDto>,
    /** First production company (movies) or network (TV) and its logo, when TMDB has a raster logo. */
    val studioName: String? = null,
    val studioLogoUrl: String? = null,
    /** The studio's TMDB company id (films only; series list networks), for its profile. */
    val studioId: Long? = null,
    /** TMDB genres with their ids, for genre profiles. */
    val genreList: List<GenreDto> = emptyList(),
    /** YouTube trailers and teasers TMDB lists, official ones first. */
    val videos: List<VideoDto> = emptyList(),
    /** The title's name as artwork (a PNG logo), when TMDB has one in a language the viewer reads. */
    val logoUrl: String? = null,
    /** The network a series airs on, with its wordmark. */
    val network: ProviderDto? = null,
    /** The first subscription service it streams on in the viewer's country (JustWatch data, through TMDB). */
    val streaming: ProviderDto? = null,
)

/** A network or streaming service and its logo. [fromJustWatch]: the data has to be credited to JustWatch. */
@Serializable
data class ProviderDto(val name: String, val logoUrl: String?, val fromJustWatch: Boolean)

/** A TMDB video: only YouTube ones are kept ([key] is the YouTube id). */
@Serializable
data class VideoDto(val name: String, val key: String, val type: String, val official: Boolean)

@Serializable
data class CreditDto(val name: String, val role: String?, val imageUrl: String?, val personId: Long?) {
    fun toModel() = Credit(name, role, imageUrl, personId)
}

@Serializable
data class TitleDto(val tmdbId: Long, val isTv: Boolean, val title: String, val year: Int?, val posterUrl: String?, val popularity: Double = 0.0) {
    fun toModel() = MetadataTitle(tmdbId, isTv, title, year, posterUrl)
}

@Serializable
data class RatingDto(val source: String, val display: String, val percent: Int?) {
    fun toModel() = Rating(com.magstrem.core.model.RatingSource.valueOf(source), display, percent)
}

class MetadataException(message: String, val kind: Kind, cause: Throwable? = null) : java.io.IOException(message, cause) {
    enum class Kind { INVALID_KEY, NOT_FOUND, RATE_LIMITED, HTTP, MALFORMED }
}

/** One credit of a person (a role in a film or series), as TMDB lists it. Several can share a title. */
@kotlinx.serialization.Serializable
data class PersonCreditDto(
    val tmdbId: Long,
    val isTv: Boolean,
    val title: String,
    val year: Int?,
    val releaseDate: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val rating: Double?,
    val voteCount: Int,
    val popularity: Double,
    /** The character played (acting credits). */
    val character: String?,
    /** The job (crew credits): Director, Screenplay, Producer… */
    val job: String?,
    /** "Acting" for cast; the crew department otherwise (Directing, Writing, Production…). */
    val department: String,
)

/** A person's TMDB page: details, portraits and every credit. Fields TMDB leaves empty are null. */
@kotlinx.serialization.Serializable
data class PersonDto(
    val id: Long,
    val name: String,
    val biography: String?,
    val birthday: String?,
    val deathday: String?,
    val placeOfBirth: String?,
    val knownForDepartment: String?,
    val profileUrl: String?,
    val profileUrlLarge: String?,
    val imdbId: String?,
    val images: List<String>,
    val credits: List<PersonCreditDto>,
)

/** A production company (`/company/{id}`). */
@kotlinx.serialization.Serializable
data class CompanyDto(
    val id: Long,
    val name: String,
    val description: String?,
    val headquarters: String?,
    val originCountry: String?,
    val logoUrl: String?,
    val parentName: String?,
)

/** A TMDB genre (`/genre/{movie|tv}/list`). */
@kotlinx.serialization.Serializable
data class GenreDto(val id: Long, val name: String)
