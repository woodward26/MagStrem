package com.magstrem.tv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.WatchProgress
import com.magstrem.feature.library.LibraryFilter
import com.magstrem.feature.library.LibraryUiState
import org.junit.Test

/** On demand "Show" choices: which of the loaded titles the wall keeps. */
class LibraryFilterTest {
    private fun item(id: String, type: MediaType = MediaType.MOVIE, progress: WatchProgress? = null, serverCompleted: Boolean = false, serverPositionMs: Long? = null) =
        MediaItem(MediaKey(1, id), type, id, progress = progress, serverCompleted = serverCompleted, serverPositionMs = serverPositionMs)

    private fun watched(id: String, done: Boolean) = WatchProgress(MediaKey(1, id), if (done) 100 else 40, 100, 0, done)

    private val items = listOf(
        item("new"),
        item("started", progress = watched("started", false)),
        item("finished", progress = watched("finished", true)),
        item("seen on the server", serverCompleted = true),
        item("started on the server", serverPositionMs = 300_000),
        item("folder", type = MediaType.FOLDER),
    )

    @Test fun `not watched yet keeps untouched titles and folders, started keeps what is in progress`() {
        val s = LibraryUiState(items = items)
        assertThat(s.shown).hasSize(6)
        assertThat(s.copy(filter = LibraryFilter.UNWATCHED).shown.map { it.title }).containsExactly("new", "folder").inOrder()
        assertThat(s.copy(filter = LibraryFilter.STARTED).shown.map { it.title }).containsExactly("started", "folder").inOrder()
    }
}
