package com.magstrem.core.recommendations

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BecauseYouWatchedTest {
    private data class R(val title: String, val reason: String)

    @Test fun `the largest because-you-watched group becomes the row, named after the title`() {
        val recs = listOf(
            R("Aliens", "Because you watched Alien"), R("Prometheus", "Because you watched Alien"), R("Life", "Because you watched Alien"),
            R("Arrival", "Because you watched Interstellar"), R("Gravity", "Because you watched Interstellar"),
            R("Up", "Because you like Animation"),
        )
        val row = BecauseYouWatched.pick(recs, { it.reason })!!
        assertThat(row.first).isEqualTo("Because you watched Alien")
        assertThat(row.second.map { it.title }).containsExactly("Aliens", "Prometheus", "Life").inOrder()
    }

    @Test fun `no history, a single pick, or genre-only reasons give no row`() {
        assertThat(BecauseYouWatched.pick(emptyList<R>(), { it.reason })).isNull()
        assertThat(BecauseYouWatched.pick(listOf(R("Aliens", "Because you watched Alien")), { it.reason })).isNull()
        assertThat(BecauseYouWatched.pick(listOf(R("Up", "Because you like Animation"), R("Coco", "Because you like Animation")), { it.reason })).isNull()
    }
}
