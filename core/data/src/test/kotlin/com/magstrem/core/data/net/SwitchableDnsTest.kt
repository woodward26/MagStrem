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

    @Test fun `DNS-JSON answers - A and AAAA kept, CNAMEs skipped, failures empty`() {
        val body = """{"Status":0,"Answer":[{"name":"tv.example.","type":5,"data":"cdn.example."},{"name":"cdn.example.","type":1,"data":"198.51.100.4"},{"name":"cdn.example.","type":28,"data":"2001:db8::4"}]}"""
        assertThat(DohDns.parse(body).map { it.hostAddress }).containsExactly("198.51.100.4", "2001:db8:0:0:0:0:0:4").inOrder()
        assertThat(DohDns.parse("""{"Status":3}""")).isEmpty() // NXDOMAIN
        assertThat(DohDns.parse("not json")).isEmpty()
        // A record whose data is a name, not an address, is ignored (never looked up).
        assertThat(DohDns.parse("""{"Status":0,"Answer":[{"type":1,"data":"evil.example"}]}""")).isEmpty()
    }

    @Test fun `DNS over HTTPS asks for A records by name, with the JSON media type`() {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse.Builder().body("""{"Status":0,"Answer":[{"type":1,"data":"198.51.100.9"}]}""").build())
        val doh = DohDns(server.url("/dns-query").toString(), emptyMap(), OkHttpClient())
        assertThat(doh.lookup("iptv.example").single().hostAddress).isEqualTo("198.51.100.9")
        val r = server.takeRequest()
        assertThat(r.url.queryParameter("name")).isEqualTo("iptv.example")
        assertThat(r.url.queryParameter("type")).isEqualTo("A")
        assertThat(r.headers["Accept"]).isEqualTo("application/dns-json")
        // The resolver down: an UnknownHostException, which the switch turns into a system lookup.
        server.close()
        assertThrows(UnknownHostException::class.java) { doh.lookup("iptv.example") }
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
