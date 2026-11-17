package com.magstrem.tv.images

import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.magstrem.core.data.artwork.SpatialFailure
import com.magstrem.core.data.artwork.SpatialPosters
import com.magstrem.core.designsystem.PosterFromServerKey
import com.magstrem.core.designsystem.PosterRefKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serves title posters from the viewer's SpatialPosters server. A request tagged with a [PosterRefKey] is first
 * tried against the server; if that gives no image within [timeoutMs] (no answer, an error, a title the server
 * does not have) the original request runs unchanged, so the ordinary TMDB or playlist artwork appears instead.
 * The attempt happens on Coil's background dispatcher: the card shows its placeholder meanwhile and nothing on
 * the main thread waits. After a server failure [SpatialPosters] pauses further attempts, so a dead server costs
 * one timeout, not one per poster.
 *
 * The server's image goes through the normal pipeline: memory and disk cache under its own address, decoded at
 * the card's size, hardware bitmap.
 */
class SpatialPostersInterceptor(private val posters: SpatialPosters, private val timeoutMs: Long = TIMEOUT_MS) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val ref = chain.request.extras[PosterRefKey] ?: return chain.proceed()
        val url = posters.posterUrl(ref) ?: return chain.proceed()
        val request = chain.request.newBuilder().data(url).apply { extras[PosterFromServerKey] = true }.build()
        val result = try {
            withTimeoutOrNull(timeoutMs) { chain.withRequest(request).proceed() }
        } catch (e: CancellationException) {
            posters.failed(null) // the card left the screen: says nothing about the server
            throw e
        }
        if (result is SuccessResult) {
            posters.loaded()
            return result
        }
        posters.failed(classify(result as ErrorResult?))
        return chain.proceed()
    }

    companion object {
        /** Longest a card waits for the server before showing its ordinary artwork. */
        const val TIMEOUT_MS = 2_500L

        /**
         * A timeout (null), a network error, or a 429/5xx means the server is in trouble; other answers concern only
         * this title. An address not asked again because it failed recently ([RememberedImageFailure]) is judged by
         * the answer it got then.
         */
        fun classify(error: ErrorResult?): SpatialFailure {
            val code = when (val t = error?.throwable) {
                is HttpException -> t.response.code
                is RememberedImageFailure -> t.code
                else -> return SpatialFailure.SERVER
            }
            return if (code == 429 || code >= 500) SpatialFailure.SERVER else SpatialFailure.TITLE
        }
    }
}
