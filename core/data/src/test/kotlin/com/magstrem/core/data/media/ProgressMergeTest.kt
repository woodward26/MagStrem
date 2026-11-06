package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.WatchProgress
import org.junit.Test

class ProgressMergeTest {
    private val key = MediaKey(1, "m")
    private fun item(pos: Long? = null, at: Long? = null, done: Boolean = false) =
        MediaItem(key, MediaType.MOVIE, "M", runtimeMs = 6_000_000, serverPositionMs = pos, serverPlayedAt = at, serverCompleted = done)
    private fun local(pos: Long, at: Long) = WatchProgress(key, pos, 6_000_000, at, false)

    @Test fun `newest position wins in both directions`() {
        assertThat(ProgressMerge.merge(local(100_000, 50), item(900_000, 40), 99)).isEqualTo(ProgressMerge.Result.UseLocal(local(100_000, 50)))
        val r = ProgressMerge.merge(local(100_000, 50), item(900_000, 60), 99) as ProgressMerge.Result.UseServer
        assertThat(r.progress.positionMs).isEqualTo(900_000)
    }

    @Test fun `server state without a timestamp only fills a gap`() {
        assertThat(ProgressMerge.merge(local(100_000, 50), item(900_000, null), 99)).isInstanceOf(ProgressMerge.Result.UseLocal::class.java)
        val r = ProgressMerge.merge(null, item(900_000, null), 99) as ProgressMerge.Result.UseServer
        assertThat(r.progress.updatedAt).isEqualTo(99)
        assertThat(ProgressMerge.merge(null, item(), 99)).isEqualTo(ProgressMerge.Result.None)
    }

    @Test fun `watched on another device`() {
        val r = ProgressMerge.merge(local(100_000, 50), item(done = true, at = 70), 99) as ProgressMerge.Result.UseServer
        assertThat(r.progress.completed).isTrue()
    }
}
