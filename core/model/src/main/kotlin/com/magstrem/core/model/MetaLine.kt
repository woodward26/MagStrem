package com.magstrem.core.model

/**
 * One line of facts about something ("2010   Animation, Fantasy   14 min"): the parts set apart by a wide space
 * instead of a separator character, so a row of metadata reads as columns rather than a string of dots.
 * Missing and blank parts are left out, so a line never starts, ends or doubles up on a gap.
 */
object MetaLine {
    /** The gap between two facts: an em space, about the width of a capital M in the line's own type. */
    const val GAP = "\u2003"

    fun of(vararg parts: String?): String = join(parts.asIterable())

    fun join(parts: Iterable<String?>): String =
        parts.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(GAP)
}

/** These parts as one [MetaLine]. */
fun Iterable<String?>.metaLine(): String = MetaLine.join(this)
