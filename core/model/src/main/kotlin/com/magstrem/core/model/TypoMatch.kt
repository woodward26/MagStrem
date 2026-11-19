package com.magstrem.core.model

import java.text.Normalizer

/**
 * Typo-tolerant title matching for search, for when the plain search finds nothing: "Avatr" finds "Avatar",
 * "Spidrman" finds "Spider-Man". Titles and the query are compared without case, accents, spaces or punctuation,
 * by optimal-string-alignment distance (a swap of two neighbouring letters counts as one edit), against the whole
 * title and against every run of its words, so a query can match the start or the middle of a longer title.
 */
object TypoMatch {
    /** Lower case, accents removed, letters and digits only. */
    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().filter { it.isLetterOrDigit() }

    /** Edits allowed for a query of this length: none below 4 characters, 1 up to 5, then 2. */
    fun allowedEdits(normalizedQueryLength: Int): Int = when {
        normalizedQueryLength < 4 -> 0
        normalizedQueryLength <= 5 -> 1
        else -> 2
    }

    /** The smallest distance between [query] and [title] or any run of its consecutive words; null when too far. */
    fun distance(query: String, title: String): Int? {
        val q = normalize(query)
        val max = allowedEdits(q.length)
        if (q.isEmpty()) return null
        val words = title.split(Regex("[^\\p{L}\\p{N}]+")).map(::normalize).filter { it.isNotEmpty() }
        var best = Int.MAX_VALUE
        val candidates = buildList {
            add(normalize(title))
            for (i in words.indices) {
                val sb = StringBuilder()
                for (j in i until words.size) {
                    sb.append(words[j])
                    if (sb.length > q.length + max) break
                    add(sb.toString())
                }
            }
        }
        for (c in candidates) {
            if (kotlin.math.abs(c.length - q.length) > max) continue
            best = minOf(best, osa(q, c))
            if (best == 0) break
        }
        return best.takeIf { it <= max }
    }

    /** Ranks [items] by how closely their title matches [query], keeping only those within the allowed edits. */
    fun <T> rank(query: String, items: List<T>, title: (T) -> String): List<T> =
        items.mapNotNull { item -> distance(query, title(item))?.let { item to it } }.sortedBy { it.second }.map { it.first }

    /** Optimal string alignment distance (Levenshtein plus adjacent transpositions). */
    fun osa(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
