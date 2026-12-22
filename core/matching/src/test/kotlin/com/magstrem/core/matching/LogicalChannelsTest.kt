package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelHealth
import com.magstrem.core.model.StreamQuality
import org.junit.Test

class LogicalChannelsTest {
    private fun ch(id: Long, name: String, number: Int, fav: Boolean = false, offline: Boolean = false, played: String? = null) = Channel(
        id = id, playlistId = 1, remoteId = "r$id", number = number, name = name, categoryId = null, categoryName = null,
        logoUrl = null, tvgId = null, epgChannelId = null, variantKey = StreamVariants.variantKey(name),
        quality = StreamVariants.traits(name).quality, isFavorite = fav, catchupDays = null,
        health = if (offline) ChannelHealth(false, null, 1, played) else played?.let { ChannelHealth(null, null, null, it) },
    )

    @Test fun `groups variants keeping first-appearance order and picks the best primary`() {
        val list = listOf(
            ch(1, "Sports Network HD", 10), ch(2, "News 24", 11), ch(3, "Sports Network FHD", 12, fav = true),
            ch(4, "Sports Network 4K Backup", 13), ch(5, "Sports Network +1", 14),
        )
        val grouped = LogicalChannels.group(list)
        assertThat(grouped.map { it.primary.id }).containsExactly(3L, 2L, 5L).inOrder()
        val sports = grouped.first()
        assertThat(sports.variants.map { it.id }).containsExactly(3L, 1L, 4L).inOrder()
        assertThat(sports.primary.quality).isEqualTo(StreamQuality.FHD)
        assertThat(sports.primary.isFavorite).isTrue()
    }

    @Test fun `stream seen offline is not chosen as primary`() {
        val grouped = LogicalChannels.group(listOf(ch(1, "Movies FHD", 1, offline = true), ch(2, "Movies HD", 2)))
        assertThat(grouped.single().primary.id).isEqualTo(2L)
    }

    @Test fun `versions are ranked by the picture they really played at, the name's tag only when never played`() {
        // "FHD" that played at 720p loses to "HD" that played at 1080p; an unplayed "4K" keeps its name's rank.
        val grouped = LogicalChannels.group(listOf(
            ch(1, "Cinema FHD", 1, played = "720p50"), ch(2, "Cinema HD", 2, played = "1080p25"), ch(3, "Cinema SD", 3),
        ))
        assertThat(grouped.single().variants.map { it.id }).containsExactly(2L, 1L, 3L).inOrder()
        val unplayed4k = LogicalChannels.group(listOf(ch(1, "Cinema 4K", 1), ch(2, "Cinema HD", 2, played = "1080p25")))
        assertThat(unplayed4k.single().primary.id).isEqualTo(1L)
        assertThat(StreamQuality.ofVideoLabel("2160p60")).isEqualTo(StreamQuality.UHD)
        assertThat(StreamQuality.ofVideoLabel("576p25")).isEqualTo(StreamQuality.SD)
        assertThat(StreamQuality.ofVideoLabel("audio")).isNull()
        assertThat(StreamQuality.ofVideoLabel(null)).isNull()
    }

    @Test fun `at the same resolution the version with 50 pictures a second comes first`() {
        val grouped = LogicalChannels.group(listOf(
            ch(1, "Sports FHD", 1, played = "1080p25"), ch(2, "Sports FHD HEVC", 2, played = "1080p25"),
            ch(3, "Sports HD", 3, played = "1080p50"), ch(4, "Sports SD", 4, played = "720p60"),
        ))
        // 50 a second beats 25, a higher resolution still beats both, and HEVC only decides after that.
        assertThat(grouped.single().variants.map { it.id }).containsExactly(3L, 2L, 1L, 4L).inOrder()
        // Never played: the name says it.
        val named = LogicalChannels.group(listOf(ch(1, "Sports FHD", 1), ch(2, "Sports FHD 50fps", 2)))
        assertThat(named.single().primary.id).isEqualTo(2L)
    }

    @Test fun `a version that just failed goes last, and stays when there is no other`() {
        val list = listOf(ch(1, "Movies FHD", 1), ch(2, "Movies HD", 2), ch(3, "Drama HD", 3))
        val grouped = LogicalChannels.group(list, failed = setOf(1L, 3L))
        assertThat(grouped.map { it.primary.id }).containsExactly(2L, 3L).inOrder()
        assertThat(grouped.first().variants.map { it.id }).containsExactly(2L, 1L).inOrder()
    }
}
