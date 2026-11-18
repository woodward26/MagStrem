package com.magstrem.data.playlists

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.magstrem.core.model.ParseReport
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.nativecore.NativeBridge
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import kotlin.random.Random

/**
 * The native M3U parser gives exactly what the Kotlin parser gives: 400 seeded random playlists built from awkward
 * pieces (quotes, single quotes, commas in titles, bare values, repeated keys, unclosed quotes, odd whitespace, three
 * line-ending styles, directives, invalid and unsupported URLs, orphan #EXTINF lines, a byte-order mark) are parsed by
 * both and compared entry by entry, with the skip report. And the engine that ran is the one this test run expects
 * (native in `test`, Kotlin in `testKotlinParsers`, where the library is deliberately broken).
 */
class NativeParityTest {
    private val native = PlaylistParser(useNative = true) { KXmlParser() }
    private val kotlin = PlaylistParser(useNative = false) { KXmlParser() }

    private fun parse(p: PlaylistParser, bytes: ByteArray): Pair<ParseReport, List<PlaylistEntry>> {
        val out = ArrayList<PlaylistEntry>()
        return p.parse(bytes.inputStream(), "x.m3u") { out += it } to out
    }

    @Test fun `the engine that ran is the expected one, and the fallback gives the same entries`() {
        val text = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",A\nhttp://a\n".toByteArray()
        val (report, entries) = parse(native, text)
        assertThat(report.engine).isEqualTo(System.getProperty("magstrem.expect.engine") ?: "native")
        assertThat(NativeBridge.available).isEqualTo(report.engine == "native")
        assertThat(entries.single().tvgId).isEqualTo("a")
        assertThat(parse(kotlin, text).first.engine).isEqualTo("kotlin")
    }

    private val headers = listOf(
        "#EXTM3U", "#EXTM3U url-tvg=\"http://g/a.xml,http://g/b.xml\" catchup=\"default\" catchup-days=3 user-agent=\"HeadUA\"",
        "﻿#EXTM3U x-tvg-url='http://g/c.xml'", "#extm3u",
    )
    private val extinf = listOf(
        "#EXTINF:-1 tvg-id=\"x.y\" tvg-name=\"Ch One\" tvg-logo='http://l/1.png' group-title=\"News, World\" tvg-chno=12 catchup=append catchup-days=\"2\",Title, with comma",
        "#EXTINF:123.5,Plain", "#extinf:0 key=bare key2=\"unterminated,Title", "#EXTINF:-1,", "#EXTINF:",
        "#EXTINF:-1 a=1 A=2 b=\"x y\" c='z',Dup keys", "#EXTINF:-1 tvg-id=x group-title=Films,Café ✓",
        "#EXTINF:+5 tvg-shift=-1 channel-number=\"7\" logo=\"http://l/2\" http-user-agent=\"AttrUA\" http-referrer=r,  Spaced  ",
        "#EXTINF:-1 tvg-chno=abc catchup-source=\"http://c/{utc}\",Catch", "#EXTINF:1e5,Exp", "#EXTINF:-.5 ,Dot",
    )
    private val other = listOf(
        "#EXTGRP:Films", "#EXTGRP:   ", "#EXTVLCOPT:http-user-agent=UA/1.0", "#EXTVLCOPT:http-referrer=http://r/", "#EXTVLCOPT:http-origin=http://o",
        "#KODIPROP:inputstream.adaptive.license_type=clearkey", "#KODIPROP:inputstream.adaptive.license_key=0123456789abcdef0123456789abcdef:fedcba9876543210fedcba9876543210",
        "#KODIPROP:inputstream.adaptive.stream_headers=User-Agent=a%20b&X-Token=y&Referer=http%3A%2F%2Fr", "#EXTHTTP:{\"Referer\":\"r\",\"X-Y\":\"z\\\"q\"}",
        "# a comment", "#EXT-X-SOMETHING:1", "", "   ", "\t",
    )
    private val urls = listOf(
        "http://h/x.ts", "https://h/a?b=c&d=e", "rtmp://x/live", "udp://@239.0.0.1:1234", "ftp://no/x", "not a url", "http://with space/x",
        "HTTP://UPPER/x", "file:///sdcard/x.mp4", "content://media/1", "  http://h/trimmed.ts  ", "srt://h:9000?mode=caller",
    )

    private fun playlist(r: Random): ByteArray {
        val eol = listOf("\n", "\r\n", "\r")
        val sb = StringBuilder()
        if (r.nextInt(4) != 0) sb.append(headers.random(r)).append(eol.random(r))
        repeat(r.nextInt(1, 40)) {
            when (r.nextInt(10)) {
                in 0..4 -> { sb.append(extinf.random(r)).append(eol.random(r)); repeat(r.nextInt(3)) { sb.append(other.random(r)).append(eol.random(r)) }; sb.append(urls.random(r)) }
                in 5..6 -> sb.append(urls.random(r))
                7 -> sb.append(other.random(r))
                8 -> sb.append(extinf.random(r))
                else -> sb.append(headers.random(r))
            }
            sb.append(eol.random(r))
        }
        if (r.nextBoolean()) sb.setLength(sb.length - 1) // no line end at the end
        return sb.toString().toByteArray()
    }

    @Test fun `400 random playlists - native and Kotlin give the same entries and problems`() {
        assumeTrue("native library not available in this run", NativeBridge.available)
        var entries = 0
        for (seed in 0 until 400) {
            val bytes = playlist(Random(seed))
            val (nr, ne) = parse(native, bytes)
            val (kr, ke) = parse(kotlin, bytes)
            assertWithMessage("seed $seed engine").that(nr.engine).isEqualTo("native")
            assertWithMessage("seed $seed entries:\n${String(bytes)}").that(ne).containsExactlyElementsIn(ke).inOrder()
            assertWithMessage("seed $seed report").that(nr.copy(engine = "kotlin")).isEqualTo(kr)
            entries += ne.size
        }
        assertThat(entries).isAtLeast(2_000) // the corpus really exercised entries
    }
}
