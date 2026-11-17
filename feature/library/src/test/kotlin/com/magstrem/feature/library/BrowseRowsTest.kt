package com.magstrem.feature.library

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.media.VodPool
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaQuality
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.VodContentType
import org.junit.Test

class BrowseRowsTest {
    private fun m(id: String, rating: Double? = null, genres: List<String> = emptyList(), uhd: Boolean = false, type: MediaType = MediaType.MOVIE) =
        MediaItem(MediaKey(1, id), type, id, serverRating = rating, genres = genres, quality = if (uhd) MediaQuality(uhd = true) else null)

    private fun pool(kind: LibraryKind, newest: List<MediaItem>, all: List<MediaItem>) = VodPool.of(kind.contentType, newest, all)

    @Test fun `shelves come in a fixed order and only with enough titles`() {
        val all = listOf(m("a", 8.1, listOf("Drama")), m("b", 7.0, listOf("Drama"), uhd = true), m("c", 9.0, listOf("Drama", "Crime")), m("d", null, listOf("Crime")), m("s", 8.0, type = MediaType.SERIES))
        val p = pool(LibraryKind.MOVIES, all.take(4), all)
        val rows = BrowseRows.build(LibraryKind.MOVIES, continuing = listOf(m("a")), picks = listOf(m("x"), m("y")), trending = listOf(m("c")), pool = p, random = p.all)
        assertThat(rows.map { it.id }).containsExactly("continue", "recent", "top", "genre:Drama", "random").inOrder()
        assertThat(rows.first { it.id == "recent" }.title).isEqualTo("New releases")
        assertThat(rows.first { it.id == "random" }.title).isEqualTo("Random movies")
        assertThat(rows.first { it.id == "top" }.items.map { it.title }).containsExactly("c", "a", "b").inOrder()
        // Series never appear on the movies page, whatever a row was given.
        assertThat(rows.flatMap { it.items }.none { it.type == MediaType.SERIES }).isTrue()
    }

    @Test fun `trending appears only when TMDB matched enough of the library`() {
        val all = (1..5).map { m("t$it", 7.0) }
        val p = pool(LibraryKind.MOVIES, emptyList(), all)
        assertThat(BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), p, emptyList()).map { it.id }).doesNotContain("trending")
        val rows = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), all.take(3), p, emptyList())
        assertThat(rows.first().id).isEqualTo("trending")
        assertThat(rows.first().title).isEqualTo("Trending movies")
    }

    @Test fun `4K comes only from a server's analysis of the file`() {
        val all = (1..4).map { m("u$it", uhd = true) } + m("plain 4K remux")
        val rows = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.MOVIES, emptyList(), all), emptyList())
        assertThat(rows.first { it.id == "uhd" }.items.map { it.title }).containsExactly("u1", "u2", "u3", "u4")
    }

    @Test fun `series page keeps series only, with its own titles`() {
        val all = listOf(m("s1", 8.0, type = MediaType.SERIES), m("s2", 7.0, type = MediaType.SERIES), m("s3", 6.0, type = MediaType.SERIES), m("film", 9.0))
        val p = pool(LibraryKind.SERIES, all, all)
        val rows = BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), p, p.all)
        assertThat(rows.single { it.id == "top" }.items.map { it.title }).containsExactly("s1", "s2", "s3").inOrder()
        assertThat(rows.single { it.id == "recent" }.title).isEqualTo("New episodes")
        assertThat(rows.single { it.id == "random" }.title).isEqualTo("Random shows")
        assertThat(rows.flatMap { it.items }.none { it.title == "film" }).isTrue()
    }

    @Test fun `a library too small for any shelf still shows its titles, and an empty one shows nothing`() {
        val one = m("only show", type = MediaType.SERIES)
        val rows = BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.SERIES, listOf(one), listOf(one)), listOf(one))
        assertThat(rows.map { it.id }).containsExactly("all")
        assertThat(rows.single().title).isEqualTo("All shows")
        assertThat(BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.SERIES, emptyList(), emptyList()), emptyList())).isEmpty()
    }
}
