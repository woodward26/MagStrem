package com.magstrem.feature.search

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.ProgrammeHit
import org.junit.Test

class ProgrammeSectionsTest {
    private val now = 1_000_000_000L
    private fun hit(title: String, start: Long, stop: Long) = ProgrammeHit(1, "News", 1, null, EpgProgramme("n", start, stop, title))

    @Test fun `on now and upcoming are split at the current time, each in start order`() {
        val later = hit("Later", now + 3_600_000, now + 7_200_000)
        val soon = hit("Soon", now + 60_000, now + 600_000)
        val airing = hit("Airing", now - 600_000, now + 600_000)
        val startsNow = hit("Starts now", now, now + 600_000)
        val split = ProgrammeSections.split(listOf(later, airing, soon, startsNow), now)
        assertThat(split.onNow.map { it.programme.title }).containsExactly("Airing", "Starts now").inOrder()
        assertThat(split.upcoming.map { it.programme.title }).containsExactly("Soon", "Later").inOrder()
    }

    @Test fun `a programme ending right now is no longer on`() {
        val ended = hit("Ended", now - 600_000, now)
        val split = ProgrammeSections.split(listOf(ended), now)
        assertThat(split.onNow).isEmpty()
        assertThat(split.upcoming).isEmpty()
    }
}
