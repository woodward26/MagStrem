package com.magstrem.data.metadata

import com.magstrem.core.matching.NameNormalizer
import com.magstrem.core.matching.Similarity

/**
 * Picks the TMDB search result that a cleaned title refers to, or null when nothing is convincing.
 * A wrong poster/plot is worse than none, so the bar is deliberately high.
 */
object MetadataMatcher {
    data class Scored(val title: TitleDto, val score: Double)

    fun best(query: CleanTitle, candidates: List<TitleDto>, minScore: Double = 0.82): TitleDto? =
        rank(query, candidates).firstOrNull()?.takeIf { it.score >= minScore }?.title

    fun rank(query: CleanTitle, candidates: List<TitleDto>): List<Scored> {
        val q = norm(query.title)
        val maxPopularity = candidates.maxOfOrNull { it.popularity }?.takeIf { it > 0 } ?: 1.0
        return candidates.map { c ->
            val t = norm(c.title)
            var s = if (q == t) 1.0 else 0.6 * Similarity.jaroWinkler(q, t) + 0.4 * Similarity.tokenDice(q.split(' '), t.split(' '))
            when {
                query.year == null || c.year == null -> Unit
                query.year == c.year -> s += 0.08
                kotlin.math.abs(query.year - c.year) == 1 -> s += 0.02 // festival vs. release year
                else -> s -= 0.30
            }
            s += 0.03 * (c.popularity / maxPopularity) // tie-break towards the well-known title
            Scored(c, s)
        }.sortedByDescending { it.score }
    }

    private fun norm(s: String) = NameNormalizer.normalize(s).tokens.joinToString(" ")
}
