package com.magstrem.core.data.net

import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers name lookups for a few minutes, for every request the app makes (playlists, guide, artwork, and the
 * players' streams, which share this client).
 *
 * Why, on top of Android's own resolver cache: provider hosts often publish very short lifetimes, so a zap to a
 * channel on a host that has no open connection pays a fresh lookup. Kept for [ttlMs] (five minutes) instead.
 *
 * What keeps it from serving a dead address:
 *  - a failed connection to an address forgets every name that resolved to it ([events]), so the next request
 *    looks the name up again;
 *  - when a lookup fails outright (router hiccup, resolver down), the last known answer is used for up to
 *    [staleMs] rather than failing playback that would otherwise work.
 *
 * Failed lookups are never remembered. Bounded to [maxEntries] names.
 */
class CachingDns(
    private val delegate: Dns = Dns.SYSTEM,
    private val ttlMs: Long = 5 * 60_000L,
    private val staleMs: Long = 60 * 60_000L,
    private val maxEntries: Int = 256,
    private val now: () -> Long = System::nanoTime,
) : Dns {
    private class Entry(val addresses: List<InetAddress>, val atNanos: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.lowercase()
        val hit = cache[key]
        val t = now()
        if (hit != null && ageMs(hit, t) < ttlMs) return hit.addresses
        return try {
            delegate.lookup(hostname).also { fresh ->
                if (fresh.isNotEmpty()) {
                    if (cache.size >= maxEntries && !cache.containsKey(key)) evictOldest()
                    cache[key] = Entry(fresh, now())
                }
            }
        } catch (e: UnknownHostException) {
            if (hit != null && ageMs(hit, t) < staleMs) hit.addresses else throw e
        }
    }

    /** Forgets every name that resolved to [address] (it just refused or timed out). */
    fun forget(address: InetAddress) {
        cache.entries.removeIf { address in it.value.addresses }
    }

    fun clear() = cache.clear()

    val size: Int get() = cache.size

    /** Attach to the client so failed connections drop the addresses they used. */
    val events: EventListener.Factory = EventListener.Factory {
        object : EventListener() {
            override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: okhttp3.Protocol?, ioe: IOException) {
                inetSocketAddress.address?.let(::forget)
            }
        }
    }

    private fun ageMs(e: Entry, t: Long) = (t - e.atNanos) / 1_000_000

    private fun evictOldest() {
        cache.entries.minByOrNull { it.value.atNanos }?.let { cache.remove(it.key) }
    }
}
