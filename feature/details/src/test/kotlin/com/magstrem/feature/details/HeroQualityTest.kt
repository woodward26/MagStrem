package com.magstrem.feature.details

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.model.HdrFormat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaQuality
import com.magstrem.core.model.MediaType
import com.magstrem.core.playback.StreamTags
import org.junit.Test

class HeroQualityTest {
    private val film = MediaItem(MediaKey(1, "f"), MediaType.MOVIE, "Film")

    private fun link(title: String, detail: String? = null, kind: SourceKind = SourceKind.ADDON) =
        VodSource("s", kind, "Open Links", title, detail, StreamTags.parse(title, detail), null)

    @Test fun `badges follow the add-on link Play picks, as its text names the file`() {
        val q = HeroQuality.of(film, link("Film 2160p DV Atmos DDP5.1 WEB-DL", "💾 18.2 GB"))!!
        assertThat(q.uhd).isTrue()
        assertThat(q.hdr).isEqualTo(HdrFormat.DOLBY_VISION)
        assertThat(q.atmos).isTrue()
        assertThat(q.channels).isEqualTo("5.1")
        assertThat(q.addon).isEqualTo("Open Links") // the caption says where the badges come from
    }

    @Test fun `a size or a codec is never read as a sound layout`() {
        assertThat(HeroQuality.channels("Film 1080p x264 7.1 GB")).isNull()
        assertThat(HeroQuality.channels("H.264 58.2 GB")).isNull()
        assertThat(HeroQuality.channels("TrueHD.7.1.Atmos")).isEqualTo("7.1")
        assertThat(HeroQuality.channels("Dolby TrueHD 7.1.4")).isEqualTo("7.1.4")
        assertThat(HeroQuality.channels("AAC2.0")).isNull() // stereo gets no badge
    }

    @Test fun `without an add-on pick, the library's own analysis of its copy`() {
        val lib = film.copy(quality = MediaQuality(width = 3840, height = 1600, hdr = HdrFormat.HDR10, audio = "Dolby TrueHD 7.1", atmos = true))
        val q = HeroQuality.of(lib, null)!!
        assertThat(q.uhd).isTrue() // named by width: a 3840×1600 film is 4K
        assertThat(q.hdr).isEqualTo(HdrFormat.HDR10)
        assertThat(q.channels).isEqualTo("7.1")
        assertThat(q.addon).isNull()
        assertThat(HeroQuality.of(film.copy(quality = MediaQuality(width = 1920, height = 1080)), null)!!.hd).isTrue()
    }

    @Test fun `nothing known, no badges`() {
        assertThat(HeroQuality.of(film, null)).isNull()
        assertThat(HeroQuality.of(film, link("Film"))).isNull()
        // A library copy picked as a link uses the library's analysis, not its title's words.
        assertThat(HeroQuality.of(film, link("Film 2160p", kind = SourceKind.LIBRARY))).isNull()
    }
}
