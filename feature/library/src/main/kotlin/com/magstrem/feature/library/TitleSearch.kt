package com.magstrem.feature.library

import com.magstrem.core.model.MediaItem
import java.text.Normalizer

/**
 * Finds titles by name in what the sources already listed, for sources that cannot search themselves. Case and
 * accents are ignored ("amelie" finds "Amélie"); every word typed must appear. Titles that start with what was typed
 * come first, then those with a word starting with it, then the rest; shorter titles first within each.
 */
object TitleSearch {
    fun find(query: String, titles: List<MediaItem>, limit: Int = 200): List<MediaItem> {
        val q = fold(query)
        val words = q.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return titles.asSequence()
            .map { it to fold(it.title) }
            .filter { (_, t) -> words.all { w -> t.contains(w) } }
            .sortedWith(compareBy({ (_, t) -> rank(t, q) }, { (_, t) -> t.length }))
            .map { it.first }
            .take(limit)
            .toList()
    }

    private fun rank(title: String, q: String): Int = when {
        title.startsWith(q) -> 0
        title.split(' ').any { it.startsWith(q) } -> 1
        else -> 2
    }

    internal fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(NON_WORD, " ").trim().replace(SPACES, " ")

    private val MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex(" +")
}
