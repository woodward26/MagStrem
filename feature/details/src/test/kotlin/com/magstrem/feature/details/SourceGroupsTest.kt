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
}
