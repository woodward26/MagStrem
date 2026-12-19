package com.magstrem.feature.details

import com.magstrem.core.data.media.SourceKind
import com.magstrem.core.data.media.VodSource
import com.magstrem.core.model.StreamPlayability
import com.magstrem.core.model.metaLine

/**
 * The sources list's sections: your own library and provider first (the default action), then one section per add-on,
 * in the viewer's add-on order (Settings → Add-ons); add-ons first, or one kind only, when the viewer chose so there, add-ons not put in order after them in the order their best
 * stream ranked. [onlyPlayable] (the default) hides streams that need a browser, and plain torrent streams while no debrid
 * key is set here; switched off, they show with what they need. An add-on set up with debrid on its own configure page sends
 * direct links, which always show. Nothing is reordered inside a section.
 */
object SourceGroups {
    const val LIBRARY = "Your library & provider"

    fun arrange(
        sources: List<VodSource>, onlyPlayable: Boolean,
        links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
        debridSet: Boolean = false,
    ): List<Pair<String, List<VodSource>>> {
        val kept = sources.filter { !onlyPlayable || playsHere(it, debridSet) }
            .filter { if (it.kind == SourceKind.LIBRARY) links.usesProvider else links.usesAddons }
        val library = listOfNotNull(kept.filter { it.kind == SourceKind.LIBRARY }.takeIf { it.isNotEmpty() }?.let { LIBRARY to it })
        val addons = kept.filter { it.kind == SourceKind.ADDON }.groupBy { it.provider }
            .entries.sortedBy { e -> e.value.minOf { it.priority } }.map { (name, list) -> name to list }
        // Settings → Add-ons → Which links play: add-on sections before the library when add-ons come first.
        return if (links.addonsFirst) addons + library else library + addons
    }

    /**
     * What Play starts when add-on links come first: the best add-on link that plays here ([sources] arrive sorted best
     * first), or null when none has come in (yet), and Play falls back to the provider's copy.
     */
    fun bestAddonLink(sources: List<VodSource>, debridSet: Boolean): VodSource? =
        sources.firstOrNull { it.kind == SourceKind.ADDON && playsHere(it, debridSet) }

    /** Direct links play here; torrent links too once the viewer set a debrid key (they play through it). */
    fun playsHere(s: VodSource, debridSet: Boolean): Boolean =
        s.playability == StreamPlayability.DIRECT || (debridSet && s.playability == StreamPlayability.DEBRID_REQUIRED)

    /** How many were hidden by [onlyPlayable], for the switch's label. */
    fun hiddenCount(sources: List<VodSource>, debridSet: Boolean = false): Int = sources.count { !playsHere(it, debridSet) }

    /** The switch's label: what "only playable" hides. */
    fun hiddenLabel(sources: List<VodSource>, debridSet: Boolean): String {
        val torrents = if (debridSet) 0 else sources.count { it.playability == StreamPlayability.DEBRID_REQUIRED }
        val web = sources.count { it.playability == StreamPlayability.EXTERNAL_ONLY }
        val parts = listOfNotNull(
            torrents.takeIf { it > 0 }?.let { "$it plain torrent link${if (it == 1) "" else "s"} hidden" },
            web.takeIf { it > 0 }?.let { "$it need${if (it == 1) "s" else ""} a browser" },
        )
        return "Only playable: " + parts.metaLine()
    }

    /**
     * Why plain torrent links are hidden, naming the add-ons that sent them; null when there are none or the viewer set a
     * debrid key here. An add-on set up with debrid on its own configure page sends ready web links, which play directly
     * with no key in MagStrem: its settings live in the address that page gives, so the copy installed here must be that one.
     */
    fun torrentNote(sources: List<VodSource>, debridSet: Boolean): String? {
        if (debridSet) return null
        val from = sources.filter { it.playability == StreamPlayability.DEBRID_REQUIRED }.map { it.provider }.distinct()
        if (from.isEmpty()) return null
        val one = from.size == 1
        val names = if (one) from.single() else from.dropLast(1).joinToString(", ") + " and " + from.last()
        return "$names sent plain torrent links, without debrid. If you set debrid up in ${if (one) "the add-on" else "an add-on"}, " +
            "install ${if (one) "it" else "that add-on"} here with the address its configure page gives you (Settings → Add-ons): " +
            "its debrid links then play directly, with no key needed in MagStrem."
    }
}
