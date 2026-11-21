package com.magstrem.core.data.people

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import java.text.Normalizer

/** How a TMDB title was found in the viewer's library. */
enum class MatchKind {
    /** Same TMDB id: certain. */
    TMDB_ID,
    /** Same IMDb id: certain. */
    IMDB_ID,
    /** Same title (spelling normalized) and the same year, and nothing in the library contradicts it. */
    TITLE_YEAR,
}

/** A library title for a TMDB credit, with how it was matched and how many copies the sources have. */
data class LibraryMatch(val item: MediaItem, val kind: MatchKind, val copies: Int)

/**
 * The viewer's films and series indexed once (TMDB id, IMDb id, normalized title + year), so a whole filmography is
 * matched with map look-ups instead of a query per title. Title + year only counts when it is exact and unambiguous:
 * a remake (another year) never matches, and two different films sharing a title and year match neither.
 */
class LibraryIndex(items: List<MediaItem>) {
    private val playable = items.filter { it.type == MediaType.MOVIE || it.type == MediaType.SERIES || it.type == MediaType.VIDEO }
    private val byTmdb = playable.filter { it.tmdbId != null }.groupBy { isTv(it) to it.tmdbId!! }
    private val byImdb = playable.mapNotNull { i -> i.imdbId?.lowercase()?.takeIf { it.startsWith("tt") }?.let { it to i } }.groupBy({ it.first }, { it.second })
    private val byTitleYear = playable.filter { it.year != null }.groupBy { Triple(isTv(it), normalize(it.title), it.year!!) }

    val size: Int get() = playable.size

    fun match(isTv: Boolean, tmdbId: Long, imdbId: String?, title: String, year: Int?): LibraryMatch? {
        byTmdb[isTv to tmdbId]?.let { return LibraryMatch(it.first(), MatchKind.TMDB_ID, it.size) }
        imdbId?.lowercase()?.let { id -> byImdb[id]?.filter { isTv(it) == isTv }?.takeIf { it.isNotEmpty() }?.let { return LibraryMatch(it.first(), MatchKind.IMDB_ID, it.size) } }
        if (year == null) return null
        val same = byTitleYear[Triple(isTv, normalize(title), year)] ?: return null
        // Copies of one film across sources agree; titles that know another TMDB id are a different film.
        val known = same.mapNotNull { it.tmdbId }.toSet()
        if (known.isNotEmpty() && (known.size > 1 || tmdbId !in known)) return null
        return LibraryMatch(same.first(), MatchKind.TITLE_YEAR, same.size)
    }

    private fun isTv(i: MediaItem) = i.type == MediaType.SERIES

    companion object {
        private val MARKS = Regex("\\p{Mn}+")
        private val NON_ALNUM = Regex("[^a-z0-9]+")

        /** Lower case, accents dropped, "&" as "and", punctuation as spaces, a leading "the" dropped. */
        fun normalize(title: String): String {
            val plain = MARKS.replace(Normalizer.normalize(title, Normalizer.Form.NFD), "").lowercase().replace("&", " and ")
            return NON_ALNUM.replace(plain, " ").trim().removePrefix("the ").trim()
        }
    }
}
