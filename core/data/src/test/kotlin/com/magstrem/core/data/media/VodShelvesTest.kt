package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.VodContentType
import org.junit.Test

class VodShelvesTest {
    private fun movie(id: String, rating: Double? = null, genres: List<String> = emptyList(), tmdb: Long? = null, year: Int? = null, title: String = "Film $id") =
        MediaItem(MediaKey(1, id), MediaType.MOVIE, title, serverRating = rating, genres = genres, tmdbId = tmdb, year = year)
    private fun show(id: String, rating: Double? = null, genres: List<String> = emptyList()) =
        MediaItem(MediaKey(2, id), MediaType.SERIES, "Show $id", serverRating = rating, genres = genres)
    // A loose file classified as an episode: VIDEO media type, TV Shows content.
    private val looseEpisode = MediaItem(MediaKey(3, "x"), MediaType.VIDEO, "Lost S01E01", contentType = VodContentType.SERIES)

    private val mixed = listOf(movie("a", 7.0, listOf("Drama")), show("b", 9.0, listOf("Drama")), movie("c", 8.5, listOf("Action", "Drama")), looseEpisode, show("d"))

    @Test fun `no row ever mixes types`() {
        val movies = VodPool.of(VodContentType.MOVIE, newest = mixed.take(2), all = mixed)
        val series = VodPool.of(VodContentType.SERIES, newest = mixed.take(2), all = mixed)
        for (p in listOf(movies, series)) {
            val rows = listOf(VodShelves.newReleases(p), VodShelves.topRated(p), VodShelves.byGenre(p, "Drama"), VodShelves.random(p, 7, 10)) +
                VodShelves.genres(p).map { VodShelves.byGenre(p, it) }
            rows.flatten().forEach { assertThat(it.contentType).isEqualTo(p.type) }
        }
        assertThat(VodShelves.topRated(movies).map { it.key.itemId }).containsExactly("c", "a").inOrder()
        assertThat(series.all.map { it.key.itemId }).containsExactly("b", "x", "d")
        assertThat(VodShelves.genres(movies)).containsExactly("Drama", "Action").inOrder()
    }

    @Test fun `trending is the library's own titles in TMDB's order, by id or by title and year`() {
        val pool = VodPool.of(VodContentType.MOVIE, emptyList(), listOf(movie("m1", tmdb = 603), movie("m2", title = "EN - Heat (1995)", year = 1995), movie("m3", title = "Heat", year = 2026)))
        val trends = listOf(VodShelves.Trend(949, "Heat", 1995), VodShelves.Trend(603, "The Matrix", 1999), VodShelves.Trend(1, "Not in library", 2020))
        assertThat(VodShelves.trending(pool, trends).map { it.key.itemId }).containsExactly("m2", "m1").inOrder()
        assertThat(VodShelves.trending(pool, emptyList())).isEmpty()
    }

    @Test fun `random rows are stable for the session and independent per type`() {
        val many = (1..40).map { movie("m$it") }
        val pool = VodPool.of(VodContentType.MOVIE, emptyList(), many)
        // Same titles in another answer order: same shuffle.
        val reordered = VodPool.of(VodContentType.MOVIE, emptyList(), many.reversed())
        assertThat(VodShelves.random(pool, 42, 12)).isEqualTo(VodShelves.random(reordered, 42, 12))
        assertThat(VodShelves.random(pool, 42, 12)).isNotEqualTo(VodShelves.random(pool, 43, 12))

        val session = SessionShuffle { if (it == VodContentType.MOVIE) 1L else 2L }
        val first = session.row(pool, 12)
        val seriesPool = VodPool.of(VodContentType.SERIES, emptyList(), (1..40).map { show("s$it") })
        val seriesRow = session.row(seriesPool, 12)
        // Back to Movies: the same row, not a new shuffle, even if the pool came back in another order.
        assertThat(session.row(reordered, 12)).isEqualTo(first)
        assertThat(seriesRow.all { it.contentType == VodContentType.SERIES }).isTrue()
        assertThat(session.seed(VodContentType.MOVIE)).isNotEqualTo(session.seed(VodContentType.SERIES))
        session.reset()
        assertThat(session.row(pool, 12)).isEqualTo(first) // same seed after a reset: same order
    }
}
