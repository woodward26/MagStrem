package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.HdrFormat
import org.junit.Test

class StreamTagsTest {
    @Test fun `reads what a release name states`() {
        val t = StreamTags.parse("Dune.Part.Two.2024.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.Atmos.7.1", "💾 58.2 GB 👤 312")
        assertThat(t.height).isEqualTo(2160)
        assertThat(t.hdr).isEqualTo(HdrFormat.DOLBY_VISION)
        assertThat(t.release).isEqualTo("REMUX")
        assertThat(t.atmos).isTrue()
        assertThat(t.audio).isEqualTo("TrueHD")
        assertThat(t.codec).isEqualTo("HEVC")
        assertThat(t.sizeBytes).isEqualTo((58.2 * (1L shl 30)).toLong())
        assertThat(t.seeders).isEqualTo(312)
        assertThat(t.badges).containsExactly("4K", "Dolby Vision", "REMUX", "Dolby Atmos", "HEVC").inOrder()
    }

    @Test fun `web releases and plain names`() {
        val web = StreamTags.parse("Show S01E02 1080p WEB-DL DDP5.1 H.264")
        assertThat(web.height).isEqualTo(1080)
        assertThat(web.release).isEqualTo("WEB-DL")
        assertThat(web.audio).isEqualTo("DD+")
        assertThat(web.codec).isEqualTo("H.264")
        assertThat(web.hdr).isNull()
        assertThat(StreamTags.parse("HDR10+ 4K x265 DTS-X").let { listOf(it.hdr, it.audio) }).containsExactly(HdrFormat.HDR10_PLUS, "DTS:X").inOrder()
        assertThat(StreamTags.parse("Direct link")).isEqualTo(StreamTags())
        assertThat(StreamTags.parse(null, "")).isEqualTo(StreamTags())
    }

    @Test fun `nothing is read into words that only look alike`() {
        val t = StreamTags.parse("The DVD Collection", "Hardware review")
        assertThat(t.hdr).isNull()
        assertThat(t.height).isNull()
    }

    @Test fun `rank orders resolution, then HDR, then remux`() {
        val list = listOf("720p WEBRip", "2160p WEB-DL HDR10", "1080p BluRay", "2160p REMUX DV", "2160p WEB-DL").map { StreamTags.parse(it) }
        assertThat(list.sortedByDescending { it.rank }.map { listOf(it.height, it.hdr?.name, it.release) }).containsExactly(
            listOf(2160, "DOLBY_VISION", "REMUX"), listOf(2160, "HDR10", "WEB-DL"), listOf(2160, null, "WEB-DL"), listOf(1080, null, "BluRay"), listOf(720, null, "WEBRip"),
        ).inOrder()
        assertThat(StreamTags.sizeLabel(700L shl 20)).isEqualTo("700 MB")
    }
}
