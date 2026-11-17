package com.magstrem.core.data

import com.magstrem.core.data.di.DEFAULT_USER_AGENT
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** What a server said about a file last time (ETag / Last-Modified), sent back so an unchanged file is not downloaded. */
data class Validators(val etag: String?, val lastModified: String?) {
    val isEmpty: Boolean get() = etag == null && lastModified == null
    fun encode(): String = "${etag.orEmpty()}\n${lastModified.orEmpty()}"
    companion object {
        fun decode(raw: String?): Validators? = raw?.split('\n', limit = 2)?.takeIf { it.size == 2 }
            ?.let { Validators(it[0].ifBlank { null }, it[1].ifBlank { null }) }?.takeUnless { it.isEmpty }
    }
}

/** A conditional download: [NotModified] on HTTP 304, else the result and the server's new validators. */
sealed interface Conditional<out T> {
    data object NotModified : Conditional<Nothing>
    data class Fetched<T>(val value: T, val validators: Validators?) : Conditional<T>
}

/** Streams an HTTP body to [block]; cancelling the coroutine cancels the socket. Call on IO. */
class HttpFetcher @Inject constructor(private val http: OkHttpClient) {
    /**
     * A guide or playlist is read while it downloads, at the speed the database takes it, so a big one can
     * take longer than the app-wide 10-minute call limit and would be cut off at the end, every time. These
     * downloads have no total limit; a server that stops sending still fails them on the read timeout.
     */
    private val longDownloads: OkHttpClient by lazy {
        // Only the total limit goes; the client's read timeout (60 s in the app) still catches a stalled server.
        http.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    }

    /**
     * Like [fetch], but sends [known] as If-None-Match / If-Modified-Since: a server that answers 304 costs one
     * request and no download.
     */
    suspend fun <T> fetchIfChanged(url: String, userAgent: String?, known: Validators?, block: suspend (InputStream) -> T): Conditional<T> {
        val request = Request.Builder().url(url).header("User-Agent", userAgent ?: DEFAULT_USER_AGENT).apply {
            known?.etag?.let { header("If-None-Match", it) }
            known?.lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        val call = longDownloads.newCall(request)
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (response.code == 304) return Conditional.NotModified
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val validators = Validators(response.header("ETag"), response.header("Last-Modified")).takeUnless { it.isEmpty }
                return Conditional.Fetched(block(response.body.byteStream()), validators)
            }
        } finally {
            handle.dispose()
        }
    }

    suspend fun <T> fetch(url: String, userAgent: String?, block: suspend (InputStream) -> T): T {
        val request = Request.Builder().url(url).header("User-Agent", userAgent ?: DEFAULT_USER_AGENT).build()
        val call = longDownloads.newCall(request)
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                return block(response.body.byteStream())
            }
        } finally {
            handle.dispose()
        }
    }
}
