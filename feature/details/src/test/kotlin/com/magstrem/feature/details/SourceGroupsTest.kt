package com.magstrem.feature.details

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.playback.StreamTags
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.model.StreamPlayability
import org.junit.Test

class SourceGroupsTest {
    private fun src(id: String, kind: SourceKind, provider: String, p: StreamPlayability = StreamPlayability.DIRECT) =
        VodSource(id, kind, provider, id, null, StreamTags.parse(null, null), null, playability = p)

    private val sources = listOf(
        src("lib", SourceKind.LIBRARY, "Xtream · Provider"),
        src("a1", SourceKind.ADDON, "Torrentio"),
        src("a2", SourceKind.ADDON, "Torrentio", StreamPlayability.DEBRID_REQUIRED),
        src("b1", SourceKind.ADDON, "Other", StreamPlayability.EXTERNAL_ONLY),
        src("b2", SourceKind.ADDON, "Other"),
    )

    @Test fun `your provider first, then one section per add-on, only playable by default`() {
        val playable = SourceGroups.arrange(sources, onlyPlayable = true)
        assertThat(playable.map { it.first }).containsExactly(SourceGroups.LIBRARY, "Torrentio", "Other").inOrder()
        assertThat(playable.flatMap { g -> g.second.map { it.id } }).containsExactly("lib", "a1", "b2").inOrder()
        val all = SourceGroups.arrange(sources, onlyPlayable = false)
        assertThat(all.flatMap { g -> g.second.map { it.id } }).containsExactly("lib", "a1", "a2", "b1", "b2").inOrder()
        assertThat(SourceGroups.hiddenCount(sources)).isEqualTo(2)
        // Never hides the provider's own stream because an add-on has one too.
        assertThat(SourceGroups.arrange(sources.take(1), true).single().second.single().id).isEqualTo("lib")
    }

    @Test fun `add-on sections follow the viewer's add-on order, unordered add-ons after`() {
        fun ranked(id: String, provider: String, priority: Int) =
            VodSource(id, SourceKind.ADDON, provider, id, null, StreamTags.parse(null, null), null, priority = priority)
        val list = listOf(ranked("x", "Unordered", Int.MAX_VALUE), ranked("o1", "Second", 1), ranked("f1", "First", 0), ranked("o2", "Second", 1))
        assertThat(SourceGroups.arrange(list, true).map { it.first }).containsExactly("First", "Second", "Unordered").inOrder()
        // Inside a section nothing moves.
        assertThat(SourceGroups.arrange(list, true).first { it.first == "Second" }.second.map { it.id }).containsExactly("o1", "o2").inOrder()
    }

    @Test fun `which links play - add-ons first, or one kind only`() {
        val addonsFirst = SourceGroups.arrange(sources, true, com.magstrem.core.model.VodLinks.ADDONS_FIRST)
        assertThat(addonsFirst.map { it.first }).containsExactly("Torrentio", "Other", SourceGroups.LIBRARY).inOrder()
        val providerOnly = SourceGroups.arrange(sources, false, com.magstrem.core.model.VodLinks.PROVIDER_ONLY)
        assertThat(providerOnly.flatMap { g -> g.second.map { it.id } }).containsExactly("lib")
        val addonsOnly = SourceGroups.arrange(sources, true, com.magstrem.core.model.VodLinks.ADDONS_ONLY)
        assertThat(addonsOnly.map { it.first }).containsExactly("Torrentio", "Other").inOrder()
    }

    @Test fun `torrent links count as playable once a debrid key is set, and the switch says what each hidden kind needs`() {
        val withDebrid = SourceGroups.arrange(sources, onlyPlayable = true, debridSet = true)
        assertThat(withDebrid.flatMap { g -> g.second.map { it.id } }).containsExactly("lib", "a1", "a2", "b2").inOrder()
        assertThat(SourceGroups.hiddenCount(sources, debridSet = true)).isEqualTo(1)
        assertThat(SourceGroups.hiddenLabel(sources, debridSet = false))
            .isEqualTo("Only playable · 1 torrent link hidden (add a debrid key in Settings → API keys) · 1 needs a browser")
        assertThat(SourceGroups.hiddenLabel(sources, debridSet = true)).isEqualTo("Only playable · 1 needs a browser")
    }
}
