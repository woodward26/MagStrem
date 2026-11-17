package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.VodContentClassifier.Rule
import com.magstrem.core.model.VodContentType.MOVIE
import com.magstrem.core.model.VodContentType.SERIES
import org.junit.Test

class VodContentClassifierTest {
    private fun c(raw: VodRaw) = VodContentClassifier.classify(raw)

    @Test fun `xtream endpoints decide, whatever the title says`() {
        assertThat(c(VodRaw(VodSourceKind.XTREAM, "Breaking Bad S01E01 (fake)", endpoint = "get_vod_streams"))).isEqualTo(VodContentClassifier.Result(MOVIE, Rule.API_ENDPOINT))
        assertThat(c(VodRaw(VodSourceKind.XTREAM, "Dark", endpoint = "get_series"))).isEqualTo(VodContentClassifier.Result(SERIES, Rule.API_ENDPOINT))
        // A series with no season or episode data at all is still a series: the endpoint says so.
        assertThat(c(VodRaw(VodSourceKind.XTREAM, "Untitled show", endpoint = "get_series_info")).type).isEqualTo(SERIES)
    }

    @Test fun `declared types from servers, add-ons and stalker flags`() {
        assertThat(c(VodRaw(VodSourceKind.JELLYFIN, "x", declaredType = "Series"))).isEqualTo(VodContentClassifier.Result(SERIES, Rule.API_FLAG))
        assertThat(c(VodRaw(VodSourceKind.JELLYFIN, "x S02E03", declaredType = "Movie")).type).isEqualTo(MOVIE)
        assertThat(c(VodRaw(VodSourceKind.PLEX, "x", declaredType = "show")).type).isEqualTo(SERIES)
        assertThat(c(VodRaw(VodSourceKind.ADDON, "x", declaredType = "movie")).type).isEqualTo(MOVIE)
        assertThat(c(VodRaw(VodSourceKind.STALKER, "x", declaredType = "1")).type).isEqualTo(SERIES)      // is_series=1
        assertThat(c(VodRaw(VodSourceKind.STALKER, "x", declaredType = "series")).type).isEqualTo(SERIES) // vod_type=series
        assertThat(c(VodRaw(VodSourceKind.STALKER, "x", declaredType = "0")).type).isEqualTo(MOVIE)
    }

    @Test fun `m3u markers`() {
        assertThat(c(VodRaw(VodSourceKind.M3U, "Some Title", group = "Series | Netflix"))).isEqualTo(VodContentClassifier.Result(SERIES, Rule.M3U_MARKER))
        assertThat(c(VodRaw(VodSourceKind.M3U, "Some Title", group = "TV Shows"))).isEqualTo(VodContentClassifier.Result(SERIES, Rule.M3U_MARKER))
        assertThat(c(VodRaw(VodSourceKind.M3U, "Some Title", tag = "series")).type).isEqualTo(SERIES)
        // "Movies Series 2020" does not start with a marker: no M3U rule fires.
        assertThat(c(VodRaw(VodSourceKind.M3U, "Some Title", group = "Movies Series 2020")).rule).isEqualTo(Rule.DEFAULT)
    }

    @Test fun `episode heuristics - SxxExx, 1x02, numbers, season folders`() {
        assertThat(c(VodRaw(VodSourceKind.SMB, "The.Office.S03E07.720p.mkv"))).isEqualTo(VodContentClassifier.Result(SERIES, Rule.HEURISTIC))
        assertThat(c(VodRaw(VodSourceKind.SMB, "Friends 1x02.avi")).type).isEqualTo(SERIES)
        assertThat(c(VodRaw(VodSourceKind.SMB, "Episode.mkv", season = 1)).type).isEqualTo(SERIES)
        assertThat(c(VodRaw(VodSourceKind.SMB, "Pilot.mkv", path = "TV\\Lost\\Season 1\\Pilot.mkv")).type).isEqualTo(SERIES)
        // Resolutions and years are not episode numbers.
        assertThat(c(VodRaw(VodSourceKind.SMB, "Heat.1995.1920x1080.mkv")).rule).isEqualTo(Rule.DEFAULT)
        assertThat(c(VodRaw(VodSourceKind.SMB, "Ocean's 11 (2001).mkv")).rule).isEqualTo(Rule.DEFAULT)
    }

    @Test fun `ambiguous titles default to movie, are reported and counted`() {
        val seen = mutableListOf<VodRaw>()
        VodContentClassifier.onDefaulted = { seen += it }
        try {
            val raw = VodRaw(VodSourceKind.SMB, "Home video.mp4", sourceKey = "test-src")
            assertThat(c(raw)).isEqualTo(VodContentClassifier.Result(MOVIE, Rule.DEFAULT))
            assertThat(seen).containsExactly(raw)
            c(VodRaw(VodSourceKind.SMB, "Show.S01E01.mkv", sourceKey = "test-src"))
            val counts = VodContentClassifier.stats.getValue("test-src")
            assertThat(counts.movies.get()).isEqualTo(1)
            assertThat(counts.series.get()).isEqualTo(1)
            assertThat(counts.defaulted.get()).isEqualTo(1)
        } finally { VodContentClassifier.onDefaulted = null; VodContentClassifier.stats.remove("test-src") }
    }

    @Test fun `deterministic - same input, same answer`() {
        val raw = VodRaw(VodSourceKind.SMB, "Show.S01E01.mkv")
        repeat(5) { assertThat(c(raw)).isEqualTo(c(raw)) }
        assertThat(MediaItem(MediaKey(1, "a"), MediaType.EPISODE, "x").contentType).isEqualTo(SERIES)
        assertThat(MediaItem(MediaKey(1, "a"), MediaType.VIDEO, "x").contentType).isEqualTo(MOVIE)
    }
}
