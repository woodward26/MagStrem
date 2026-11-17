package com.magstrem.tv.images

import android.util.LruCache
import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.request.ErrorResult
import coil3.request.ImageResult

/** An image that was not asked for again because its address failed a short while ago; [code] is the answer it got then. */
class RememberedImageFailure(val code: Int) : RuntimeException("Image address failed recently (HTTP $code)")

/**
 * Remembers image addresses the server refused, so they are not asked for again every time they scroll into view.
 * Playlists carry many dead logo and poster links; without this, a long channel list keeps sending the same
 * failing requests while it scrolls, and each card waits for the refusal before showing its lettered tile.
 *
 * Only a definite answer from the server is remembered: "not there" or "not allowed" (400, 401, 403, 404, 410,
 * 451) for [gonePauseMs], a server error (5xx) for [errorPauseMs]. Trouble on the TV's own side (no network, a
 * timeout, a name that does not resolve) is never remembered, so nothing stays hidden after the connection comes
 * back. Kept in memory only (bounded to [maxEntries]); a restart asks again. Images that loaded live in the
 * image loader's own memory and disk caches as before.
 */
class FailedImageInterceptor(
    private val gonePauseMs: Long = 6 * 60 * 60_000L,
    private val errorPauseMs: Long = 5 * 60_000L,
    maxEntries: Int = 2_000,
    private val now: () -> Long = System::currentTimeMillis,
) : Interceptor {
    private class Failure(val code: Int, val until: Long)

    private val failures = LruCache<String, Failure>(maxEntries)

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = (chain.request.data as? String)?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return chain.proceed()
        failures.get(url)?.let { f ->
            if (now() < f.until) return ErrorResult(null, chain.request, RememberedImageFailure(f.code))
            failures.remove(url)
        }
        val result = chain.proceed()
        if (result is ErrorResult) pauseFor(result.throwable)?.let { (code, pause) -> failures.put(url, Failure(code, now() + pause)) }
        return result
    }

    private fun pauseFor(error: Throwable): Pair<Int, Long>? {
        val code = (error as? HttpException)?.response?.code ?: return null
        return when {
            code in GONE -> code to gonePauseMs
            code >= 500 -> code to errorPauseMs
            else -> null
        }
    }

    val remembered: Int get() = failures.size()

    private companion object { val GONE = setOf(400, 401, 403, 404, 410, 451) }
}
