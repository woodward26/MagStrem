package com.magstrem.core.player

import java.util.Locale

/**
 * Badges for the sound of what is playing, beside the picture badges: the language of the audio track being heard
 * ("English"), and how many audio tracks there are to choose from ("3 audio") when there is more than one. A track
 * with no language, or "und", gives no language badge; tracks this TV cannot play are not counted (pure, unit-tested).
 */
object AudioBadges {
    fun of(tracks: List<TrackOption>, locale: Locale = Locale.getDefault()): List<String> {
        val playable = tracks.filter { it.isSupported }
        val language = (playable.firstOrNull { it.isSelected } ?: playable.singleOrNull())?.language?.let { languageName(it, locale) }
        val count = playable.size.takeIf { it > 1 }?.let { "$it audio" }
        return listOfNotNull(language, count)
    }

    internal fun languageName(tag: String, locale: Locale): String? {
        val code = tag.trim()
        if (code.isEmpty() || code.equals("und", ignoreCase = true) || code.equals("mul", ignoreCase = true)) return null
        val name = Locale.forLanguageTag(code).getDisplayLanguage(locale)
        // An unknown code comes back unchanged: shown as written, in capitals ("XX"), rather than dropped.
        return name.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
            ?: code.uppercase(Locale.ROOT).takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    }
}
