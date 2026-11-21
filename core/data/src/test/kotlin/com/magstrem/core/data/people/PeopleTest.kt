package com.magstrem.core.data.people

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.data.metadata.PersonCreditDto
import com.magstrem.data.metadata.PersonDto
import org.junit.Test

class PeopleTest {
    private fun item(src: Long, id: String, title: String, year: Int?, tmdb: Long? = null, imdb: String? = null, type: MediaType = MediaType.MOVIE) =
        MediaItem(MediaKey(src, id), type, title, year = year, tmdbId = tmdb, imdbId = imdb)

    private val library = LibraryIndex(listOf(
        item(1, "a", "Inception", 2010, tmdb = 27205),
        item(2, "b", "Shutter Island", 2010), // no ids: title + year
        item(3, "b2", "Shutter Island", 2010), // a second copy in another source
        item(1, "c", "Titanic", 1953), // the 1953 film, not Cameron's 1997 one
        item(1, "d", "Les Misérables", 2012),
        item(1, "e", "The Departed", 2006, tmdb = 1422),
        item(1, "f", "Departed", 2006, tmdb = 99999), // same normalized title and year, different film
        item(1, "s", "The Revenant", 2015, type = MediaType.SERIES), // a series, not the film
        item(1, "x", "Blood Diamond", 2006, imdb = "tt0450259"),
    ))

    private fun credit(id: Long, title: String, year: Int?, dep: String = "Acting", job: String? = null, character: String? = "Lead", pop: Double = 1.0, isTv: Boolean = false, backdrop: String? = null, votes: Int = 100) =
        PersonCreditDto(id, isTv, title, year, year?.let { "$it-01-01" }, "p$id", backdrop, 7.5, votes, pop, if (dep == "Acting") character else null, job, dep)

    @Test fun `library matching - ids first, exact title and year, never a remake or an ambiguous title`() {
        assertThat(library.match(false, 27205, null, "Inception", 2010)!!.kind).isEqualTo(MatchKind.TMDB_ID)
        library.match(false, 11324, null, "Shutter Island", 2010)!!.let { assertThat(it.kind).isEqualTo(MatchKind.TITLE_YEAR); assertThat(it.copies).isEqualTo(2) }
        assertThat(library.match(false, 597, null, "Titanic", 1997)).isNull() // a remake / other film of another year
        assertThat(library.match(false, 82695, null, "Les Miserables", 2012)!!.kind).isEqualTo(MatchKind.TITLE_YEAR) // accents normalized
        assertThat(library.match(false, 1422, null, "The Departed", 2006)!!.kind).isEqualTo(MatchKind.TMDB_ID)
        assertThat(library.match(false, 5555, null, "The Departed", 2006)).isNull() // both copies know other TMDB ids
        assertThat(library.match(false, 281957, null, "The Revenant", 2015)).isNull() // the library has a series of that name
        assertThat(library.match(false, 1372, "tt0450259", "Blood Diamond", 2006)!!.kind).isEqualTo(MatchKind.IMDB_ID)
        assertThat(library.match(false, 1, null, "Unknown", null)).isNull()
        assertThat(LibraryIndex.normalize("The Wolf of Wall Street!")).isEqualTo("wolf of wall street")
        assertThat(LibraryIndex.normalize("Fast & Furious")).isEqualTo("fast and furious")
    }

    @Test fun `credits merge per title, keep every role and department, and filter and sort`() {
        val dto = PersonDto(
            6193, "Leonardo DiCaprio", "Bio", "1974-11-11", null, "Los Angeles", "Acting", "w", "h", null, emptyList<String>(),
            listOf(
                credit(27205, "Inception", 2010, pop = 80.0, backdrop = "bd-inception", votes = 35_000),
                credit(11324, "Shutter Island", 2010, pop = 50.0, votes = 20_000),
                credit(11324, "Shutter Island", 2010, dep = "Production", job = "Executive Producer", pop = 50.0),
                credit(64682, "The Great Gatsby", 2013, pop = 60.0),
                credit(1, "A Show", 2001, isTv = true, character = "Himself", pop = 5.0),
            ),
        )
        val p = PersonRepository.build(dto, library)
        assertThat(p.filmography.map { it.title }).containsExactly("Inception", "The Great Gatsby", "Shutter Island", "A Show").inOrder()
        val shutter = p.filmography.single { it.tmdbId == 11324L }
        assertThat(shutter.roles).containsExactly("Lead", "Executive Producer")
        assertThat(shutter.departments).containsExactly("Acting", "Production")
        assertThat(shutter.inLibrary).isTrue()
        assertThat(p.filmography.single { it.title == "The Great Gatsby" }.inLibrary).isFalse()
        assertThat(p.heroBackdrop).isEqualTo("bd-inception") // their own most popular credit's backdrop
        assertThat(p.departments.first()).isEqualTo("Acting")
        // Known for: most-voted in their main department, not what happens to be trending.
        assertThat(p.knownFor.map { it.title }.take(2)).containsExactly("Inception", "Shutter Island").inOrder()

        val filters = PersonRepository.filters(p.filmography)
        assertThat(filters).containsExactly(FilmographyFilter.ALL, FilmographyFilter.MOVIES, FilmographyFilter.TV, FilmographyFilter.ACTING, FilmographyFilter.PRODUCTION, FilmographyFilter.IN_LIBRARY).inOrder()
        assertThat(p.filmography.filter(FilmographyFilter.IN_LIBRARY::accepts).map { it.title }).containsExactly("Inception", "Shutter Island")
        assertThat(PersonRepository.sorted(p.filmography, FilmographySort.NEWEST).first().title).isEqualTo("The Great Gatsby")
        assertThat(PersonRepository.sorted(p.filmography, FilmographySort.OLDEST).first().title).isEqualTo("A Show")
        assertThat(PersonRepository.sorted(p.filmography, FilmographySort.IN_LIBRARY).take(2).map { it.title }).containsExactly("Inception", "Shutter Island").inOrder()
        assertThat(PersonRepository.sorted(p.filmography, FilmographySort.TITLE).first().title).isEqualTo("A Show")
    }

    @Test fun `studio and genre pages match TMDB titles to the library and gather its films by genre`() {
        val titles = DiscoveryRepository.titles(
            listOf(com.magstrem.core.model.MetadataTitle(27205, false, "Inception", 2010, null), com.magstrem.core.model.MetadataTitle(597, false, "Titanic", 1997, null)),
            library,
        )
        assertThat(titles.map { it.match != null }).containsExactly(true, false).inOrder()
        assertThat(titles.first().key).isEqualTo("movie:27205")
        val films = listOf(
            MediaItem(MediaKey(1, "h1"), MediaType.MOVIE, "Alien", year = 1979, genres = listOf("Horror", "Science Fiction"), tmdbId = 348),
            MediaItem(MediaKey(2, "h2"), MediaType.MOVIE, "Alien", year = 1979, genres = listOf(" horror "), tmdbId = 348), // another source's copy
            MediaItem(MediaKey(1, "h3"), MediaType.MOVIE, "Heat", year = 1995, genres = listOf("Crime")),
            MediaItem(MediaKey(1, "h4"), MediaType.MOVIE, "Horror Express", year = 1972, genres = listOf("Horror Comedy")), // not the same genre
        )
        assertThat(DiscoveryRepository.inGenre(films, "Horror").map { it.key.itemId }).containsExactly("h1")
    }
}
