package com.magstrem.data.playlists

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.PlaylistEntry
import com.magstrem.core.model.PlaylistFormat
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream

class PlaylistParserTest {
    private val parser = PlaylistParser { KXmlParser() }

    private fun parse(bytes: ByteArray, hint: String? = null): Pair<com.magstrem.core.model.ParseReport, List<PlaylistEntry>> {
        val out = mutableListOf<PlaylistEntry>()
        val report = parser.parse(ByteArrayInputStream(bytes), hint) { out += it }
        return report to out
    }

    @Test fun `extended m3u with attributes, options and edge cases`() {
        val m3u = """
            #EXTM3U url-tvg="http://epg.example/guide.xml.gz,http://epg2.example/g.xml" x-tvg-url="http://epg.example/guide.xml.gz"
            #EXTINF:-1 tvg-id="BBCOne.uk" tvg-name="BBC One" tvg-logo="http://l/bbc1.png" group-title="UK, General" tvg-chno="101" catchup="default" catchup-days="7",BBC One HD
            #EXTVLCOPT:http-user-agent=Mozilla/5.0 (Test)
            #EXTVLCOPT:http-referrer=http://ref.example/
            http://provider.example/live/u/p/1.ts
            #EXTINF:0 tvg-id=CNN.us group-title=News,CNN, International
            #EXTGRP:Ignored because group-title wins
            http://provider.example/live/u/p/2.m3u8
            #EXTINF:-1,No Group Channel
            #EXTGRP:Fallback Group
            #EXTHTTP:{"User-Agent":"UA-2","X-Token":"abc"}
            https://cdn.example/stream.m3u8
            #EXTINF:-1,Broken scheme
            ftp://files.example/channel.ts
            #EXTINF:-1,Dangling without url
            http://bare.example/path/plain-channel.ts
        """.trimIndent()
        val (report, entries) = parse(m3u.toByteArray())

        assertThat(report.format).isEqualTo(PlaylistFormat.M3U)
        assertThat(report.header.epgUrls).containsExactly("http://epg.example/guide.xml.gz", "http://epg2.example/g.xml").inOrder()
        assertThat(entries).hasSize(4)

        val bbc = entries[0]
        assertThat(bbc.title).isEqualTo("BBC One HD")
        assertThat(bbc.tvgId).isEqualTo("BBCOne.uk")
        assertThat(bbc.group).isEqualTo("UK, General")
        assertThat(bbc.channelNumber).isEqualTo(101)
        assertThat(bbc.userAgent).isEqualTo("Mozilla/5.0 (Test)")
        assertThat(bbc.referrer).isEqualTo("http://ref.example/")
        assertThat(bbc.catchup?.days).isEqualTo(7)

        assertThat(entries[1].title).isEqualTo("CNN, International")
        assertThat(entries[1].tvgId).isEqualTo("CNN.us")
        assertThat(entries[1].group).isEqualTo("News")

        assertThat(entries[2].group).isEqualTo("Fallback Group")
        assertThat(entries[2].userAgent).isNull()
        assertThat(entries[2].headers).containsEntry("X-Token", "abc")

        // "Dangling without url" is consumed by the following bare URL line, which is valid M3U.
        assertThat(entries[3].title).isEqualTo("Dangling without url")
        assertThat(report.skippedCount).isEqualTo(1)
        assertThat(report.problems.single().reason).contains("unsupported scheme")
    }

    @Test fun `pipe headers after the address and spaces inside it keep the channel`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Sports",Pipe UA
            http://p.example/live/1.ts|User-Agent=Mozilla/5.0 (Linux; Android 12)&Referer=http://site.example/&X-Forwarded-For=1.2.3.4
            #EXTINF:-1,Encoded UA
            http://p.example/live/2.ts|user-agent=Box%2F1.0%20Pro
            #EXTINF:-1,Space in path
            http://p.example/live/My Channel.m3u8
            #EXTINF:-1,VLC option wins
            #EXTVLCOPT:http-user-agent=FromOption
            http://p.example/live/3.ts|User-Agent=FromPipe
        """.trimIndent()
        val (report, entries) = parse(m3u.toByteArray())
        assertThat(report.skippedCount).isEqualTo(0)
        assertThat(entries).hasSize(4)
        assertThat(entries[0].url).isEqualTo("http://p.example/live/1.ts")
        assertThat(entries[0].userAgent).isEqualTo("Mozilla/5.0 (Linux; Android 12)")
        assertThat(entries[0].referrer).isEqualTo("http://site.example/")
        assertThat(entries[0].headers).containsEntry("X-Forwarded-For", "1.2.3.4")
        assertThat(entries[1].userAgent).isEqualTo("Box/1.0 Pro")
        assertThat(entries[2].url).isEqualTo("http://p.example/live/My%20Channel.m3u8")
        assertThat(entries[3].userAgent).isEqualTo("FromOption")
    }

    @Test fun `latin-1 encoded playlist is decoded`() {
        val bytes = "#EXTM3U\n#EXTINF:-1,Télé Québec\nhttp://x/1.ts\n".toByteArray(Charsets.ISO_8859_1)
        val (report, entries) = parse(bytes)
        assertThat(report.charset).isEqualTo("windows-1252")
        assertThat(entries.single().title).isEqualTo("Télé Québec")
    }

    @Test fun `utf-8 BOM is stripped`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "#EXTM3U\n#EXTINF:-1,Ünïcode\nhttp://x/1.ts".toByteArray()
        val (report, entries) = parse(bytes)
        assertThat(report.format).isEqualTo(PlaylistFormat.M3U)
        assertThat(entries.single().title).isEqualTo("Ünïcode")
    }

    @Test fun `pls in arbitrary key order`() {
        val pls = "[playlist]\nTitle2=Second\nFile2=http://x/2\nFile1=http://x/1\nTitle1=First\nLength1=-1\nNumberOfEntries=2\nVersion=2\n"
        val (report, entries) = parse(pls.toByteArray())
        assertThat(report.format).isEqualTo(PlaylistFormat.PLS)
        assertThat(entries.map { it.title }).containsExactly("First", "Second").inOrder()
    }

    @Test fun `txt with genre groups and multi-source lines`() {
        val txt = "News,#genre#\nCNN,http://x/cnn.m3u8\nBBC|http://x/bbc#http://y/bbc\nSports,#genre#\nhttp://x/espn.ts\n"
        val (report, entries) = parse(txt.toByteArray(), "list.txt")
        assertThat(report.format).isEqualTo(PlaylistFormat.TXT)
        assertThat(entries.map { it.title to it.group }).containsExactly(
            "CNN" to "News", "BBC" to "News", "BBC" to "News", "espn" to "Sports",
        ).inOrder()
    }

    @Test fun `xspf with vlc options`() {
        val xspf = """<?xml version="1.0" encoding="UTF-8"?>
            <playlist xmlns="http://xspf.org/ns/0/" xmlns:vlc="http://www.videolan.org/vlc/playlist/ns/0/" version="1">
              <trackList>
                <track><location>http://x/a.ts</location><title>Alpha</title><image>http://l/a.png</image><album>Group A</album>
                  <extension application="http://www.videolan.org/vlc/playlist/0"><vlc:option>http-user-agent=VLC-UA</vlc:option></extension>
                </track>
                <track><title>No location</title></track>
              </trackList>
            </playlist>"""
        val (report, entries) = parse(xspf.toByteArray())
        assertThat(report.format).isEqualTo(PlaylistFormat.XSPF)
        val a = entries.single()
        assertThat(a.title).isEqualTo("Alpha")
        assertThat(a.group).isEqualTo("Group A")
        assertThat(a.userAgent).isEqualTo("VLC-UA")
        assertThat(report.skippedCount).isEqualTo(1)
    }

    @Test fun `streams a 100k entry playlist without materialising it`() {
        val n = 100_000
        val header: InputStream = ByteArrayInputStream("#EXTM3U\n".toByteArray())
        val body = object : InputStream() {
            var i = 0
            var cur = ByteArray(0)
            var pos = 0
            override fun read(): Int {
                if (pos >= cur.size) {
                    if (i >= n) return -1
                    cur = "#EXTINF:-1 tvg-id=\"c$i\" group-title=\"G${i % 50}\",Channel $i HD\nhttp://h/live/u/p/$i.ts\n".toByteArray()
                    pos = 0; i++
                }
                return cur[pos++].toInt() and 0xFF
            }
        }
        var count = 0
        val start = System.nanoTime()
        val report = parser.parse(SequenceInputStream(header, body)) { count++ }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("PlaylistParser: $n entries in ${ms}ms")
        assertThat(report.entryCount).isEqualTo(n)
        assertThat(count).isEqualTo(n)
    }

    @Test fun `catch-up rule in the header applies to channels that do not set their own`() {
        val text = """
            #EXTM3U catchup="append" catchup-days="3" catchup-source="?utc={utc}"
            #EXTINF:-1 tvg-id="a",Inherits
            http://h/a.ts
            #EXTINF:-1 tvg-id="b" catchup="flussonic" catchup-days="1",Own rule
            http://h/b/index.m3u8
            #EXTINF:-1 tvg-id="c" catchup="shift",Type only
            http://h/c.ts
        """.trimIndent()
        val (_, entries) = parse(text.toByteArray())
        assertThat(entries[0].catchup).isEqualTo(com.magstrem.core.model.CatchupInfo("append", 3, "?utc={utc}"))
        assertThat(entries[1].catchup).isEqualTo(com.magstrem.core.model.CatchupInfo("flussonic", 1, "?utc={utc}"))
        assertThat(entries[2].catchup?.type).isEqualTo("shift")
        assertThat(entries[2].catchup?.days).isEqualTo(3) // the header's days
    }
}
