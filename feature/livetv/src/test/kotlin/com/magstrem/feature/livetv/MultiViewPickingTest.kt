package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.model.StreamQuality
import org.junit.Test

class MultiViewPickingTest {
    private fun ch(id: Long, name: String, group: String?) = Channel(
        id = id, playlistId = 1, remoteId = "r$id", number = id.toInt(), name = name, categoryId = null, categoryName = group,
        logoUrl = null, tvgId = null, epgChannelId = null, variantKey = name, quality = StreamQuality.UNKNOWN, isFavorite = false, catchupDays = null,
    )

    @Test fun `groups - All first, then the channels' groups in order of first appearance, blanks left out`() {
        val list = listOf(ch(1, "A", "Sports"), ch(2, "B", "News"), ch(3, "C", "Sports"), ch(4, "D", " "), ch(5, "E", null))
        assertThat(MultiViewPicking.categories(list).map { it.second }).containsExactly("All", "Sports", "News").inOrder()
        assertThat(MultiViewPicking.channelsIn(list, "Sports").map { it.id }).containsExactly(1L, 3L).inOrder()
        assertThat(MultiViewPicking.channelsIn(list, null)).hasSize(5)
    }

    @Test fun `quality badges come from whole words in the name`() {
        assertThat(MultiViewPicking.badges("FR: CANAL+ UHD")).containsExactly("UHD")
        assertThat(MultiViewPicking.badges("Sky Cinema 4K HDR")).containsExactly("UHD", "HDR").inOrder()
        assertThat(MultiViewPicking.badges("DAZN 1 HD")).isEmpty()
        assertThat(MultiViewPicking.badges("HDRadio Nights")).isEmpty() // not a whole word
    }

    @Test fun `filters - Sports by default while games are on, Recent in watch order, All as listed`() {
        val list = (1L..20L).map { ch(it, "C$it", "G") }
        assertThat(MultiViewPicking.defaultFilter(setOf(3L))).isEqualTo(PickerFilter.SPORTS)
        assertThat(MultiViewPicking.defaultFilter(emptySet())).isEqualTo(PickerFilter.ALL)
        assertThat(MultiViewPicking.filtered(list, PickerFilter.SPORTS, emptyList(), setOf(7L, 3L)).map { it.id }).containsExactly(3L, 7L).inOrder()
        // Recent keeps the watch order, drops channels no longer in the list, and stops at 15.
        val recent = listOf(9L, 99L) + (1L..20L).filter { it != 9L }
        val shown = MultiViewPicking.filtered(list, PickerFilter.RECENT, recent, emptySet()).map { it.id }
        assertThat(shown).hasSize(15)
        assertThat(shown.first()).isEqualTo(9L)
        assertThat(shown).doesNotContain(99L)
        assertThat(MultiViewPicking.filtered(list, PickerFilter.ALL, recent, setOf(3L))).isEqualTo(list)
    }
}
