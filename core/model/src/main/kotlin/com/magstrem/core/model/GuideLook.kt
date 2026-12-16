package com.magstrem.core.model

/** Height of a guide row. */
enum class GuideRowSize(val label: String, val heightDp: Int) { COMPACT("Compact", 30), STANDARD("Standard", 46), LARGE("Large", 54), EXTRA_LARGE("Extra large", 64) }

/**
 * How much the guide fits on screen, independent of the channel-list rows: Dense (more rows, one-line titles)
 * for the two smaller row sizes, Comfortable (taller cells, two-line titles) for the two larger.
 */
enum class GuideDensity { DENSE, COMFORTABLE }

/** Size of the guide's text, relative to standard. */
enum class GuideTextSize(val label: String, val scale: Float) { SMALL("Small", 0.88f), STANDARD("Standard", 1f), LARGE("Large", 1.15f), EXTRA_LARGE("Extra large", 1.32f) }

/** The information area above the grid. */
enum class GuideHeaderMode(val label: String) { FULL("Full: picture and description"), COMPACT("Compact: one line"), OFF("Off: more rows") }

/** The column of channel groups left of the grid. */
enum class GuideCategoryMode(val label: String) {
    /** Open while choosing a group; folds away when the cursor goes into the grid and comes back with Left. */
    AUTO("Folds away while browsing"),
    ALWAYS("Always shown"),
}

/**
 * How the guide looks, all of it the viewer's choice. Stored as one value (see [encode]); unknown or missing
 * fields fall back to the defaults, so older and newer versions read each other's saved look.
 */
data class GuideLook(
    val channelNumbers: Boolean = true,
    val channelLogos: Boolean = true,
    val channelNames: Boolean = true,
    val rowSize: GuideRowSize = GuideRowSize.STANDARD,
    /** Hours of programmes across the screen. */
    val hoursOnScreen: Float = 2f,
    val textSize: GuideTextSize = GuideTextSize.STANDARD,
    val header: GuideHeaderMode = GuideHeaderMode.FULL,
    val categories: GuideCategoryMode = GuideCategoryMode.AUTO,
    /** Start time inside each programme ("7:30 News"). */
    val startTimes: Boolean = false,
    /** Programmes that have ended are greyed out. */
    val dimEnded: Boolean = true,
    /** A red dot on sport that is on now. */
    val sportDots: Boolean = true,
    /** The vertical line at the current time. */
    val nowLine: Boolean = true,
    /** Date and time in the corner. */
    val clock: Boolean = true,
    /** OK on a channel airing now plays it in the guide's window first; OK again on it goes full screen. */
    val okPreviewFirst: Boolean = true,
    /** Channel names shown without a country or provider tag in front ("UK | Sky Sports 1" as "Sky Sports 1"). */
    val removeNameTags: Boolean = false,
    /** The viewer's own text to drop from the start or end of channel names (see [ChannelNames]). */
    val namePrefixes: List<String> = emptyList(),
    val nameSuffixes: List<String> = emptyList(),
    /** How channels are listed in every group that has no order of its own (see [GroupPrefs.sort]). */
    val channelSort: ChannelSort = ChannelSort.PLAYLIST,
    /** With favourite channels, the guide opens on Favourites rather than All channels. */
    val openOnFavourites: Boolean = true,
    /** Programmes faintly coloured by kind (sport, news, films…; see [ProgrammeTypes]), a thin stronger edge on each. */
    val typeColours: Boolean = false,
) {
    /** The name to show for a channel called [name]. */
    fun displayName(name: String): String =
        if (!removeNameTags && namePrefixes.isEmpty() && nameSuffixes.isEmpty()) name
        else ChannelNames.clean(name, removeNameTags, namePrefixes, nameSuffixes)

    val spanMillis: Long get() = (hoursOnScreen * 3_600_000L).toLong()

    val density: GuideDensity get() = if (rowSize.heightDp <= GuideRowSize.STANDARD.heightDp) GuideDensity.DENSE else GuideDensity.COMFORTABLE

    /** Lines a programme title may take in a cell: never cut to nothing, two where the cell is tall enough. */
    val titleLines: Int get() = if (density == GuideDensity.COMFORTABLE) 2 else 1

    fun encode(): String = listOf(
        "num=${b(channelNumbers)}", "logo=${b(channelLogos)}", "name=${b(channelNames)}", "row=${rowSize.name}", "hours=$hoursOnScreen",
        "text=${textSize.name}", "head=${header.name}", "cats=${categories.name}", "times=${b(startTimes)}", "dim=${b(dimEnded)}",
        "sport=${b(sportDots)}", "now=${b(nowLine)}", "clock=${b(clock)}", "okprev=${b(okPreviewFirst)}", "tags=${b(removeNameTags)}",
        "pre=${list(namePrefixes)}", "suf=${list(nameSuffixes)}", "order=${channelSort.name}", "favopen=${b(openOnFavourites)}", "kinds=${b(typeColours)}",
    ).joinToString(";")

    companion object {
        val HOURS = listOf(1f, 1.5f, 2f, 3f, 4f)

        fun decode(raw: String?): GuideLook {
            if (raw.isNullOrBlank()) return GuideLook()
            val m = raw.split(';').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val d = GuideLook()
            fun bool(k: String, def: Boolean) = m[k]?.let { it == "1" } ?: def
            return GuideLook(
                channelNumbers = bool("num", d.channelNumbers),
                channelLogos = bool("logo", d.channelLogos),
                // At least one way to tell channels apart stays on.
                channelNames = bool("name", d.channelNames) || (!bool("logo", d.channelLogos) && !bool("num", d.channelNumbers)),
                rowSize = GuideRowSize.entries.firstOrNull { it.name == m["row"] } ?: d.rowSize,
                hoursOnScreen = m["hours"]?.toFloatOrNull()?.takeIf { it in HOURS } ?: d.hoursOnScreen,
                textSize = GuideTextSize.entries.firstOrNull { it.name == m["text"] } ?: d.textSize,
                header = GuideHeaderMode.entries.firstOrNull { it.name == m["head"] } ?: d.header,
                categories = GuideCategoryMode.entries.firstOrNull { it.name == m["cats"] } ?: d.categories,
                startTimes = bool("times", d.startTimes),
                dimEnded = bool("dim", d.dimEnded),
                sportDots = bool("sport", d.sportDots),
                nowLine = bool("now", d.nowLine),
                clock = bool("clock", d.clock),
                okPreviewFirst = bool("okprev", d.okPreviewFirst),
                removeNameTags = bool("tags", d.removeNameTags),
                namePrefixes = unlist(m["pre"]),
                nameSuffixes = unlist(m["suf"]),
                channelSort = ChannelSort.entries.firstOrNull { it.name == m["order"] } ?: d.channelSort,
                openOnFavourites = bool("favopen", d.openOnFavourites),
                typeColours = bool("kinds", d.typeColours),
            )
        }

        private fun b(v: Boolean) = if (v) "1" else "0"

        // Lists may hold any text ("UK |", "US:"), so they are URL-encoded inside the ";"/"=" format.
        private fun list(v: List<String>) = java.net.URLEncoder.encode(v.joinToString("\n"), Charsets.UTF_8)
        private fun unlist(raw: String?): List<String> =
            raw?.let { runCatching { java.net.URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    }
}
