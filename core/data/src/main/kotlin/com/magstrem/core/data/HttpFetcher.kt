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
