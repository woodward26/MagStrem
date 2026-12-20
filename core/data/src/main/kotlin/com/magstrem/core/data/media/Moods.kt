package com.magstrem.core.data.media

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.VodContentType

/**
 * Discover by mood: each mood is a set of the sources' own genres (and, for "Short on time", the runtime the source
 * reports). Nothing is rated or ranked here: a title is in a mood only because its source tagged it with one of the
 * mood's genres, and titles keep the pool's order (newest first). Titles already watched to the end are left out.
 */
object Moods {
    data class Mood(
        val id: String,
        val label: String,
        val genres: Set<String> = emptySet(),
        /** Titles tagged with any of these are left out (a horror comedy is not Funny). */
        val avoid: Set<String> = emptySet(),
        /** Films whose source gives a runtime up to this many minutes ("Short on time"). */
        val maxMinutes: Int? = null,
        val moviesOnly: Boolean = false,
    ) {
        val note: String get() = if (maxMinutes != null) "$maxMinutes minutes or less, from your sources" else "From your sources' genres"
    }

    /** One mood with the titles it found. */
    data class Shelf(val mood: Mood, val items: List<MediaItem>)

    val all: List<Mood> = listOf(
        Mood("funny", "Funny", setOf("comedy"), avoid = setOf("horror")),
        Mood("tense", "Edge of your seat", setOf("thriller", "action", "crime", "suspense")),
        Mood("mind", "Mind-bending", setOf("science fiction", "fantasy", "mystery")),
        Mood("scary", "Scary", setOf("horror")),
        Mood("romantic", "Romantic", setOf("romance")),
        Mood("family", "Family time", setOf("family", "animation", "kids"), avoid = setOf("horror")),
        Mood("thoughtful", "Thoughtful", setOf("drama", "documentary", "history", "biography")),
        Mood("adventure", "Adventure", setOf("adventure", "western", "war")),
        Mood("short", "Short on time", maxMinutes = 95, moviesOnly = true),
    )

    /** Moods with at least [min] titles in [pool], each holding up to [size] of them. */
    fun shelves(pool: VodPool, min: Int = 3, size: Int = 30): List<Shelf> =
        all.filter { !it.moviesOnly || pool.type == VodContentType.MOVIE }
            .map { m -> Shelf(m, pool.all.filter { it.progress?.completed != true && matches(m, it) }.distinctBy { it.key }.take(size)) }
            .filter { it.items.size >= min }

    fun matches(mood: Mood, item: MediaItem): Boolean {
        mood.maxMinutes?.let { max ->
            val minutes = item.runtimeMs?.takeIf { it > 0 }?.let { it / 60_000 } ?: return false
            return minutes in 1..max.toLong()
        }
        val tags = item.genres.flatMap(::tokens).toSet()
        return tags.any { it in mood.genres } && tags.none { it in mood.avoid }
    }

    /**
     * A source's genre as plain tags: "Sci-Fi & Fantasy" is science fiction and fantasy, "Action & Adventure" both,
     * "Romantic comedy" both romance and comedy. Case, plurals and spellings the sources use are folded together.
     */
    internal fun tokens(genre: String): List<String> =
        genre.lowercase().split('&', '/', ',', '|', ';').flatMap { it.split(" and ") }
            .map { it.replace('-', ' ').trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .flatMap { ALIASES[it] ?: listOf(it) }

    private val ALIASES = mapOf(
        "sci fi" to listOf("science fiction"),
        "scifi" to listOf("science fiction"),
        "science fiction" to listOf("science fiction"),
        "sf" to listOf("science fiction"),
        "romantic comedy" to listOf("romance", "comedy"),
        "rom com" to listOf("romance", "comedy"),
        "comedies" to listOf("comedy"),
        "dramas" to listOf("drama"),
        "thrillers" to listOf("thriller"),
        "documentaries" to listOf("documentary"),
        "docs" to listOf("documentary"),
        "animated" to listOf("animation"),
        "anime" to listOf("animation"),
        "children" to listOf("kids"),
        "childrens" to listOf("kids"),
        "children's" to listOf("kids"),
        "kids & family" to listOf("kids", "family"),
        "biopic" to listOf("biography"),
        "true crime" to listOf("crime", "documentary"),
        "psychological thriller" to listOf("thriller"),
        "action adventure" to listOf("action", "adventure"),
        "war politics" to listOf("war"),
        "politics" to listOf("politics"),
    )
}
