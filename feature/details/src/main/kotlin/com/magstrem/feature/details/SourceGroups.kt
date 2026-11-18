package com.magstrem.feature.details

import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.model.StreamPlayability

/**
 * The sources list's sections: your own library and provider first (the default action), then one section per add-on,
 * in the viewer's add-on order (Settings → Media sources), add-ons not put in order after them in the order their best
 * stream ranked. [onlyPlayable] (the default) hides streams that need a debrid service or a
 * browser; switched off, they show with what they need. Nothing is reordered inside a section.
 */
object SourceGroups {
    const val LIBRARY = "Your library & provider"

    fun arrange(sources: List<VodSource>, onlyPlayable: Boolean): List<Pair<String, List<VodSource>>> {
        val kept = sources.filter { !onlyPlayable || it.playability == StreamPlayability.DIRECT }
        val library = kept.filter { it.kind == SourceKind.LIBRARY }
        val addons = kept.filter { it.kind == SourceKind.ADDON }.groupBy { it.provider }
        val ordered = addons.entries.sortedBy { e -> e.value.minOf { it.priority } }
        return listOfNotNull(library.takeIf { it.isNotEmpty() }?.let { LIBRARY to it }) + ordered.map { (name, list) -> name to list }
    }

    /** How many were hidden by [onlyPlayable], for the switch's label. */
    fun hiddenCount(sources: List<VodSource>): Int = sources.count { it.playability != StreamPlayability.DIRECT }
}
