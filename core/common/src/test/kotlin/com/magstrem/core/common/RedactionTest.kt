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
}
