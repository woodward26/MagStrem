package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.WatchProgress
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

    @Test fun `channel search bar - every word in the name, any case, accents ignored, or the start of a number`() {
        val list = listOf(ch(1, "Sky Sports Main Event", "Sports"), ch(12, "BBC One HD", "UK"), ch(120, "Télé Monde", "FR"), ch(3, "Sky News", "News"))
        assertThat(MultiViewPicking.matching(list, "")).isEqualTo(list)
        assertThat(MultiViewPicking.matching(list, "  sky ").map { it.id }).containsExactly(1L, 3L).inOrder()
        assertThat(MultiViewPicking.matching(list, "sports sky").map { it.id }).containsExactly(1L)
        assertThat(MultiViewPicking.matching(list, "tele").map { it.id }).containsExactly(120L)
        assertThat(MultiViewPicking.matching(list, "12").map { it.id }).containsExactly(12L, 120L).inOrder()
        assertThat(MultiViewPicking.matching(list, "cnn")).isEmpty()
    }

    private fun item(type: MediaType, title: String, year: Int? = null, series: String? = null, s: Int? = null, e: Int? = null) =
        MediaItem(MediaKey(1, title), type, title, year = year, seriesTitle = series, seasonNumber = s, episodeNumber = e)

    @Test fun `films and series - one line each, series and seasons open instead of playing`() {
        val film = item(MediaType.MOVIE, "Heat", 1995)
        val episode = item(MediaType.EPISODE, "Pilot", series = "Lost", s = 1, e = 1)
        val show = item(MediaType.SERIES, "Lost")
        val folder = item(MediaType.FOLDER, "Downloads")
        assertThat(MultiViewPicking.titleLine(film)).isEqualTo("Heat (1995)")
        assertThat(MultiViewPicking.titleLine(episode)).isEqualTo("Lost\u2003S1 E1\u2003Pilot")
        assertThat(MultiViewPicking.titleLine(show)).isEqualTo("Lost")
        assertThat(MultiViewPicking.offered(film) && MultiViewPicking.offered(episode) && MultiViewPicking.offered(show)).isTrue()
        assertThat(MultiViewPicking.offered(folder)).isFalse()
        assertThat(MultiViewPicking.opens(show)).isTrue()
        assertThat(MultiViewPicking.opens(episode)).isFalse()
        val resume = ResumeEntry(MediaKey(1, "x"), MediaType.EPISODE, "Pilot", "Lost", 1, 1, null, null, WatchProgress(MediaKey(1, "x"), 60_000, 120_000, 0, false))
        assertThat(MultiViewPicking.titleLine(resume)).isEqualTo("Lost\u2003S1 E1\u2003Pilot")
    }

    @Test fun `seasons and episodes in number order, unnumbered ones as listed`() {
        val eps = listOf(item(MediaType.EPISODE, "c", s = 1, e = 3), item(MediaType.EPISODE, "a", s = 1, e = 1), item(MediaType.EPISODE, "b", s = 1, e = 2))
        assertThat(MultiViewPicking.ordered(eps).map { it.title }).containsExactly("a", "b", "c").inOrder()
        val loose = listOf(item(MediaType.VIDEO, "z"), item(MediaType.VIDEO, "y"))
        assertThat(MultiViewPicking.ordered(loose).map { it.title }).containsExactly("z", "y").inOrder()
    }

    @Test fun `title tabs list no channels`() {
        val list = listOf(ch(1, "A", "G"))
        assertThat(MultiViewPicking.filtered(list, PickerFilter.TITLES, emptyList(), emptySet())).isEmpty()
        assertThat(MultiViewPicking.filtered(list, PickerFilter.SEARCH, emptyList(), emptySet())).isEmpty()
        assertThat(PickerFilter.entries.filter { it.channels }).containsExactly(PickerFilter.RECENT, PickerFilter.SPORTS, PickerFilter.ALL).inOrder()
    }
}
