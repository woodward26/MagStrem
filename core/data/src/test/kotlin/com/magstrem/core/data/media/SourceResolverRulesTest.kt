package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.playback.StreamTags
import org.junit.Test

class SourceResolverRulesTest {
    private fun item(title: String, year: Int?) = MediaItem(MediaKey(1, title), MediaType.MOVIE, title, year = year)

    @Test fun `the same title elsewhere matches by normalised title and year`() {
        assertThat(SourceResolver.sameTitle(item("Blade Runner 2049", 2017), item("blade runner: 2049", 2017))).isTrue()
        assertThat(SourceResolver.sameTitle(item("Dune", 2021), item("Dune", 1984))).isFalse()
        assertThat(SourceResolver.sameTitle(item("Dune", null), item("Dune", 1984))).isTrue() // one side has no year
        assertThat(SourceResolver.sameTitle(item("Dune", 2021), item("Dune Part Two", 2021))).isFalse()
    }

    @Test fun `sources sort best first, library copies before equal add-on streams`() {
        fun src(id: String, kind: SourceKind, name: String) = VodSource(id, kind, "p", name, null, StreamTags.parse(name), null)
        val sorted = listOf(
            src("a", SourceKind.ADDON, "720p"), src("b", SourceKind.ADDON, "2160p HDR10"), src("c", SourceKind.LIBRARY, "1080p"),
            src("d", SourceKind.ADDON, "1080p"), src("e", SourceKind.ADDON, "2160p REMUX DV"),
        ).sortedWith(SourceResolver.ORDER)
        assertThat(sorted.map { it.id }).containsExactly("e", "b", "c", "d", "a").inOrder()
    }

    @Test fun `with add-on links first, an add-on stream wins a tie with a library copy, never better picture`() {
        fun src(id: String, kind: SourceKind, name: String) = VodSource(id, kind, "p", name, null, StreamTags.parse(name), null)
        val sorted = listOf(src("c", SourceKind.LIBRARY, "1080p"), src("d", SourceKind.ADDON, "1080p"), src("e", SourceKind.LIBRARY, "2160p"))
            .sortedWith(SourceResolver.order(com.magstrem.core.model.VodLinks.ADDONS_FIRST))
        assertThat(sorted.map { it.id }).containsExactly("e", "d", "c").inOrder()
    }

    @Test fun `the link choice cycles through all four and reads back from its name`() {
        val seen = generateSequence(com.magstrem.core.model.VodLinks.PROVIDER_FIRST) { it.next() }.take(5).toList()
        assertThat(seen.first()).isEqualTo(seen.last())
        assertThat(seen.take(4).toSet()).hasSize(4)
        assertThat(com.magstrem.core.model.VodLinks.of("ADDONS_ONLY")).isEqualTo(com.magstrem.core.model.VodLinks.ADDONS_ONLY)
        assertThat(com.magstrem.core.model.VodLinks.of(null)).isEqualTo(com.magstrem.core.model.VodLinks.PROVIDER_FIRST)
    }
}
