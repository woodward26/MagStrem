package com.magstrem.tv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.WatchProgress
import com.magstrem.feature.library.LibraryFilter
import com.magstrem.feature.library.LibraryKind
import com.magstrem.core.model.MediaLibrary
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

    @Test fun `movies and tv series are shown apart`() {
        val libs = listOf(
            MediaLibrary(1, "vod:1", "Action", MediaType.MOVIE),
            MediaLibrary(1, "series:2", "Drama series", MediaType.SERIES),
            MediaLibrary(1, "home", "Home videos", MediaType.VIDEO),
        )
        val mixed = listOf(item("film"), item("show", MediaType.SERIES), item("clip", MediaType.VIDEO), item("folder", MediaType.FOLDER))
        val movies = LibraryUiState(libraries = libs, items = mixed)
        assertThat(movies.kindLibraries.map { it.name }).containsExactly("Action", "Home videos").inOrder()
        assertThat(movies.shown.map { it.title }).containsExactly("film", "clip", "folder").inOrder()
        val series = movies.copy(kind = LibraryKind.SERIES)
        assertThat(series.kindLibraries.map { it.name }).containsExactly("Drama series")
        assertThat(series.shown.map { it.title }).containsExactly("show", "folder").inOrder()
    }
}
