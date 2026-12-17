package com.magstrem.core.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** The server broke the download over HTTP/2 (a stream reset); it is now remembered for HTTP/1.1, so try again. */
class Http2FallbackException(cause: IOException) : IOException("The server broke the download over HTTP/2; it will be fetched over HTTP/1.1", cause)

/**
 * Servers that reset downloads over HTTP/2 (some guide hosts do, on large files): fetched over HTTP/1.1 for
 * [REMEMBER_MS] after the last time, across restarts.
 */
interface Http1Hosts {
    suspend fun prefersHttp1(host: String, now: Long): Boolean
    suspend fun remember(host: String, now: Long)

    /** Kept while the app runs only (tests, and callers without settings). */
    class InMemory : Http1Hosts {
        private val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()
        override suspend fun prefersHttp1(host: String, now: Long) = seen[host]?.let { now - it < REMEMBER_MS } ?: false
        override suspend fun remember(host: String, now: Long) { seen[host] = now }
    }

    companion object {
        const val REMEMBER_MS = 7 * 24 * 3_600_000L
    }
}

/** [Http1Hosts] kept in the settings store. */
class StoredHttp1Hosts @Inject constructor(private val settings: com.magstrem.core.datastore.SettingsRepository) : Http1Hosts {
    override suspend fun prefersHttp1(host: String, now: Long): Boolean {
        val at = settings.http1Hosts()[host] ?: return false
        if (now - at < Http1Hosts.REMEMBER_MS) return true
        settings.setHttp1Host(host, null) // a week on: HTTP/2 is tried again
        return false
    }
    override suspend fun remember(host: String, now: Long) = settings.setHttp1Host(host, now).let { }
}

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
class HttpFetcher @Inject constructor(private val http: OkHttpClient, private val http1Hosts: Http1Hosts = Http1Hosts.InMemory()) {
    /**
     * A guide or playlist is read while it downloads, at the speed the database takes it, so a big one can
     * take longer than the app-wide 10-minute call limit and would be cut off at the end, every time. These
     * downloads have no total limit; a server that stops sending still fails them on the read timeout.
     */
    private val longDownloads: OkHttpClient by lazy {
        // Only the total limit goes; the client's read timeout (60 s in the app) still catches a stalled server.
        http.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    }

    private val longDownloadsHttp1: OkHttpClient by lazy { longDownloads.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build() }

    private suspend fun clientFor(url: String): OkHttpClient {
        val host = hostOf(url) ?: return longDownloads
        return if (http1Hosts.prefersHttp1(host, System.currentTimeMillis())) longDownloadsHttp1 else longDownloads
    }

    private fun hostOf(url: String): String? = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()

    /** An HTTP/2 stream reset (or the connection's shutdown mid-stream): the host is remembered for HTTP/1.1. */
    private suspend fun onFailure(url: String, e: IOException, protocol: okhttp3.Protocol?): Nothing {
        val h2 = protocol == okhttp3.Protocol.HTTP_2
        val reset = e is okhttp3.internal.http2.StreamResetException || e is okhttp3.internal.http2.ConnectionShutdownException ||
            (h2 && (e.message.orEmpty().contains("stream was reset", ignoreCase = true) || e.message.orEmpty().contains("PROTOCOL_ERROR")))
        val host = hostOf(url)
        if (reset && host != null && !http1Hosts.prefersHttp1(host, System.currentTimeMillis())) {
            http1Hosts.remember(host, System.currentTimeMillis())
            throw Http2FallbackException(e)
        }
        throw e
    }

    /**
     * Like [fetch], but sends [known] as If-None-Match / If-Modified-Since: a server that answers 304 costs one
     * request and no download.
     */
    suspend fun <T> fetchIfChanged(url: String, userAgent: String?, known: Validators?, block: suspend (InputStream) -> T): Conditional<T> {
        val request = Request.Builder().url(url).header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(userAgent)).apply {
            known?.etag?.let { header("If-None-Match", it) }
            known?.lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        val call = clientFor(url).newCall(request)
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        var protocol: okhttp3.Protocol? = null
        try {
            call.execute().use { response ->
                protocol = response.protocol
                if (response.code == 304) return Conditional.NotModified
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val validators = Validators(response.header("ETag"), response.header("Last-Modified")).takeUnless { it.isEmpty }
                return Conditional.Fetched(block(response.body.byteStream()), validators)
            }
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            if (call.isCanceled()) throw e
            onFailure(url, e, protocol)
        } finally {
            handle.dispose()
        }
    }

    suspend fun <T> fetch(url: String, userAgent: String?, block: suspend (InputStream) -> T): T {
        val request = Request.Builder().url(url).header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(userAgent)).build()
        val call = clientFor(url).newCall(request)
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        var protocol: okhttp3.Protocol? = null
        try {
            call.execute().use { response ->
                protocol = response.protocol
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                return block(response.body.byteStream())
            }
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            if (call.isCanceled()) throw e
            onFailure(url, e, protocol)
        } finally {
            handle.dispose()
        }
    }
}
