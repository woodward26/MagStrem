package com.magstrem.data.metadata

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * The viewer's own TMDB credential: a v3 API key, a v4 read-access token, or both. Never logged: [toString]
 * hides both.
 */
class TmdbCredential(val apiKey: String?, val readToken: String?) {
    val isUsable: Boolean get() = !apiKey.isNullOrBlank() || !readToken.isNullOrBlank()
    override fun toString() = "TmdbCredential(apiKey=${if (apiKey.isNullOrBlank()) "none" else "set"}, readToken=${if (readToken.isNullOrBlank()) "none" else "set"})"

    companion object {
        /** A v4 token is a JWT (three dot-separated parts, long); anything else is taken as a v3 key. */
        fun looksLikeReadToken(raw: String): Boolean = raw.length > 60 && raw.count { it == '.' } == 2
        fun of(raw: String): TmdbCredential = raw.trim().let { if (looksLikeReadToken(it)) TmdbCredential(null, it) else TmdbCredential(it, null) }
    }
}

/** No TMDB credential is set: the request was not sent. Callers fall back to the source's own artwork. */
class TmdbKeyMissingException : IOException("TMDB_KEY_MISSING")

/**
 * Adds the viewer's TMDB credential to each request at the moment it is sent: the read-access token as
 * `Authorization: Bearer` when there is one, else the API key as `api_key`. Without either, the request is
 * not sent at all ([TmdbKeyMissingException]).
 */
class TmdbAuthInterceptor(private val credentials: () -> TmdbCredential?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val c = credentials()?.takeIf { it.isUsable } ?: throw TmdbKeyMissingException()
        val request = chain.request()
        val authed = if (!c.readToken.isNullOrBlank()) {
            request.newBuilder().header("Authorization", "Bearer ${c.readToken}").build()
        } else {
            request.newBuilder().url(request.url.newBuilder().setQueryParameter("api_key", c.apiKey).build()).build()
        }
        return chain.proceed(authed)
    }
}
