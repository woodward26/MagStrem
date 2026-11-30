package com.magstrem.core.model

/**
 * Display names for channels: playlists often put a country or provider tag in front of every name ("UK | Sky
 * Sports 1", "US: ESPN", "[FR] TF1"). The guide can show them without it. Only what is shown changes; the stored
 * name (used for guide matching, search and sports) stays as the playlist gave it.
 */
object ChannelNames {
    // A two-letter tag ends in "|" or ":"; a three-letter one only in "|" or brackets, so names like "BBC: One"
    // or "CNN: Live" keep their first word. An optional "-1"/"+1"-style digit belongs to the tag ("UK-1 | ").
    private val TAG = Regex("""^\s*(?:\[\s*[A-Z]{2,3}(?:[-+]?\d)?\s*]|\(\s*[A-Z]{2,3}\s*\)|[A-Z]{2}(?:[-+]?\d)?\s*[|:]|[A-Z]{3}(?:[-+]?\d)?\s*\|)\s*""")

    /**
     * [name] without its country tag (when [removeTags]) and without any of [prefixes] at its start or [suffixes]
     * at its end (case-insensitive, after trimming). Never returns an empty name: the original stays then.
     */
    fun clean(name: String, removeTags: Boolean, prefixes: List<String> = emptyList(), suffixes: List<String> = emptyList()): String {
        var n = name.trim()
        if (removeTags) n = n.replaceFirst(TAG, "")
        prefixes.map { it.trim() }.filter { it.isNotEmpty() }.sortedByDescending { it.length }.firstOrNull { n.startsWith(it, ignoreCase = true) }
            ?.let { n = n.substring(it.length).trimStart(' ', '|', ':', '-', '–') }
        suffixes.map { it.trim() }.filter { it.isNotEmpty() }.sortedByDescending { it.length }.firstOrNull { n.endsWith(it, ignoreCase = true) }
            ?.let { n = n.substring(0, n.length - it.length).trimEnd(' ', '|', ':', '-', '–') }
        return n.trim().ifEmpty { name.trim() }
    }

    /** A list typed by the viewer ("UK |, US:" or one per line) as separate entries. */
    fun parseList(raw: String): List<String> = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
