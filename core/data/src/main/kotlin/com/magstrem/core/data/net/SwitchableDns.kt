package com.magstrem.core.data.net

import com.magstrem.core.model.DnsProvider
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Name lookups over HTTPS in the standard DNS-over-HTTPS form (RFC 8484: a DNS message, base64url-encoded in the
 * `dns` parameter of a GET), which every public resolver serves, with the okhttp client the app already has: no extra
 * library. The resolver's own host is reached at its published fixed addresses ([bootstrap]), so asking it needs no
 * lookup of its own; its certificate is checked against its name as for any HTTPS site. Asks for IPv4 first, IPv6
 * when there is none.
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
        // An address written as such needs no lookup. Only a literal address: getByName on a name (one that merely
        // starts with a digit, like 123tv.example) would ask the system's resolver, behind the chosen one's back.
        if (hostname.matches(IPV4) || hostname.contains(':')) runCatching { return listOf(InetAddress.getByName(hostname)) }
        val v4 = ask(hostname, A)
        val found = v4.ifEmpty { ask(hostname, AAAA) }
        if (found.isEmpty()) throw UnknownHostException("$hostname: no address from the resolver")
        return found
    }

    private fun ask(hostname: String, type: Int): List<InetAddress> {
        val message = query(hostname, type).toByteString().base64Url().trimEnd('=')
        val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("dns", message).build()
        val request = Request.Builder().url(url).header("Accept", MEDIA_TYPE).build()
        try {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw UnknownHostException("$hostname: resolver answered HTTP ${r.code}")
                return parse(r.body.bytes(), type)
            }
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: Exception) {
            throw UnknownHostException("$hostname: resolver unreachable").apply { initCause(e) }
        }
    }

    companion object {
        const val MEDIA_TYPE = "application/dns-message"
        const val A = 1
        const val AAAA = 28
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        /** A DNS query for [hostname]'s [type] records: id 0 (RFC 8484 4.1), recursion desired, one question. */
        internal fun query(hostname: String, type: Int): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            for (label in hostname.trimEnd('.').split('.')) {
                // Host names reach okhttp's resolver already in ASCII (international names as punycode).
                val b = label.toByteArray(Charsets.US_ASCII)
                if (b.isEmpty() || b.size > 63) throw UnknownHostException("$hostname: not a valid host name")
                out.write(b.size)
                out.write(b)
            }
            out.write(0)
            out.write(byteArrayOf((type shr 8).toByte(), type.toByte(), 0, 1))
            return out.toByteArray()
        }

        /**
         * The [type] addresses in a DNS reply (aliases along the way are skipped); empty for an error reply
         * (no such name, server failure) or anything malformed. Addresses are built from their bytes: nothing here
         * goes to the network.
         */
        internal fun parse(msg: ByteArray, type: Int): List<InetAddress> {
            fun u16(i: Int) = ((msg[i].toInt() and 0xFF) shl 8) or (msg[i + 1].toInt() and 0xFF)
            fun skipName(start: Int): Int {
                var i = start
                while (i < msg.size) {
                    val len = msg[i].toInt() and 0xFF
                    when {
                        len == 0 -> return i + 1
                        len and 0xC0 == 0xC0 -> return i + 2 // a pointer ends the name
                        len and 0xC0 != 0 -> return -1
                        else -> i += len + 1
                    }
                }
                return -1
            }
            if (msg.size < 12) return emptyList()
            val flags = u16(2)
            if (flags and 0x8000 == 0 || flags and 0x000F != 0) return emptyList()
            var i = 12
            repeat(u16(4)) {
                i = skipName(i)
                if (i < 0 || i + 4 > msg.size) return emptyList()
                i += 4
            }
            val out = ArrayList<InetAddress>()
            repeat(u16(6)) {
                i = skipName(i)
                if (i < 0 || i + 10 > msg.size) return out
                val rType = u16(i)
                val rClass = u16(i + 2)
                val length = u16(i + 8)
                i += 10
                if (i + length > msg.size) return out
                val size = if (type == A) 4 else 16
                if (rType == type && rClass == 1 && length == size) out += InetAddress.getByAddress(msg.copyOfRange(i, i + length))
                i += length
            }
            return out
        }

        /** The public resolvers offered in Settings, at their published DNS-over-HTTPS addresses. */
        fun of(provider: DnsProvider): DohDns? = when (provider) {
            DnsProvider.SYSTEM -> null
            DnsProvider.CLOUDFLARE -> DohDns(
                "https://cloudflare-dns.com/dns-query",
                mapOf("cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")),
            )
            DnsProvider.GOOGLE -> DohDns(
                "https://dns.google/dns-query",
                mapOf("dns.google" to listOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844")),
            )
            DnsProvider.QUAD9 -> DohDns(
                "https://dns10.quad9.net/dns-query",
                mapOf("dns10.quad9.net" to listOf("9.9.9.10", "149.112.112.10", "2620:fe::10", "2620:fe::fe:10")),
            )
            DnsProvider.ADGUARD -> DohDns(
                "https://unfiltered.adguard-dns.com/dns-query",
                mapOf("unfiltered.adguard-dns.com" to listOf("94.140.14.140", "94.140.14.141", "2a10:50c0::1:ff", "2a10:50c0::2:ff")),
            )
        }
    }
}

/**
 * The app's resolver, switchable at run time ([provider]). With a public resolver chosen, lookups go to it first; when
 * it cannot answer (unreachable, blocked, no record) the system's resolver is asked, so a lookup that worked before the
 * switch still works. With the system's resolver chosen, hostnames are never sent to a third party.
 */
class SwitchableDns(
    private val system: Dns = Dns.SYSTEM,
    private val resolvers: (DnsProvider) -> Dns? = DohDns::of,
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
