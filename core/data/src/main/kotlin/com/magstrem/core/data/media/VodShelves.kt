package com.magstrem.core.data.media

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.VodContentType
import kotlin.random.Random

/**
 * The titles one on-demand tab is built from: the newest of each source and the first pages of its collections,
 * all of one [type]. Rows are cut from this; titles of the other type are dropped on the way in, so no row can
 * mix Movies and TV Shows.
 */
data class VodPool(val type: VodContentType, val newest: List<MediaItem>, val all: List<MediaItem>) {
    companion object {
        fun of(type: VodContentType, newest: List<MediaItem>, all: List<MediaItem>): VodPool {
            fun keep(i: MediaItem) = i.contentType == type && i.type != MediaType.FOLDER && i.type != MediaType.SEASON && i.type != MediaType.EPISODE
            val n = newest.filter(::keep).distinctBy { it.key }
            return VodPool(type, n, (n + all.filter(::keep)).distinctBy { it.key })
        }
    }
}

/** Row contents for a tab; pure, so each row is unit-tested. */
object VodShelves {
    data class Trend(val tmdbId: Long, val title: String, val year: Int?)

    fun newReleases(pool: VodPool): List<MediaItem> = pool.newest

    fun topRated(pool: VodPool): List<MediaItem> = pool.all.filter { (it.serverRating ?: 0.0) > 0 }.sortedByDescending { it.serverRating }

    /** The pool's most common genres, most titles first. */
    fun genres(pool: VodPool, max: Int = 4): List<String> =
        pool.all.flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(max).map { it.key }

    fun byGenre(pool: VodPool, genre: String): List<MediaItem> = pool.all.filter { genre in it.genres }

    /**
     * Titles in the viewer's library that TMDB says are trending, in TMDB's order: matched by TMDB id, else by
     * the same title (and year, when both have one).
     */
    fun trending(pool: VodPool, trends: List<Trend>): List<MediaItem> {
        fun norm(s: String) = s.lowercase().replace(Regex("""^[a-z]{2,3}\s*[-|:]\s*"""), "").replace(Regex("""\(\d{4}\)|[^a-z0-9]"""), "")
        val byId = pool.all.filter { it.tmdbId != null }.associateBy { it.tmdbId }
        val byTitle = pool.all.groupBy { norm(it.title) }
        return trends.mapNotNull { t ->
            byId[t.tmdbId] ?: byTitle[norm(t.title)]?.firstOrNull { t.year == null || it.year == null || it.year == t.year }
        }.distinctBy { it.key }
    }

    /**
     * A shuffle of the pool that stays put for the whole session: same [seed] and same titles give the same
     * order, whatever order the sources answered in. Not done in SQL (there is no table, and ORDER BY RANDOM
     * would reshuffle on every call).
     */
    fun random(pool: VodPool, seed: Long, size: Int): List<MediaItem> =
        pool.all.sortedBy { "${it.key.sourceId}/${it.key.itemId}" }.shuffled(Random(seed)).take(size)
}

/**
 * Random rows for the session: one seed per type, chosen once, and each type's row kept once made, so going back
 * and forth between Movies and TV Shows never reshuffles either. The two types are shuffled independently.
 */
class SessionShuffle(private val seedFor: (VodContentType) -> Long = { kotlin.random.Random.nextLong() }) {
    private val seeds = java.util.concurrent.ConcurrentHashMap<VodContentType, Long>()
    private val rows = java.util.concurrent.ConcurrentHashMap<VodContentType, List<MediaItem>>()

    fun seed(type: VodContentType): Long = seeds.getOrPut(type) { seedFor(type) }

    fun row(pool: VodPool, size: Int): List<MediaItem> =
        rows[pool.type]?.takeIf { it.isNotEmpty() } ?: VodShelves.random(pool, seed(pool.type), size).also { if (it.isNotEmpty()) rows[pool.type] = it }

    /** A new session's worth of shuffles (after the sources change). */
    fun reset() { rows.clear() }
}

/**
 * One add-on catalog as its own row: a catalog is a row, never merged into a generic "add-ons" bucket. [failed]: the
 * first page could not be read (the row shows a Retry tile rather than vanishing); [nextOffset]: where the next page
 * starts, or null at the end.
 */
data class CatalogShelf(
    val id: String,
    val title: String,
    val addon: String,
    val sourceId: Long,
    val libraryId: String,
    val type: VodContentType,
    val items: List<MediaItem>,
    val nextOffset: Int?,
    val failed: Boolean = false,
) {
    companion object {
        /** Stable row id across sessions: the add-on's source and the catalog's own id. */
        fun idOf(sourceId: Long, libraryId: String) = "catalog:$sourceId:$libraryId"

        /** Most a catalog row loads, however many pages the add-on has. */
        const val MAX_ITEMS = 500

        /** Only movie and series catalogs are rows, each in its own tab; any other type is skipped. */
        fun typeOf(kind: MediaType): VodContentType? = when (kind) {
            MediaType.MOVIE -> VodContentType.MOVIE
            MediaType.SERIES -> VodContentType.SERIES
            else -> null
        }
    }
}

/** The app's own rows of a tab, by id, with their titles (genre rows are "genre:<name>", catalog rows [CatalogShelf.idOf]). */
object BuiltInRows {
    fun all(type: VodContentType): List<Pair<String, String>> {
        val movies = type == VodContentType.MOVIE
        return listOf(
            "continue" to "Continue watching",
            "mylist" to "My list",
            "trending" to if (movies) "Trending movies" else "Trending shows",
            "recent" to if (movies) "New releases" else "New episodes",
            "top" to "Top rated",
            "picks" to "Picks for you",
            "mood" to "Discover by mood",
            "uhd" to "In 4K",
            "random" to if (movies) "Random movies" else "Random shows",
        )
    }

    fun title(id: String, type: VodContentType): String? = all(type).firstOrNull { it.first == id }?.second ?: id.removePrefix("genre:").takeIf { id.startsWith("genre:") }
}

/**
 * How a tab's rows are laid out: catalog rows the viewer merged become one slot (where the first of them was), and
 * the slots follow the viewer's order. Pure, shared by the browse page and the row editor so both show the same thing.
 */
object RowPlan {
    /** One row on screen: [members] are the rows it is made of (itself, unless it is a merged row). */
    data class Slot(val id: String, val members: List<String>, val custom: com.magstrem.core.model.CustomRow? = null)

    fun plan(ids: List<String>, layout: com.magstrem.core.model.RowLayout, type: VodContentType): List<Slot> {
        val present = ids.toSet()
        val custom = layout.custom.filter { it.type == type && it.members.any { m -> m in present } }
        val owner = HashMap<String, com.magstrem.core.model.CustomRow>()
        custom.forEach { c -> c.members.forEach { m -> owner.putIfAbsent(m, c) } }
        val placed = HashSet<String>()
        val slots = ids.mapNotNull { id ->
            val c = owner[id]
            when {
                c == null -> Slot(id, listOf(id))
                placed.add(c.id) -> Slot(c.id, c.members.filter { it in present }, c)
                else -> null
            }
        }
        return com.magstrem.core.model.RowLayout.arrange(slots, layout.order) { it.id }
    }
}
