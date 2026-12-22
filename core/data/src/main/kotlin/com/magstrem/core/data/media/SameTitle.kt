package com.magstrem.core.data.media

import com.magstrem.core.database.WatchProgressEntity
import com.magstrem.core.model.MediaType
import com.magstrem.data.metadata.TitleCleaner
import java.text.Normalizer
import kotlin.math.abs

/**
 * Whether two watch positions are the same film or episode from different sources. Sources name things their own way
 * ("The Matrix", "EN - The Matrix (1999) 4K") and a position carries no id they share, so the cleaned name has to agree
 * and something else has to confirm it: for a film its length or its year, for an episode its season and number. When
 * in doubt they are two titles: showing one twice is better than hiding another.
 */
internal class SameTitle private constructor(
    private val episode: Boolean,
    private val name: String,
    private val year: Int?,
    private val season: Int?,
    private val number: Int?,
    private val lengthMs: Long,
) {
    fun matches(other: SameTitle): Boolean {
        if (episode != other.episode || name != other.name || name.isEmpty()) return false
        if (year != null && other.year != null && year != other.year) return false
        val lengths = if (lengthMs > 0 && other.lengthMs > 0) abs(lengthMs - other.lengthMs).toDouble() / maxOf(lengthMs, other.lengthMs) else null
        return if (episode) {
            season != null && number != null && season == other.season && number == other.number && (lengths == null || lengths <= EPISODE_LENGTH)
        } else {
            if (lengths != null) lengths <= FILM_LENGTH else year != null && year == other.year
        }
    }

    companion object {
        /** Copies of a film differ by a studio logo or a television speed-up (4 %); another film by more. */
        private const val FILM_LENGTH = 0.05

        /** Episodes also differ by cut advert breaks. */
        private const val EPISODE_LENGTH = 0.15

        private val marks = Regex("\\p{Mn}+")
        private val other = Regex("[^\\p{L}\\p{N}]+")

        fun of(e: WatchProgressEntity): SameTitle {
            val episode = e.type == MediaType.EPISODE.name
            val clean = TitleCleaner.clean(if (episode) e.seriesTitle.orEmpty() else e.title)
            val name = Normalizer.normalize(clean.title, Normalizer.Form.NFKD).replace(marks, "").lowercase().replace("&", " and ")
                .replace(other, " ").trim().removePrefix("the ")
            return SameTitle(episode, name, clean.year, e.seasonNumber, e.episodeNumber, e.durationMs)
        }

        /** [rows] with every later copy of a title already seen left out. */
        fun once(rows: List<WatchProgressEntity>): List<WatchProgressEntity> {
            val seen = ArrayList<SameTitle>(rows.size)
            return rows.filter { row -> of(row).let { id -> seen.none(id::matches).also { if (it) seen += id } } }
        }
    }
}
