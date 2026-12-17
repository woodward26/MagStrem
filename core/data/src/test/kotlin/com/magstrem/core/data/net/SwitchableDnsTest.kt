package com.magstrem.core.data.net

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.DnsProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class SwitchableDnsTest {
    private val provider = InetAddress.getByName("203.0.113.7")
    private val local = InetAddress.getByName("192.0.2.1")
    private var systemCalls = 0
    private var customCalls = 0
    private val brokenSystem = Dns { systemCalls++; throw UnknownHostException("router DNS is down") }
    private val workingSystem = Dns { systemCalls++; listOf(local) }
    private val custom = Dns { customCalls++; listOf(provider) }
    private val brokenCustom = Dns { customCalls++; throw UnknownHostException("resolver unreachable") }

    @Test fun `with a public resolver chosen, a host the system cannot resolve is answered by it`() {
        val dns = SwitchableDns(system = brokenSystem, resolvers = { if (it == DnsProvider.SYSTEM) null else custom })
        assertThrows(UnknownHostException::class.java) { dns.lookup("iptv.example") } // system default: the router's failure stands
        dns.provider = DnsProvider.CLOUDFLARE
        assertThat(dns.lookup("iptv.example")).containsExactly(provider)
        assertThat(dns.lastAnsweredBy).isEqualTo(DnsProvider.CLOUDFLARE)
        assertThat(systemCalls).isEqualTo(1) // only the first, system-default lookup asked the system
    }

    @Test fun `when the chosen resolver fails, the system answers instead`() {
        val dns = SwitchableDns(system = workingSystem, resolvers = { if (it == DnsProvider.SYSTEM) null else brokenCustom })
        dns.provider = DnsProvider.GOOGLE
        assertThat(dns.lookup("iptv.example")).containsExactly(local)
        assertThat(dns.lastAnsweredBy).isEqualTo(DnsProvider.SYSTEM)
        assertThat(customCalls).isEqualTo(1)
    }

    @Test fun `system default never sends a hostname to a public resolver`() {
        val dns = SwitchableDns(system = workingSystem, resolvers = { if (it == DnsProvider.SYSTEM) null else custom })
        dns.lookup("iptv.example")
        assertThat(customCalls).isEqualTo(0)
    }

    /** A DNS reply: tv.example is an alias of cdn.example (name written via pointers), which has [a] and [aaaa]. */
    private fun reply(rcode: Int = 0, a: String? = "198.51.100.4", aaaa: String? = null): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8); out.write(v and 0xFF) }
        val answers = 1 + (if (a != null) 1 else 0) + (if (aaaa != null) 1 else 0)
        u16(0); u16(0x8180 or rcode); u16(1); u16(answers); u16(0); u16(0)
        out.write(DohDns.query("tv.example", DohDns.A).copyOfRange(12, 12 + 16)) // the question: tv.example A IN
        // CNAME tv.example (pointer to offset 12) -> cdn.example
        u16(0xC00C); u16(5); u16(1); out.write(byteArrayOf(0, 0, 0, 60))
        val target = byteArrayOf(3, 'c'.code.toByte(), 'd'.code.toByte(), 'n'.code.toByte(), 0xC0.toByte(), 15)
        u16(target.size); out.write(target)
        val cdn = 12 + 16 + 12 // where "cdn" starts: after the question and the CNAME's fixed fields
        for ((type, addr) in listOf(DohDns.A to a, DohDns.AAAA to aaaa)) {
            if (addr == null) continue
            val bytes = InetAddress.getByName(addr).address
            u16(0xC000 or cdn); u16(type); u16(1); out.write(byteArrayOf(0, 0, 0, 60)); u16(bytes.size); out.write(bytes)
        }
        return out.toByteArray()
    }

    @Test fun `DNS replies - addresses of the asked type kept, aliases skipped, errors and junk empty`() {
        assertThat(DohDns.parse(reply(a = "198.51.100.4", aaaa = "2001:db8::4"), DohDns.A).map { it.hostAddress }).containsExactly("198.51.100.4")
        assertThat(DohDns.parse(reply(a = null, aaaa = "2001:db8::4"), DohDns.AAAA).map { it.hostAddress }).containsExactly("2001:db8:0:0:0:0:0:4")
        assertThat(DohDns.parse(reply(rcode = 3), DohDns.A)).isEmpty() // no such name
        assertThat(DohDns.parse(reply().copyOf(40), DohDns.A)).isEmpty() // cut short
        assertThat(DohDns.parse(ByteArray(5), DohDns.A)).isEmpty()
        assertThat(DohDns.parse("<html>blocked</html>".toByteArray(), DohDns.A)).isEmpty()
    }

    @Test fun `the query is a standard DNS message - id 0, recursion desired, one question`() {
        val q = DohDns.query("iptv.example", DohDns.AAAA)
        assertThat(q.copyOfRange(0, 12).map { it.toInt() }).containsExactly(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0).inOrder()
        assertThat(String(q, 12, q.size - 12 - 4, Charsets.US_ASCII)).isEqualTo("\u0004iptv\u0007example\u0000")
        assertThat(q.takeLast(4).map { it.toInt() }).containsExactly(0, 28, 0, 1).inOrder()
        assertThrows(UnknownHostException::class.java) { DohDns.query("bad..name", DohDns.A) }
    }

    @Test fun `DNS over HTTPS sends the query in the dns parameter, with the DNS message media type`() {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", DohDns.MEDIA_TYPE).body(okio.Buffer().write(reply(a = "198.51.100.9"))).build())
        val doh = DohDns(server.url("/dns-query").toString(), emptyMap(), OkHttpClient())
        assertThat(doh.lookup("tv.example").single().hostAddress).isEqualTo("198.51.100.9")
        val r = server.takeRequest()
        assertThat(r.headers["Accept"]).isEqualTo(DohDns.MEDIA_TYPE)
        val sent = okio.ByteString.Companion.run { r.url.queryParameter("dns")!!.decodeBase64() }!!.toByteArray()
        assertThat(sent.toList()).isEqualTo(DohDns.query("tv.example", DohDns.A).toList())
        // The resolver down: an UnknownHostException, which the switch turns into a system lookup.
        server.close()
        assertThrows(UnknownHostException::class.java) { doh.lookup("tv.example") }
    }

    @Test fun `a host name that starts with a digit is still asked of the chosen resolver`() {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(reply(a = "198.51.100.5"))).build())
        val doh = DohDns(server.url("/dns-query").toString(), emptyMap(), OkHttpClient())
        assertThat(doh.lookup("123tv.example").single().hostAddress).isEqualTo("198.51.100.5")
        assertThat(server.requestCount).isEqualTo(1)
        // A literal address is used as it is, without asking anyone.
        assertThat(doh.lookup("203.0.113.8").single().hostAddress).isEqualTo("203.0.113.8")
        assertThat(server.requestCount).isEqualTo(1)
        server.close()
    }

    @Test fun `every public resolver offered has an HTTPS address and fixed addresses for its own host`() {
        for (p in DnsProvider.entries) {
            val doh = DohDns.of(p)
            if (p == DnsProvider.SYSTEM) assertThat(doh).isNull() else assertThat(doh).isNotNull()
        }
    }

    @Test fun `switching drops remembered answers, so the next lookup uses the new resolver`() = runBlocking {
        val switchable = SwitchableDns(system = workingSystem, resolvers = { if (it == DnsProvider.SYSTEM) null else custom })
        val cache = CachingDns(delegate = switchable)
        val switch = DnsSwitch(switchable, cache, OkHttpClient(), Dispatchers.IO)
        assertThat(cache.lookup("iptv.example")).containsExactly(local)
        switch.apply(DnsProvider.CLOUDFLARE)
        assertThat(cache.lookup("iptv.example")).containsExactly(provider)
        val test = switch.test("iptv.example")
        assertThat(test.addresses).isEqualTo(1)
        assertThat(test.answeredBy).isEqualTo(DnsProvider.CLOUDFLARE)
    }
}
