package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SupportRedactionTest {
    private fun r(s: String) = SupportRedaction.line(s)

    @Test fun `provider addresses lose their host, path, login and token, and keep only the kind of stream`() {
        val out = r("play failed: http://user1:secret9@tv.best-iptv.example:8080/live/user1/secret9/4412.ts?token=abc123 (HTTP 403)")
        assertThat(out).doesNotContain("best-iptv")
        assertThat(out).doesNotContain("user1")
        assertThat(out).doesNotContain("secret9")
        assertThat(out).doesNotContain("4412")
        assertThat(out).doesNotContain("abc123")
        assertThat(out).doesNotContain("8080")
        assertThat(out).matches("""play failed: http://host-[0-9a-f]{4}/….ts \(HTTP 403\)""")
        assertThat(r("https://cdn.example.net/hls/9f8a7b6c5d4e3f2a1b0c/master.m3u8")).matches("""https://host-[0-9a-f]{4}/….m3u8""")
        assertThat(r("guide from https://epg.example.org/xmltv.php?username=bob&password=pw")).matches("""guide from https://host-[0-9a-f]{4}/….php""")
    }

    @Test fun `the same server reads the same everywhere, different servers differently`() {
        val a1 = r("http://tv.one.example/live/a/b/1.ts")
        val a2 = r("stalled on HTTP://TV.ONE.EXAMPLE:80/live/c/d/2.m3u8")
        val b = r("http://tv.two.example/live/a/b/1.ts")
        val tagA = Regex("host-[0-9a-f]{4}").find(a1)!!.value
        assertThat(a2).contains(tagA)
        assertThat(b).doesNotContain(tagA)
    }

    @Test fun `addresses on the home network, MAC addresses and e-mail addresses go too`() {
        val out = r("companion on 192.168.1.37:8089, box 00:1A:79:AB:CD:EF, account jane.doe+tv@mail.example.com, smb://nas.local/films/a.mkv, udp://239.0.0.1:1234")
        assertThat(out).doesNotContain("192.168.1.37")
        assertThat(out).doesNotContain("00:1A:79")
        assertThat(out).doesNotContain("jane")
        assertThat(out).doesNotContain("nas.local")
        assertThat(out).doesNotContain("239.0.0.1")
        assertThat(out).contains("mac-removed")
        assertThat(out).contains("<email>")
        assertThat(out).containsMatch("""companion on ip-[0-9a-f]{4}:8089""")
        assertThat(out).containsMatch("""smb://host-[0-9a-f]{4}/….mkv""")
        assertThat(out).containsMatch("""udp://ip-[0-9a-f]{4}/…""")
        assertThat(r("The server at 10.0.0.5. Next line.")).doesNotContain("10.0.0.5")
    }

    @Test fun `public data services keep their names, and ordinary text and version numbers are left alone`() {
        assertThat(r("GET https://api.themoviedb.org/3/movie/550?api_key=k123 -> 401")).isEqualTo("GET https://api.themoviedb.org/… -> 401")
        assertThat(r("https://site.api.espn.com/apis/site/v2/sports/hockey/nhl/scoreboard")).isEqualTo("https://site.api.espn.com/…")
        assertThat(r("MagStrem 0.31.0 (37), Media3 1.11.1, Android 14 (API 34), 1920x1080 @ 59.94 Hz, HEVC Main10 L5.1")).isEqualTo("MagStrem 0.31.0 (37), Media3 1.11.1, Android 14 (API 34), 1920x1080 @ 59.94 Hz, HEVC Main10 L5.1")
        assertThat(r("")).isEmpty()
        assertThat(SupportRedaction.lines(listOf("a", "http://x.example/y.ts"))).hasSize(2)
    }
}
