package com.magstrem.feature.library

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.media.TitleAction
import com.magstrem.core.data.media.TitleActions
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
        // Three Drama films make a mood (Thoughtful), so Discover by mood has its place after the picks.
        assertThat(rows.map { it.id }).containsExactly("continue", "recent", "top", "mood", "genre:Drama", "random").inOrder()
        assertThat(rows.first { it.id == "mood" }.title).isEqualTo("Discover by mood")
        assertThat(rows.first { it.id == "mood" }.note).isEqualTo("From your sources' genres")
        assertThat(rows.first { it.id == "recent" }.title).isEqualTo("New releases")
        assertThat(rows.first { it.id == "random" }.title).isEqualTo("Random movies")
        assertThat(rows.first { it.id == "top" }.items.map { it.title }).containsExactly("c", "a", "b").inOrder()
        // Series never appear on the movies page, whatever a row was given.
        assertThat(rows.flatMap { it.items }.none { it.type == MediaType.SERIES }).isTrue()
    }

    @Test fun `My list sits after Continue watching, keeps its own order, holds one title, and only this tab's`() {
        val all = (1..4).map { m("f$it", 7.0) }
        val p = pool(LibraryKind.MOVIES, all, all)
        val saved = listOf(m("f3"), m("show", type = MediaType.SERIES), m("f1"))
        val rows = BrowseRows.build(LibraryKind.MOVIES, continuing = listOf(m("f2")), picks = emptyList(), trending = emptyList(), pool = p, random = emptyList(), saved = saved)
        assertThat(rows.map { it.id }.take(2)).containsExactly("continue", "mylist").inOrder()
        assertThat(rows[1].title).isEqualTo("My list")
        assertThat(rows[1].items.map { it.title }).containsExactly("f3", "f1").inOrder()
        // Shown as the sources have the title now (its rating here), not as it was saved.
        assertThat(rows[1].items.first().serverRating).isEqualTo(7.0)
        val shows = BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.SERIES, emptyList(), emptyList()), emptyList(), saved = saved)
        assertThat(shows.single().items.map { it.title }).containsExactly("show")
        // A saved title alone does not stand in for the library: a small library still shows all its titles.
        val small = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.MOVIES, emptyList(), listOf(m("only"))), emptyList(), saved = listOf(m("only")))
        assertThat(small.map { it.id }).containsExactly("mylist", "all").inOrder()
        // The viewer can hide it like any other row.
        assertThat(BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), p, emptyList(), hidden = setOf("mylist"), saved = saved).map { it.id }).doesNotContain("mylist")
    }

    @Test fun `a card's quick menu offers what applies to the title`() {
        val film = MediaItem(MediaKey(1, "f"), MediaType.MOVIE, "Sintel")
        assertThat(TitleActions("recent", film, saved = false, watched = false).entries.map { it.second })
            .containsExactly("Add to My list", "Mark watched", "Details").inOrder()
        assertThat(TitleActions("mylist", film, saved = true, watched = true).entries.map { it.second })
            .containsExactly("Remove from My list", "Mark unwatched", "Details").inOrder()
        val show = MediaItem(MediaKey(1, "s"), MediaType.SERIES, "Show")
        assertThat(TitleActions("top", show, saved = false, watched = false).entries.map { it.first })
            .containsExactly(TitleAction.MY_LIST, TitleAction.DETAILS).inOrder()
        val episode = MediaItem(MediaKey(1, "e"), MediaType.EPISODE, "Show\u2003Pilot")
        assertThat(TitleActions("continue", episode, saved = false, watched = false).entries.map { it.second })
            .containsExactly("Mark watched", "Remove from Continue watching", "Details").inOrder()
        val recording = MediaItem(MediaKey.recording(3), MediaType.MOVIE, "Recorded")
        assertThat(TitleActions("recent", recording, saved = false, watched = false).entries.map { it.first }).doesNotContain(TitleAction.MY_LIST)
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

    @Test fun `each add-on catalog is its own row in its own tab, and failed or empty catalogs say so`() {
        fun shelf(id: String, type: com.magstrem.core.model.VodContentType, items: List<MediaItem>, failed: Boolean = false, next: Int? = null) =
            com.magstrem.core.data.media.CatalogShelf("catalog:9:$id", "Cat $id", "Addon", 9, id, type, items, next, failed)
        val movies = (1..4).map { m("c$it") }
        val shelves = listOf(
            shelf("top", com.magstrem.core.model.VodContentType.MOVIE, movies, next = 30),
            shelf("new", com.magstrem.core.model.VodContentType.SERIES, listOf(m("s1", type = MediaType.SERIES))),
            shelf("down", com.magstrem.core.model.VodContentType.MOVIE, emptyList(), failed = true),
            shelf("none", com.magstrem.core.model.VodContentType.MOVIE, emptyList()),
        )
        val all = (1..3).map { m("p$it", 7.0) }
        val rows = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.MOVIES, all, all), emptyList(), shelves)
        val catalogRows = rows.filter { it.id.startsWith("catalog:") }
        assertThat(catalogRows.map { it.id }).containsExactly("catalog:9:top", "catalog:9:down", "catalog:9:none").inOrder() // the series one is not on Movies
        assertThat(catalogRows[0].note).isEqualTo("From Addon")
        assertThat(catalogRows[0].more).isTrue()
        assertThat(catalogRows[1].status).isEqualTo(RowStatus.FAILED)
        assertThat(catalogRows[2].status).isEqualTo(RowStatus.EMPTY)
        // App rows come first; add-on rows after, as peers.
        assertThat(rows.indexOfFirst { it.id == "recent" }).isLessThan(rows.indexOfFirst { it.id.startsWith("catalog:") })
        val tv = BrowseRows.build(LibraryKind.SERIES, emptyList(), emptyList(), emptyList(), pool(LibraryKind.SERIES, emptyList(), emptyList()), emptyList(), shelves)
        assertThat(tv.map { it.id }).containsExactly("catalog:9:new")
    }

    @Test fun `merged rows interleave their members in the first one's place, and the viewer's order and hidden rows apply`() {
        fun shelf(id: String, addon: String, items: List<MediaItem>, next: Int? = null) =
            com.magstrem.core.data.media.CatalogShelf("catalog:9:$id", "Cat $id", addon, 9, id, com.magstrem.core.model.VodContentType.MOVIE, items, next)
        val shelves = listOf(
            shelf("a", "One", listOf(m("a1"), m("a2"), m("shared"))),
            shelf("b", "Two", listOf(m("b1"), m("shared"), m("b2")), next = 30),
            shelf("c", "Three", listOf(m("c1"))),
        )
        val all = (1..3).map { m("p$it", 7.0) }
        val p = pool(LibraryKind.MOVIES, all, all)
        val merged = com.magstrem.core.model.CustomRow("custom:1", com.magstrem.core.model.VodContentType.MOVIE, "My films", listOf("catalog:9:a", "catalog:9:b"))
        val rows = BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), p, emptyList(), shelves, com.magstrem.core.model.RowLayout(custom = listOf(merged)))
        assertThat(rows.map { it.id }).containsExactly("recent", "top", "custom:1", "catalog:9:c").inOrder()
        val row = rows.single { it.id == "custom:1" }
        assertThat(row.title).isEqualTo("My films")
        assertThat(row.note).isEqualTo("From One + Two")
        assertThat(row.items.map { it.title }).containsExactly("a1", "b1", "a2", "shared", "b2").inOrder()
        assertThat(row.more).isTrue()
        // The viewer's order: named rows first in that order, the rest after in their own order; hidden rows left out.
        val ordered = BrowseRows.build(
            LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), p, emptyList(), shelves,
            com.magstrem.core.model.RowLayout(order = listOf("catalog:9:c", "custom:1", "gone"), custom = listOf(merged)), hidden = setOf("top"),
        )
        assertThat(ordered.map { it.id }).containsExactly("catalog:9:c", "custom:1", "recent").inOrder()
        // A merged row of the other tab, or one whose rows are all gone, changes nothing.
        val other = merged.copy(type = com.magstrem.core.model.VodContentType.SERIES)
        assertThat(BrowseRows.build(LibraryKind.MOVIES, emptyList(), emptyList(), emptyList(), p, emptyList(), shelves, com.magstrem.core.model.RowLayout(custom = listOf(other))).map { it.id })
            .containsExactly("recent", "top", "catalog:9:a", "catalog:9:b", "catalog:9:c").inOrder()
    }

    @Test fun `the TMDB invitation shows only after setup, without a key, until Not now`() {
        assertThat(TmdbInvite.show(storeLoaded = true, keySaved = false, dismissed = false, onboardingDone = true)).isTrue()
        assertThat(TmdbInvite.show(storeLoaded = false, keySaved = false, dismissed = false, onboardingDone = true)).isFalse() // never flashes before the key store loads
        assertThat(TmdbInvite.show(storeLoaded = true, keySaved = true, dismissed = false, onboardingDone = true)).isFalse()
        assertThat(TmdbInvite.show(storeLoaded = true, keySaved = false, dismissed = true, onboardingDone = true)).isFalse()
        assertThat(TmdbInvite.show(storeLoaded = true, keySaved = false, dismissed = false, onboardingDone = false)).isFalse()
    }
}
