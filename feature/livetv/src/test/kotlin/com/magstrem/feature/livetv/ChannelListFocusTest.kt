package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.ChannelCategory
import org.junit.Test

class ChannelListFocusTest {
    @Test fun `groups start with the shortcuts, All channels counts every group`() {
        val rows = ChannelListFocus.groupRows(listOf(ChannelCategory(7, 1, "News", 2), ChannelCategory(8, 1, "Sport", 5)), favourites = 3)
        assertThat(rows.map { it.name }).containsExactly("Favourites", "Recent", "All channels", "News", "Sport").inOrder()
        assertThat(rows.map { it.count }).containsExactly(3, null, 7, 2, 5).inOrder()
        assertThat(rows.map { it.id }).containsExactly(PlayerViewModel.FAVOURITES, PlayerViewModel.RECENT, PlayerViewModel.ALL_CHANNELS, 7L, 8L).inOrder()
    }

    @Test fun `live sport groups lead the list only while there are games`() {
        val rows = ChannelListFocus.groupRows(listOf(ChannelCategory(7, 1, "News", 2)), favourites = 0, liveGames = 3, myTeams = 1)
        assertThat(rows.map { it.name }).containsExactly("Live games", "My teams", "Favourites", "Recent", "All channels", "News").inOrder()
        assertThat(rows.take(2).map { it.count }).containsExactly(3, 1).inOrder()
        assertThat(ChannelListFocus.groupRows(emptyList(), favourites = 0, liveGames = 0, myTeams = 0).map { it.name }).containsExactly("Favourites", "Recent", "All channels").inOrder()
    }

    @Test fun `landing prefers where the cursor was left, then the channel playing, then the first`() {
        val ids = listOf(10L, 11L, 12L)
        assertThat(ChannelListFocus.landing(ids, remembered = 12, playing = 11)).isEqualTo(12)
        assertThat(ChannelListFocus.landing(ids, remembered = 99, playing = 11)).isEqualTo(11) // remembered channel gone (hidden)
        assertThat(ChannelListFocus.landing(ids, remembered = null, playing = 50)).isEqualTo(10)
        assertThat(ChannelListFocus.landing(emptyList(), remembered = 1, playing = 1)).isNull()
    }

    @Test fun `page keys jump a screenful and stop at the ends`() {
        val ids = (1L..20L).toList()
        assertThat(ChannelListFocus.page(ids, from = 5, delta = 8)).isEqualTo(13)
        assertThat(ChannelListFocus.page(ids, from = 18, delta = 8)).isEqualTo(20)
        assertThat(ChannelListFocus.page(ids, from = 3, delta = -8)).isEqualTo(1)
        assertThat(ChannelListFocus.page(ids, from = null, delta = 8)).isEqualTo(9)
        assertThat(ChannelListFocus.page(emptyList(), from = 1, delta = 8)).isNull()
    }
}
