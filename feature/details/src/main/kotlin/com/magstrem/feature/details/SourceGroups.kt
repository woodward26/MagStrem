package com.magstrem.feature.details

import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.model.StreamPlayability

/**
 * The sources list's sections: your own library and provider first (the default action), then one section per add-on,
 * in the viewer's add-on order (Settings → Add-ons); add-ons first, or one kind only, when the viewer chose so there, add-ons not put in order after them in the order their best
 * stream ranked. [onlyPlayable] (the default) hides streams that need a debrid service or a
 * browser; switched off, they show with what they need. Nothing is reordered inside a section.
 */
object SourceGroups {
    const val LIBRARY = "Your library & provider"

    fun arrange(
        sources: List<VodSource>, onlyPlayable: Boolean,
        links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
    ): List<Pair<String, List<VodSource>>> {
        val kept = sources.filter { !onlyPlayable || it.playability == StreamPlayability.DIRECT }
            .filter { if (it.kind == SourceKind.LIBRARY) links.usesProvider else links.usesAddons }
        val library = listOfNotNull(kept.filter { it.kind == SourceKind.LIBRARY }.takeIf { it.isNotEmpty() }?.let { LIBRARY to it })
        val addons = kept.filter { it.kind == SourceKind.ADDON }.groupBy { it.provider }
            .entries.sortedBy { e -> e.value.minOf { it.priority } }.map { (name, list) -> name to list }
        // Settings → Add-ons → Which links play: add-on sections before the library when add-ons come first.
        return if (links.addonsFirst) addons + library else library + addons
    }

    /** How many were hidden by [onlyPlayable], for the switch's label. */
    fun hiddenCount(sources: List<VodSource>): Int = sources.count { it.playability != StreamPlayability.DIRECT }
}
