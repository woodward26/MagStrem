package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FilmFactsTest {
    private fun words(f: FilmFacts, release: String? = null) = f.badges(release).map { it.words }

    @Test fun `a web film in 4K - every badge in reading order, the picture size and the source stand out`() {
        val f = FilmFacts(width = 3840, height = 1600, sdr = true, bitDepth = 10, codec = "HEVC", sound = "Dolby Digital+", channels = "5.1")
        val badges = f.badges("WEB-DL")
        assertThat(badges.map { it.words }).containsExactly("4K", "WEB-DL", "SDR", "10bit", "HEVC", "Dolby Digital+", "5.1").inOrder()
        assertThat(badges.filter { it.bright }.map { it.words }).containsExactly("4K", "WEB-DL").inOrder()
    }

    @Test fun `only what is known is shown`() {
        assertThat(words(FilmFacts())).isEmpty()
        // The range is not declared: neither HDR nor SDR is claimed. 8 bits is the norm and gets no badge.
        assertThat(words(FilmFacts(width = 1920, height = 1080, bitDepth = 8, codec = "H.264", sound = "AAC", channels = "Stereo")))
            .containsExactly("1080p", "H.264", "AAC", "Stereo").inOrder()
    }

    @Test fun `HDR takes the place of SDR, and Dolby Vision is not named twice`() {
        assertThat(words(FilmFacts(width = 3840, height = 2160, hdr = "HDR10", sdr = true, bitDepth = 10, codec = "HEVC"))).containsExactly("4K", "HDR10", "10bit", "HEVC").inOrder()
        assertThat(words(FilmFacts(width = 3840, height = 2160, hdr = "Dolby Vision", codec = "Dolby Vision"))).containsExactly("4K", "Dolby Vision").inOrder()
    }

    @Test fun `format names are set in two weights`() {
        fun sound(s: String) = FilmFacts(sound = s).badges(null).single()
        assertThat(sound("Dolby Digital+")).isEqualTo(FilmBadge("Dolby", " Digital+"))
        assertThat(sound("Dolby Atmos (DD+)")).isEqualTo(FilmBadge("Dolby", " Atmos"))
        assertThat(sound("DTS-HD")).isEqualTo(FilmBadge("DTS-HD"))
        assertThat(FilmFacts(bitDepth = 12).badges(null).single()).isEqualTo(FilmBadge("12", "bit"))
    }
}
