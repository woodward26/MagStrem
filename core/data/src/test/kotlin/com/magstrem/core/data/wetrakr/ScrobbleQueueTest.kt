package com.magstrem.core.data.wetrakr

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.wetrakr.ScrobbleQueue.Entry
import org.junit.Test

class ScrobbleQueueTest {
    private var next = 0L
    private fun e(action: String, media: String = "dune", progress: Double = 10.0) = Entry(++next, action, media, progress)
    private fun kept(entries: List<Entry>) = (entries.map { it.id } - ScrobbleQueue.redundant(entries)).map { id -> entries.first { it.id == id } }.map { it.action + "@" + it.progress.toInt() }

    @Test fun `one waiting event, or a plain start and stop, is sent as it is`() {
        assertThat(ScrobbleQueue.redundant(listOf(e("start")))).isEmpty()
        assertThat(ScrobbleQueue.redundant(listOf(e("start", progress = 1.0), e("stop", progress = 95.0)))).isEmpty()
        assertThat(ScrobbleQueue.redundant(emptyList())).isEmpty()
    }

    @Test fun `a backlog keeps the first and the last event of each viewing and drops the pauses and resumes between`() {
        val night = listOf(
            e("start", progress = 1.0), e("pause", progress = 20.0), e("start", progress = 20.0), e("pause", progress = 55.0),
            e("start", progress = 55.0), e("stop", progress = 96.0),
        )
        assertThat(kept(night)).containsExactly("start@1", "stop@96").inOrder()
        // Left paused, never finished: where it was left is what counts.
        val unfinished = listOf(e("start", progress = 2.0), e("pause", progress = 10.0), e("start", progress = 10.0), e("pause", progress = 40.0))
        assertThat(kept(unfinished)).containsExactly("start@2", "pause@40").inOrder()
    }

    @Test fun `two viewings of one title stay two, and other titles are not mixed in`() {
        val entries = listOf(
            e("start", "dune", 1.0), e("start", "alien", 3.0), e("pause", "dune", 30.0), e("start", "dune", 30.0), e("stop", "dune", 97.0),
            e("pause", "alien", 12.0), e("start", "dune", 1.0), e("stop", "dune", 98.0), e("start", "alien", 12.0), e("stop", "alien", 90.0),
        )
        val drop = ScrobbleQueue.redundant(entries)
        val left = entries.filter { it.id !in drop }
        assertThat(left.filter { it.media == "dune" }.map { it.action + "@" + it.progress.toInt() }).containsExactly("start@1", "stop@97", "start@1", "stop@98").inOrder()
        assertThat(left.filter { it.media == "alien" }.map { it.action + "@" + it.progress.toInt() }).containsExactly("start@3", "stop@90").inOrder()
    }

    @Test fun `an event queued twice in a row is sent once`() {
        assertThat(kept(listOf(e("start", progress = 1.0), e("stop", progress = 96.0), e("stop", progress = 96.0)))).containsExactly("start@1", "stop@96").inOrder()
        assertThat(kept(listOf(e("start", progress = 5.0), e("start", progress = 5.0)))).containsExactly("start@5")
        // Same action at a different point is a real event (a seek), not a repeat.
        assertThat(kept(listOf(e("start", progress = 5.0), e("start", progress = 60.0)))).containsExactly("start@5", "start@60").inOrder()
    }
}
