package com.magstrem.core.model

/**
 * Which links a film or episode is played from: the viewer's own provider and servers (an IPTV provider's VOD,
 * Jellyfin, Plex, shares) or the streams add-ons find, and which of the two comes first when both are used.
 */
enum class VodLinks(val label: String, val usesProvider: Boolean, val usesAddons: Boolean, val addonsFirst: Boolean) {
    PROVIDER_FIRST("Both, your provider first", usesProvider = true, usesAddons = true, addonsFirst = false),
    ADDONS_FIRST("Both, add-on links first", usesProvider = true, usesAddons = true, addonsFirst = true),
    PROVIDER_ONLY("Only your provider", usesProvider = true, usesAddons = false, addonsFirst = false),
    ADDONS_ONLY("Only add-on links", usesProvider = false, usesAddons = true, addonsFirst = true);

    fun next(): VodLinks = entries[(ordinal + 1) % entries.size]

    companion object {
        fun of(name: String?): VodLinks = entries.firstOrNull { it.name == name } ?: PROVIDER_FIRST
    }
}
