package com.magstrem.core.data.net

import com.magstrem.core.model.DnsProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Name lookups over HTTPS from a public resolver's JSON API (Cloudflare's `dns-query`, Google's `resolve`), with the
 * okhttp client the app already has: no extra library. The resolver's own host is reached at its published fixed
 * addresses ([bootstrap]), so asking it needs no lookup of its own. Asks for IPv4 first, IPv6 when there is none.
 */
class DohDns(
    private val endpoint: String,
    private val bootstrap: Map<String, List<String>>,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .dns { host -> bootstrap[host]?.map(InetAddress::getByName) ?: Dns.SYSTEM.lookup(host) }
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS)
        .build(),
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        // An address written as such needs no lookup.
        if (hostname.isNotEmpty() && (hostname[0].isDigit() || hostname.contains(':'))) runCatching { return listOf(InetAddress.getByName(hostname)) }
        val v4 = ask(hostname, "A")
        val found = v4.ifEmpty { ask(hostname, "AAAA") }
        if (found.isEmpty()) throw UnknownHostException("$hostname: no address from the resolver")
        return found
    }

    private fun ask(hostname: String, type: String): List<InetAddress> {
        val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("name", hostname).addQueryParameter("type", type).build()
        val request = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        try {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw UnknownHostException("$hostname: resolver answered HTTP ${r.code}")
                return parse(r.body.string())
            }
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: Exception) {
            throw UnknownHostException("$hostname: resolver unreachable").apply { initCause(e) }
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The A (1) and AAAA (28) answers of a DNS-JSON reply; CNAMEs along the way are skipped. */
        fun parse(body: String): List<InetAddress> {
            val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
            if ((o["Status"]?.jsonPrimitive?.intOrNull ?: 0) != 0) return emptyList()
            val answers = o["Answer"] as? JsonArray ?: return emptyList()
            return answers.mapNotNull { a ->
                val obj = a as? JsonObject ?: return@mapNotNull null
                val type = obj["type"]?.jsonPrimitive?.intOrNull
                val data = obj["data"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                // Only literal addresses: getByName on one never goes to the network.
                if ((type == 1 && data.matches(IPV4)) || (type == 28 && data.contains(':'))) runCatching { InetAddress.getByName(data) }.getOrNull() else null
            }
        }

        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        fun cloudflare() = DohDns("https://cloudflare-dns.com/dns-query", mapOf("cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1")))
        fun google() = DohDns("https://dns.google/resolve", mapOf("dns.google" to listOf("8.8.8.8", "8.8.4.4")))
    }
}

/**
 * The app's resolver, switchable at run time ([provider]). With a public resolver chosen, lookups go to it first; when
 * it cannot answer (unreachable, blocked, no record) the system's resolver is asked, so a lookup that worked before the
 * switch still works. With the system's resolver chosen, hostnames are never sent to a third party.
 */
class SwitchableDns(
    private val system: Dns = Dns.SYSTEM,
    private val resolvers: (DnsProvider) -> Dns? = { p -> when (p) { DnsProvider.SYSTEM -> null; DnsProvider.CLOUDFLARE -> DohDns.cloudflare(); DnsProvider.GOOGLE -> DohDns.google() } },
) : Dns {
    @Volatile var provider: DnsProvider = DnsProvider.SYSTEM
        set(value) { field = value; current = resolvers(value) }
    @Volatile private var current: Dns? = null

    /** Which resolver answered the last lookup (for the diagnostics). */
    @Volatile var lastAnsweredBy: DnsProvider = DnsProvider.SYSTEM
        private set

    override fun lookup(hostname: String): List<InetAddress> {
        val chosen = current
        if (chosen != null) {
            try {
                return chosen.lookup(hostname).also { lastAnsweredBy = provider }
            } catch (_: UnknownHostException) {
                // Fall through: the system's resolver may still know the name.
            } catch (_: RuntimeException) {
            }
        }
        return system.lookup(hostname).also { lastAnsweredBy = DnsProvider.SYSTEM }
    }
}
