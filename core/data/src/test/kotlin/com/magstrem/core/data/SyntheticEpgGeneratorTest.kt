package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SyntheticEpgGeneratorTest {
    private val london = ZoneId.of("Europe/London")

    @Test fun `continuous two-hour blocks on even hours cover the window`() {
        val from = ZonedDateTime.of(2026, 11, 16, 9, 40, 0, 0, london).toInstant().toEpochMilli()
        val to = from + 24 * 3_600_000L
        val blocks = SyntheticEpgGenerator.blocks("ch1", "UK: Sky Sports Main Event FHD", "Sports", from, to, london)
        assertThat(blocks.first().startMillis).isEqualTo(ZonedDateTime.of(2026, 11, 16, 8, 0, 0, 0, london).toInstant().toEpochMilli())
        assertThat(blocks.last().stopMillis).isAtLeast(to)
        blocks.zipWithNext().forEach { (a, b) -> assertThat(b.startMillis).isEqualTo(a.stopMillis) }
        assertThat(blocks.all { it.stopMillis - it.startMillis == SyntheticEpgGenerator.BLOCK_MS }).isTrue()
        assertThat(blocks).hasSize(13)
        // They name the channel and say there is no guide data; never a made-up programme, never "live".
        with(blocks.first()) {
            assertThat(title).isEqualTo("Sky Sports Main Event")
            assertThat(subTitle).isEqualTo("Sports\u2003No guide data")
            assertThat(synthetic).isTrue()
            assertThat(isLive).isFalse()
            assertThat(categories).isEmpty()
            assertThat(channelId).isEqualTo("ch1")
        }
    }

    @Test fun `titles keep the channel name and a 24-7 tag`() {
        assertThat(SyntheticEpgGenerator.titleFor("24/7 Friends HD")).isEqualTo("24/7\u2003Friends")
        assertThat(SyntheticEpgGenerator.titleFor("[DE] Das Erste (1080p)")).isEqualTo("Das Erste")
        assertThat(SyntheticEpgGenerator.titleFor("US | ESPN 4K")).isEqualTo("ESPN")
        assertThat(SyntheticEpgGenerator.titleFor("HD")).isEqualTo("HD") // nothing left: the name as given
        assertThat(SyntheticEpgGenerator.titleFor("Hadley TV")).isEqualTo("Hadley TV") // "HD" only as a word
    }

    @Test fun `clock changes and long windows never stall or run away`() {
        // The night the clocks go back in London (two 01:00s).
        val from = ZonedDateTime.of(2026, 10, 24, 20, 0, 0, 0, london).toInstant().toEpochMilli()
        val blocks = SyntheticEpgGenerator.blocks("c", "News", null, from, from + 12 * 3_600_000L, london)
        blocks.zipWithNext().forEach { (a, b) -> assertThat(b.startMillis).isEqualTo(a.stopMillis) }
        assertThat(blocks.all { it.stopMillis > it.startMillis }).isTrue()
        assertThat(blocks.first().subTitle).isEqualTo("No guide data")
        // A month asked for: at most eight days of placeholders.
        assertThat(SyntheticEpgGenerator.blocks("c", "News", null, from, from + 30L * 86_400_000L, london).size).isAtMost(8 * 12 + 1)
        assertThat(SyntheticEpgGenerator.blocks("c", "News", null, from, from, london)).isEmpty()
    }
}
