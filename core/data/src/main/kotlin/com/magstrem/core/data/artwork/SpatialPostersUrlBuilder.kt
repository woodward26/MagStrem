package com.magstrem.core.data.artwork

import com.magstrem.core.model.PosterRef
import com.magstrem.core.model.SpatialPostersPrefs
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Builds poster addresses for a SpatialPosters server (github.com/TheAceOfficials/SpatialPosters, AGPL-3.0; only
 * its HTTP interface is used, none of its code). The interface, as its source and README define it:
 *
 *  - `GET {base}/api/poster/movie/{id}` and `GET {base}/api/poster/tv/{id}` answer with the finished image;
 *    `{id}` is a TMDB id, or an IMDb id (`tt…`) the server looks up itself.
 *  - `bs` picks the badge look (shadow, pill, bar, colored, bordo, vetro), `badges=0` and `ranking=0` switch the
 *    rating badges and the Top-10 ribbons off, `lang` and `region` choose the wording and the charts, `fmt` the
 *    image format.
 *
 * The server needs a TMDB key of its own (or one sent as `x-api-key`, see [SpatialKeyInterceptor]); without one it
 * answers with an error and the title's ordinary artwork is shown instead.
 */
object SpatialPostersUrlBuilder {

    /**
     * Cleans an address as typed: adds `https://` when no scheme is given, keeps a sub-path (reverse proxies),
     * and drops sign-in details, query, fragment, a trailing slash and a pasted `/manifest.json` or `/api/…` tail.
     * Null when it is not a usable http(s) address.
     */
    fun normalizeBase(raw: String): HttpUrl? {
        val typed = raw.trim()
        if (typed.isEmpty() || typed.any { it.isWhitespace() }) return null
        val withScheme = if (typed.contains("://")) typed else "https://$typed"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        val segments = url.pathSegments.filter { it.isNotEmpty() }.toMutableList()
        val cut = segments.indexOfFirst { it == "api" || it.equals("manifest.json", ignoreCase = true) || it == "stremio" }
        if (cut >= 0) while (segments.size > cut) segments.removeAt(segments.size - 1)
        return url.newBuilder().username("").password("").query(null).fragment(null).encodedPath("/").apply { segments.forEach { addPathSegment(it) } }.build()
    }

    /** The server's status page (JSON), used by the connection test. */
    fun health(base: HttpUrl): HttpUrl = base.newBuilder().addPathSegments("api/health").build()

    /**
     * The poster address for [ref], or null when the title has no id the server understands. [language] and
     * [region] are the TV's own (two letters); without `lang` the server would word its badges in Italian.
     */
    fun poster(base: HttpUrl, ref: PosterRef, prefs: SpatialPostersPrefs, language: String, region: String?): HttpUrl? {
        val id = pathId(ref) ?: return null
        return base.newBuilder()
            .addPathSegments("api/poster")
            .addPathSegment(if (ref.tv) "tv" else "movie")
            .addPathSegment(id)
            .addQueryParameter("bs", prefs.badgeStyle.param)
            .apply {
                if (!prefs.badges) addQueryParameter("badges", "0")
                if (!prefs.rankings) addQueryParameter("ranking", "0")
                addQueryParameter("lang", language.lowercase().takeIf { LANGUAGE.matches(it) } ?: "en")
                region?.uppercase()?.takeIf { REGION.matches(it) }?.let { addQueryParameter("region", it) }
            }
            .addQueryParameter("fmt", "webp")
            .build()
    }

    /** A positive TMDB id, else a well-formed IMDb id; anything else is not sent anywhere. */
    fun pathId(ref: PosterRef): String? {
        ref.tmdbId?.takeIf { it > 0 }?.let { return it.toString() }
        return ref.imdbId?.trim()?.lowercase()?.takeIf { IMDB.matches(it) }
    }

    private val IMDB = Regex("tt\\d{5,10}")
    private val LANGUAGE = Regex("[a-z]{2}")
    private val REGION = Regex("[A-Z]{2}")
}
