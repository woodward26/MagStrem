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
    /** YouTube trailers and teasers TMDB lists, official ones first. */
    val videos: List<VideoDto> = emptyList(),
)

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
