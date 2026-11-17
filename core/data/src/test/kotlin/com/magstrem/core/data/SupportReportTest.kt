package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SupportReportTest {
    @Test fun `the report keeps what helps and nothing that identifies the viewer or their provider`() {
        val text = SupportReport.compose(
            sections = listOf(
                "App" to listOf("MagStrem 0.32.0 (38)"),
                "Playlists" to listOf("Playlist 1: XTREAM, 15120 channels, refreshed 12 min ago, last error: HTTP 403 from http://line.fast-tv.example:8080/get.php?username=bob77&password=hunter2"),
            ),
            log = listOf(
                "11-17 01:02:03.456 I/LivePlayer(1234): tuning http://line.fast-tv.example:8080/live/bob77/hunter2/9912.ts",
                "11-17 01:02:04.001 W/LivePlayer(1234): stalled while buffering; re-opening (attempt 1)",
                "11-17 01:02:05.220 I/Companion(1234): listening on 192.168.1.37:8089",
            ),
        )
        assertThat(text).contains("MagStrem 0.32.0 (38)")
        assertThat(text).contains("15120 channels")
        assertThat(text).contains("stalled while buffering; re-opening (attempt 1)")
        assertThat(text).contains("HTTP 403")
        for (secret in listOf("fast-tv", "bob77", "hunter2", "9912", "192.168.1.37", "8080")) assertThat(text).doesNotContain(secret)
        // The failing address and the one being tuned are the same server, and still read as the same one.
        val tags = Regex("host-[0-9a-f]{4}").findAll(text).map { it.value }.toList()
        assertThat(tags).hasSize(2)
        assertThat(tags.toSet()).hasSize(1)
        assertThat(text).contains("Check it before you share it")
    }

    @Test fun `a long log is cut to its newest lines, and a TV that gives no log says so`() {
        val long = SupportReport.compose(emptyList(), (1..1000).map { "line $it" })
        assertThat(long).doesNotContain("line 600\n")
        assertThat(long).contains("line 601\n")
        assertThat(long).contains("line 1000\n")
        assertThat(SupportReport.compose(emptyList(), emptyList())).contains("not available on this TV")
    }
}
