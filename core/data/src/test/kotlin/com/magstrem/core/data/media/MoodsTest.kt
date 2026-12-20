package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.VodContentType
import com.magstrem.core.model.WatchProgress
import org.junit.Test

class MoodsTest {
    private fun movie(id: String, vararg genres: String, minutes: Long? = null, watched: Boolean = false) =
        MediaItem(
            MediaKey(1, id), MediaType.MOVIE, "Film $id", genres = genres.toList(), runtimeMs = minutes?.let { it * 60_000 },
            progress = if (watched) WatchProgress(MediaKey(1, id), 100, 100, 0, completed = true) else null,
        )
    private fun show(id: String, vararg genres: String, minutes: Long? = null) =
        MediaItem(MediaKey(2, id), MediaType.SERIES, "Show $id", genres = genres.toList(), runtimeMs = minutes?.let { it * 60_000 })
    private fun mood(id: String) = Moods.all.first { it.id == id }

    @Test fun `source genres are read as plain tags whatever the spelling`() {
        assertThat(Moods.tokens("Sci-Fi & Fantasy")).containsExactly("science fiction", "fantasy")
        assertThat(Moods.tokens("Action & Adventure")).containsExactly("action", "adventure")
        assertThat(Moods.tokens("Romantic Comedy")).containsExactly("romance", "comedy")
        assertThat(Moods.tokens("Drama, Thriller")).containsExactly("drama", "thriller")
        assertThat(Moods.tokens("Science-Fiction")).containsExactly("science fiction")
        assertThat(Moods.tokens("War & Politics")).containsExactly("war", "politics")
        assertThat(Moods.tokens("  ")).isEmpty()
    }

    @Test fun `a title is in a mood only through its own genres, and avoided genres keep it out`() {
        assertThat(Moods.matches(mood("funny"), movie("a", "Comedy"))).isTrue()
        assertThat(Moods.matches(mood("funny"), movie("b", "Comedy", "Horror"))).isFalse()
        assertThat(Moods.matches(mood("scary"), movie("b", "Comedy", "Horror"))).isTrue()
        assertThat(Moods.matches(mood("mind"), show("c", "Sci-Fi & Fantasy"))).isTrue()
        assertThat(Moods.matches(mood("romantic"), movie("d", "Romantic comedy"))).isTrue()
        // No genres, no mood: nothing is guessed from the title.
        assertThat(Moods.all.filter { it.maxMinutes == null }.none { Moods.matches(it, movie("e")) }).isTrue()
    }

    @Test fun `short on time needs a runtime from the source and is for films only`() {
        val short = mood("short")
        assertThat(Moods.matches(short, movie("a", minutes = 88))).isTrue()
        assertThat(Moods.matches(short, movie("b", minutes = 95))).isTrue()
        assertThat(Moods.matches(short, movie("c", minutes = 140))).isFalse()
        assertThat(Moods.matches(short, movie("d"))).isFalse()
        assertThat(short.note).isEqualTo("95 minutes or less, from your sources")

        val shows = VodPool.of(VodContentType.SERIES, emptyList(), (1..5).map { show("$it", "Comedy", minutes = 25) })
        assertThat(Moods.shelves(shows).map { it.mood.id }).containsExactly("funny")
    }

    @Test fun `shelves offer only moods with enough titles, in the pool's order, leaving out finished ones`() {
        val pool = VodPool.of(
            VodContentType.MOVIE, emptyList(),
            listOf(
                movie("1", "Comedy", minutes = 90), movie("2", "Comedy", minutes = 100), movie("3", "Comedy", watched = true),
                movie("4", "Comedy"), movie("5", "Horror"), movie("6", "Comedy", minutes = 80), movie("7", "Thriller", minutes = 85),
            ),
        )
        val shelves = Moods.shelves(pool)
        assertThat(shelves.map { it.mood.id }).containsExactly("funny", "short").inOrder()
        assertThat(shelves[0].items.map { it.key.itemId }).containsExactly("1", "2", "4", "6").inOrder()
        assertThat(shelves[1].items.map { it.key.itemId }).containsExactly("1", "6", "7").inOrder()
        assertThat(shelves[0].mood.note).isEqualTo("From your sources' genres")
    }
}
