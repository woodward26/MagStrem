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
}
