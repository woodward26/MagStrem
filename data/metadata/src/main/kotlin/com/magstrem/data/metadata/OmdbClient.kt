package com.magstrem.data.metadata

import com.magstrem.core.model.RatingSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OMDb client, used only for ratings. OMDb's `Ratings` array is the legitimate source of IMDb,
 * Rotten Tomatoes and Metacritic scores; a rating that OMDb does not return is never shown.
 * The user supplies their own key.
 */
class OmdbClient(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val apiBase: HttpUrl = "https://www.omdbapi.com/".toHttpUrl(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun ratings(imdbId: String): List<RatingDto> {
        val url = apiBase.newBuilder().addQueryParameter("i", imdbId).addQueryParameter("apikey", apiKey).build()
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 401) throw MetadataException("OMDb rejected the API key", MetadataException.Kind.INVALID_KEY)
            if (!r.isSuccessful) throw MetadataException("OMDb HTTP ${r.code}", MetadataException.Kind.HTTP)
            val o = runCatching { json.parseToJsonElement(r.body.string()).jsonObject }
                .getOrElse { throw MetadataException("Malformed OMDb response", MetadataException.Kind.MALFORMED, it) }
            if (o.str("Response") == "False") {
                val err = o.str("Error").orEmpty()
                throw if (err.contains("API key", ignoreCase = true)) MetadataException("OMDb: $err", MetadataException.Kind.INVALID_KEY)
                else MetadataException("OMDb: $err", MetadataException.Kind.NOT_FOUND)
            }
            return o["Ratings"]?.jsonArray.orEmpty().mapNotNull { el ->
                val ro = el.jsonObject
                val value = ro.str("Value") ?: return@mapNotNull null
                when (ro.str("Source")) {
                    "Internet Movie Database" -> RatingDto(RatingSource.IMDB.name, value, value.substringBefore('/').toDoubleOrNull()?.let { (it * 10).toInt() })
                    "Rotten Tomatoes" -> RatingDto(RatingSource.ROTTEN_TOMATOES.name, value, value.removeSuffix("%").toIntOrNull())
                    "Metacritic" -> RatingDto(RatingSource.METACRITIC.name, value, value.substringBefore('/').toIntOrNull())
                    else -> null
                }
            }
        }
    }
}
