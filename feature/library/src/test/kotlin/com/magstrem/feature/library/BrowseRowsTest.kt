package com.magstrem.feature.library

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaQuality
import com.magstrem.core.model.MediaType
import org.junit.Test

class BrowseRowsTest {
    private fun m(id: String, rating: Double? = null, genres: List<String> = emptyList(), uhd: Boolean = false, type: MediaType = MediaType.MOVIE) =
        MediaItem(MediaKey(1, id), type, id, serverRating = rating, genres = genres, quality = if (uhd) MediaQuality(uhd = true) else null)

    @Test fun `shelves come in a fixed order and only with enough titles`() {
        val pool = listOf(m("a", 8.1, listOf("Drama")), m("b", 7.0, listOf("Drama"), uhd = true), m("c", 9.0, listOf("Drama", "Crime")), m("d", null, listOf("Crime")), m("s", 8.0, type = MediaType.SERIES))
        val rows = BrowseRows.build(LibraryKind.MOVIES, continuing = listOf(m("a")), picks = listOf(m("x"), m("y")), recent = pool.take(4), pool = pool)
        assertThat(rows.map { it.id }).containsExactly("continue", "recent", "top", "genre:Drama").inOrder()
        assertThat(rows.first { it.id == "top" }.items.map { it.title }).containsExactly("c", "a", "b").inOrder()
        // Series never appear on the movies page; 4K needs at least three verified titles.
        assertThat(rows.flatMap { it.items }.none { it.type == MediaType.SERIES }).isTrue()
    }

    @Test fun `4K comes only from a server's analysis of the file`() {
        val pool = (1..4).map { m("u$it", uhd = true) } + m("plain 4K remux")
        val rows = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), pool)
        assertThat(rows.first { it.id == "uhd" }.items.map { it.title }).containsExactly("u1", "u2", "u3", "u4")
    }

    @Test fun `series page keeps series only`() {
        val pool = listOf(m("s1", 8.0, type = MediaType.SERIES), m("s2", 7.0, type = MediaType.SERIES), m("s3", 6.0, type = MediaType.SERIES), m("film", 9.0))
        val rows = BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), pool)
        assertThat(rows.single { it.id == "top" }.items.map { it.title }).containsExactly("s1", "s2", "s3").inOrder()
    }
}
