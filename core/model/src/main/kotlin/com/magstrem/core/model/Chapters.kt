package com.magstrem.core.model

/** A chapter the file itself lists: where it begins, and its name when it has one. */
data class Chapter(val startMs: Long, val title: String?)

object Chapters {
    /** More than this and the cuts in the bar would run together. */
    private const val MOST_CUTS = 60

    /** A file's chapters in order, without repeats. One alone says nothing about the film: none then. */
    fun of(found: List<Chapter>): List<Chapter> =
        found.map { it.copy(title = it.title?.trim()?.takeIf(String::isNotEmpty)) }.sortedBy { it.startMs }.distinctBy { it.startMs }.takeIf { it.size > 1 }.orEmpty()

    /** The index of the chapter playing at [positionMs]; -1 before the first one, or without any. */
    fun indexAt(chapters: List<Chapter>, positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs }

    fun name(chapters: List<Chapter>, index: Int): String = chapters[index].title ?: "Chapter ${index + 1}"

    fun nameAt(chapters: List<Chapter>, positionMs: Long): String? = indexAt(chapters, positionMs).takeIf { it >= 0 }?.let { name(chapters, it) }

    /** Where to cut the progress bar, as fractions of its length: at every chapter's start but the film's own. */
    fun cuts(chapters: List<Chapter>, durationMs: Long): List<Float> {
        if (durationMs <= 0) return emptyList()
        val cuts = chapters.filter { it.startMs in 1 until durationMs }.map { it.startMs.toFloat() / durationMs }
        return cuts.takeIf { it.size <= MOST_CUTS }.orEmpty()
    }
}
