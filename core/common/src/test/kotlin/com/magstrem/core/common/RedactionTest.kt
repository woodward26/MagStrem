package com.magstrem.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RedactionTest {
    @Test fun `redacts xtream path credentials`() {
        assertThat(Redaction.url("http://host:8080/live/alice/s3cret/1234.ts"))
            .isEqualTo("http://host:8080/live/***/***/1234.ts")
    }

    @Test fun `redacts query credentials and userinfo`() {
        val out = Redaction.url("https://bob:pw@host/get.php?username=bob&password=pw&type=m3u_plus")
        assertThat(out).doesNotContain("pw")
        assertThat(out).doesNotContain("bob")
        assertThat(out).contains("type=m3u_plus")
    }

    @Test fun `redacts urls embedded in text`() {
        val out = Redaction.text("Failed GET http://h/player_api.php?username=u&password=p: 401")
        assertThat(out).isEqualTo("Failed GET http://h/player_api.php?username=***&password=***: 401")
    }

    @Test fun `redacts media server tokens`() {
        val plex = Redaction.url("http://192.168.1.5:32400/library/parts/1/file.mkv?X-Plex-Token=abc123")
        assertThat(plex).doesNotContain("abc123")
        val jf = Redaction.url("http://nas:8096/Videos/1/stream?static=true&api_key=jtok")
        assertThat(jf).doesNotContain("jtok")
        assertThat(jf).contains("static=true")
    }
}
