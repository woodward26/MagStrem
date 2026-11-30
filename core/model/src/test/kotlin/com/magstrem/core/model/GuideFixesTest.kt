package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GuideFixesTest {
    @Test fun `a channel's own offset takes the place of its playlist's`() {
        val f = GuideFixes().withPlaylistOffset(1, 60).withChannelOffset(1, "espn", -30)
        assertThat(f.offsetMinutes(1, "espn")).isEqualTo(-30)
        assertThat(f.offsetMinutes(1, "cnn")).isEqualTo(60)
        assertThat(f.offsetMinutes(2, "espn")).isEqualTo(0)
        assertThat(f.offsetMillis(1, "cnn")).isEqualTo(3_600_000L)
        // Removing the channel's own: back to the playlist's.
        assertThat(f.withChannelOffset(1, "espn", null).offsetMinutes(1, "espn")).isEqualTo(60)
        // Zero for a playlist removes the entry.
        assertThat(f.withPlaylistOffset(1, 0).playlistOffsets).isEmpty()
    }

    @Test fun `offsets stay within twelve hours either way`() {
        assertThat(GuideFixes().withPlaylistOffset(1, 2_000).offsetMinutes(1, "x")).isEqualTo(720)
        assertThat(GuideFixes().withChannelOffset(1, "x", -2_000).offsetMinutes(1, "x")).isEqualTo(-720)
    }

    @Test fun `group settings by name, any case, and a default group is not stored`() {
        val f = GuideFixes().withGroup(1, "UK | Sports") { it.copy(name = "Sport", sort = ChannelSort.NAME, hidden = true) }
        assertThat(f.group(1, "uk | sports")).isEqualTo(GroupPrefs("Sport", ChannelSort.NAME, true))
        assertThat(f.group(2, "UK | Sports")).isEqualTo(GroupPrefs())
        val reset = f.withGroup(1, "UK | Sports") { GroupPrefs() }
        assertThat(reset.groups).isEmpty()
        // Renaming a group to its own name is no rename.
        assertThat(GuideFixes().withGroup(1, "News") { it.copy(name = " News ") }.groups).isEmpty()
    }

    @Test fun `fixes survive a save with awkward names`() {
        val f = GuideFixes()
            .withPlaylistOffset(7, -90).withChannelOffset(7, "id=1;2", 30)
            .withGroup(7, "A;B=C | Ñews") { it.copy(name = "Noticias ;=", sort = ChannelSort.RECENT) }
        val back = GuideFixes.decode(f.encode())
        assertThat(back).isEqualTo(f)
        assertThat(GuideFixes.decode("junk;po=x=1;g=only")).isEqualTo(GuideFixes())
        assertThat(GuideFixes.decode(null)).isEqualTo(GuideFixes())
    }

    @Test fun `offset labels`() {
        assertThat(GuideFixes.offsetLabel(0)).isEqualTo("No change")
        assertThat(GuideFixes.offsetLabel(90)).isEqualTo("+1 h 30 min")
        assertThat(GuideFixes.offsetLabel(-120)).isEqualTo("−2 h")
        assertThat(GuideFixes.offsetLabel(-30)).isEqualTo("−30 min")
    }

    private fun ch(id: Long, number: Int, name: String, fav: Boolean = false) = LogicalChannel(
        Channel(id, 1, "r$id", number, name, null, null, null, null, null, "k$id", StreamQuality.HD, fav, null),
        listOf(Channel(id, 1, "r$id", number, name, null, null, null, null, null, "k$id", StreamQuality.HD, fav, null)),
    )

    @Test fun `channel sorting`() {
        val rows = listOf(ch(1, 30, "Zulu"), ch(2, 10, "alpha", fav = true), ch(3, 20, "UK | Beta"), ch(4, 40, "Charlie", fav = true))
        fun ids(l: List<LogicalChannel>) = l.map { it.primary.id }
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.PLAYLIST))).containsExactly(1L, 2L, 3L, 4L).inOrder()
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.NUMBER))).containsExactly(2L, 3L, 1L, 4L).inOrder()
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.NAME))).containsExactly(2L, 4L, 3L, 1L).inOrder()
        // Sorted by the name shown (country tag removed): "Beta" before "Charlie".
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.NAME) { ChannelNames.clean(it, true) })).containsExactly(2L, 3L, 4L, 1L).inOrder()
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.FAVOURITES))).containsExactly(2L, 4L, 1L, 3L).inOrder()
        assertThat(ids(ChannelSorting.sort(rows, ChannelSort.RECENT, recent = listOf(3L, 1L)))).containsExactly(3L, 1L, 2L, 4L).inOrder()
    }
}
