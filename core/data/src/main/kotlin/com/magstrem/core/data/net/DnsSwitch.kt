package com.magstrem.core.data.net

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.model.DnsProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** What a resolution test found: how many addresses, from which resolver, how long it took, or why it failed. */
data class DnsTestResult(val host: String, val addresses: Int, val answeredBy: DnsProvider?, val millis: Long, val error: String? = null)

/**
 * Applies the viewer's resolver choice to the shared client without a restart: the next lookup uses it, remembered
 * answers are dropped and idle connections are closed, so a Retry re-resolves the stream's host with the new resolver.
 */
@Singleton
class DnsSwitch @Inject constructor(
    private val dns: SwitchableDns,
    private val cache: CachingDns,
    private val http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    val provider: DnsProvider get() = dns.provider

    fun apply(provider: DnsProvider) {
        if (provider == dns.provider) return
        dns.provider = provider
        cache.clear()
        http.connectionPool.evictAll()
    }

    /** Resolves [host] now with the chosen resolver (no remembered answer), off the main thread. */
    suspend fun test(host: String): DnsTestResult = withContext(io) {
        val start = System.nanoTime()
        try {
            val found = dns.lookup(host)
            DnsTestResult(host, found.size, dns.lastAnsweredBy, (System.nanoTime() - start) / 1_000_000)
        } catch (e: Exception) {
            DnsTestResult(host, 0, null, (System.nanoTime() - start) / 1_000_000, error = "Could not resolve $host")
        }
    }
}
