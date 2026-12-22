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

    // Names said letter by letter that have a vowel in them; those without one ("BBC", "TNT", "HGTV") need no list.
    private val KEEP = setOf(
        "ABC", "AEW", "AFL", "AFN", "AMC", "ARD", "ATP", "ATV", "AXN", "BET", "CNA", "DAB", "DAZN", "DIY", "EFL", "EPL", "ERT", "ESPN", "EU",
        "EWTN", "FIFA", "GAA", "HBO", "HEVC", "ICC", "ID", "II", "III", "IPL", "ITV", "ITVX", "IV", "LCI", "MUTV", "NASA", "NBA", "NESN",
        "NOS", "NPO", "ORF", "OSN", "PGA", "RTE", "RTÉ", "SIC", "SNY", "SPAN", "TUDN", "TVA", "TVE", "TVI", "UAE", "UCI", "UEFA", "UFC", "UHD",
        "UK", "US", "USA", "VIP", "WNBA", "WTA", "WWE",
    )
    private val SMALL = setOf("OF", "AND", "THE", "FOR")
    private val US_NETWORKS = setOf("ABC", "CBS", "NBC", "FOX", "CW", "PBS")
    private val NOT_CALL_SIGNS = setOf("KIDS", "KING", "WEEK", "WEST", "WILD", "WITH", "WORK")

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    private fun isApostrophe(c: Char) = c == '\'' || c == '\u2019'

    /**
     * [name] in normal case when it is written in capitals ("SKY SPORTS NEWS HD" is "Sky Sports News HD"): initials,
     * quality tags and country tags keep theirs. A name with small letters of its own, or in a script without
     * capitals, stays exactly as the playlist gave it.
     */
    fun normalCase(name: String): String {
        val words = ArrayList<IntRange>()
        var i = 0
        while (i < name.length) {
            if (!isWordChar(name[i])) { i++; continue }
            val from = i
            while (i < name.length && (isWordChar(name[i]) || (isApostrophe(name[i]) && i + 1 < name.length && isWordChar(name[i + 1])))) i++
            words += from until i
        }
        // "1080p" and "50fps" say nothing about how the name itself is written.
        var capitals = false
        for (w in words) {
            if (w.any { name[it].isDigit() }) continue
            for (k in w) when (Character.getType(name[k]).toByte()) {
                Character.LOWERCASE_LETTER -> return name
                Character.UPPERCASE_LETTER -> capitals = true
                else -> Unit
            }
        }
        if (!capitals && words.none { w -> w.any { name[it].isUpperCase() } }) return name
        val us = words.any { name.substring(it) in US_NETWORKS }
        val out = StringBuilder(name)
        for (w in words) {
            val word = name.substring(w)
            val letters = word.takeWhile { !it.isDigit() }
            if (keeps(letters, whole = letters.length == word.length, us) || isTag(name, w)) continue
            // After another word of the name; "UK: THE BOX" starts its name at THE.
            val inside = w.first >= 2 && name[w.first - 1] == ' ' && isWordChar(name[w.first - 2])
            val shown = if (inside && word in SMALL) word.lowercase() else capitalised(word)
            if (shown.length == word.length) out.replace(w.first, w.last + 1, shown)
        }
        return out.toString()
    }

    private fun keeps(letters: String, whole: Boolean, us: Boolean): Boolean = when {
        letters.length <= 1 || letters in KEEP -> true
        !whole && letters.length <= 3 -> true // "TF1", "CP24"
        letters.length <= 5 && letters.all { it in 'A'..'Z' && it !in "AEIOUY" } -> true
        // A local station's call sign beside its network: "ABC 7 WABC".
        else -> us && whole && letters.length == 4 && letters[0] in "KW" && letters.all { it in 'A'..'Z' } && letters !in NOT_CALL_SIGNS
    }

    /** A short country or provider tag: "DE |", "[FR]", "USA:". */
    private fun isTag(name: String, w: IntRange): Boolean {
        if (w.last - w.first >= 3) return false
        var next = w.last + 1
        while (next < name.length && name[next] == ' ') next++
        return next < name.length && name[next] in ":|])"
    }

    /** "KID'S" is "Kid's", "L'ÉQUIPE" is "L'Équipe". */
    private fun capitalised(word: String): String {
        val low = word.lowercase()
        if (low.length != word.length) return word
        val cut = word.indexOfFirst(::isApostrophe)
        val second = if (cut == 1 && word.length > 3) 2 else -1
        return String(CharArray(low.length) { if (it == 0 || it == second) word[it] else low[it] })
    }

    /** A list typed by the viewer ("UK |, US:" or one per line) as separate entries. */
    fun parseList(raw: String): List<String> = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
