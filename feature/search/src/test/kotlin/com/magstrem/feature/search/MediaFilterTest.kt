package com.magstrem.feature.search

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import org.junit.Test

class MediaFilterTest {
    private val results = listOf(
        MediaItem(MediaKey(1, "m1"), MediaType.MOVIE, "Heat"),
        MediaItem(MediaKey(1, "s1"), MediaType.SERIES, "Heat Wave"),
        MediaItem(MediaKey(2, "e1"), MediaType.EPISODE, "Heat Wave\u2003Pilot"),
        MediaItem(MediaKey(2, "v1"), MediaType.VIDEO, "heat.mkv"),
    )

    @Test fun `one query - All is the superset, Movies and TV Shows split it with nothing lost or shared`() {
        val s = SearchUiState(query = "heat", media = results)
        val all = s.shownMedia
        val movies = s.copy(mediaFilter = MediaFilter.MOVIES).shownMedia
        val shows = s.copy(mediaFilter = MediaFilter.SHOWS).shownMedia
        assertThat(all).isEqualTo(results) // default is All
        assertThat(movies.map { it.key.itemId }).containsExactly("m1", "v1").inOrder()
        assertThat(shows.map { it.key.itemId }).containsExactly("s1", "e1").inOrder()
        assertThat(movies.intersect(shows.toSet())).isEmpty()
        assertThat((movies + shows).toSet()).isEqualTo(all.toSet())
    }
}
