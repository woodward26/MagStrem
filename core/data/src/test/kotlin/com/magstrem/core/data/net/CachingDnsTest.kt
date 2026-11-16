package com.magstrem.core.data.net

import com.google.common.truth.Truth.assertThat
import okhttp3.Dns
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class CachingDnsTest {
    private var nowMs = 0L
    private var lookups = 0
    private var answer: (String) -> List<InetAddress> = { listOf(ip(1)) }
    private val dns = CachingDns(delegate = object : Dns { override fun lookup(hostname: String): List<InetAddress> { lookups++; return answer(hostname) } }, maxEntries = 3, now = { nowMs * 1_000_000 })

    private fun ip(last: Int) = InetAddress.getByAddress(byteArrayOf(10, 0, 0, last.toByte()))

    @Test fun `a name is looked up once in five minutes, whatever its case`() {
        assertThat(dns.lookup("cdn.example.com")).containsExactly(ip(1))
        nowMs = 299_999
        assertThat(dns.lookup("CDN.Example.com")).containsExactly(ip(1))
        assertThat(lookups).isEqualTo(1)
        nowMs = 300_000
        answer = { listOf(ip(2)) }
        assertThat(dns.lookup("cdn.example.com")).containsExactly(ip(2))
        assertThat(lookups).isEqualTo(2)
    }

    @Test fun `a failed connection forgets the address so the next request asks again`() {
        dns.lookup("a.example.com")
        answer = { listOf(ip(9)) }
        dns.lookup("b.example.com")
        dns.forget(ip(1))
        assertThat(dns.lookup("a.example.com")).containsExactly(ip(9)) // asked again, new address
        assertThat(dns.lookup("b.example.com")).containsExactly(ip(9)) // untouched
        assertThat(lookups).isEqualTo(3)
    }

    @Test fun `when the resolver fails the last answer serves for up to an hour, and failures are never remembered`() {
        dns.lookup("a.example.com")
        answer = { throw UnknownHostException(it) }
        nowMs = 10 * 60_000
        assertThat(dns.lookup("a.example.com")).containsExactly(ip(1))
        nowMs = 61 * 60_000
        assertThrows(UnknownHostException::class.java) { dns.lookup("a.example.com") }
        assertThrows(UnknownHostException::class.java) { dns.lookup("never.example.com") }
        answer = { listOf(ip(4)) }
        assertThat(dns.lookup("never.example.com")).containsExactly(ip(4))
    }

    @Test fun `the cache stays bounded`() {
        listOf("a", "b", "c", "d", "e").forEachIndexed { i, h -> nowMs = i.toLong(); dns.lookup("$h.example.com") }
        assertThat(dns.size).isEqualTo(3)
        val before = lookups
        dns.lookup("e.example.com"); dns.lookup("d.example.com")
        assertThat(lookups).isEqualTo(before) // the newest stayed
        dns.lookup("a.example.com")
        assertThat(lookups).isEqualTo(before + 1) // the oldest went
    }
}
