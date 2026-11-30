package com.magstrem.core.model

/** How the channels of a group are listed. */
enum class ChannelSort(val label: String) {
    PLAYLIST("Playlist order"),
    NUMBER("Channel number"),
    NAME("Name A–Z"),
    RECENT("Recently watched first"),
    FAVOURITES("Favourites first"),
}

/** The viewer's own settings for one channel group: a name to show, how its channels are sorted, hidden or not. */
data class GroupPrefs(val name: String? = null, val sort: ChannelSort? = null, val hidden: Boolean = false) {
    val isDefault: Boolean get() = name.isNullOrBlank() && sort == null && !hidden
}

/**
 * The viewer's corrections to the guide, kept with the settings (the downloaded guide is never rewritten, so each
 * one can be changed or undone at once):
 * - [playlistOffsets]: minutes added to every programme time of a playlist's guide, for a guide that runs early or
 *   late (a provider in another time zone, daylight saving not yet applied);
 * - [channelOffsets]: the same for one channel ("playlistId:remoteId"), taking the place of the playlist's;
 * - [groups]: per group ("playlistId:group name"), see [GroupPrefs].
 */
data class GuideFixes(
    val playlistOffsets: Map<Long, Int> = emptyMap(),
    val channelOffsets: Map<String, Int> = emptyMap(),
    val groups: Map<String, GroupPrefs> = emptyMap(),
) {
    /** Minutes the guide of [remoteId] in [playlistId] is moved by (the channel's own, else the playlist's). */
    fun offsetMinutes(playlistId: Long, remoteId: String): Int =
        channelOffsets[channelKey(playlistId, remoteId)] ?: playlistOffsets[playlistId] ?: 0

    fun offsetMillis(playlistId: Long, remoteId: String): Long = offsetMinutes(playlistId, remoteId) * 60_000L

    fun group(playlistId: Long, name: String): GroupPrefs = groups[groupKey(playlistId, name)] ?: GroupPrefs()

    fun withPlaylistOffset(playlistId: Long, minutes: Int): GuideFixes =
        copy(playlistOffsets = (playlistOffsets - playlistId).let { if (clamp(minutes) == 0) it else it + (playlistId to clamp(minutes)) })

    /** [minutes] null removes the channel's own offset (it follows its playlist again). */
    fun withChannelOffset(playlistId: Long, remoteId: String, minutes: Int?): GuideFixes {
        val key = channelKey(playlistId, remoteId)
        return copy(channelOffsets = (channelOffsets - key).let { if (minutes == null) it else it + (key to clamp(minutes)) })
    }

    fun withGroup(playlistId: Long, name: String, update: (GroupPrefs) -> GroupPrefs): GuideFixes {
        val key = groupKey(playlistId, name)
        val next = update(groups[key] ?: GroupPrefs()).let { it.copy(name = it.name?.trim()?.takeIf { n -> n.isNotEmpty() && n != name }) }
        return copy(groups = (groups - key).let { if (next.isDefault) it else it + (key to next) })
    }

    fun encode(): String = buildList {
        playlistOffsets.forEach { (id, m) -> add("po=${enc("$id")}=$m") }
        channelOffsets.forEach { (k, m) -> add("co=${enc(k)}=$m") }
        groups.forEach { (k, g) -> add("g=${enc(k)}=${enc(g.name.orEmpty())}=${g.sort?.name.orEmpty()}=${if (g.hidden) 1 else 0}") }
    }.joinToString(";")

    companion object {
        /** Twelve hours either way covers any time-zone mix-up; the guide moves in half hours. */
        const val MAX_OFFSET_MINUTES = 12 * 60
        const val OFFSET_STEP_MINUTES = 30

        fun channelKey(playlistId: Long, remoteId: String) = "$playlistId:$remoteId"
        fun groupKey(playlistId: Long, name: String) = "$playlistId:${name.trim().lowercase()}"
        fun clamp(minutes: Int) = minutes.coerceIn(-MAX_OFFSET_MINUTES, MAX_OFFSET_MINUTES)

        /** "+1 h 30 min", "−2 h", "No change". */
        fun offsetLabel(minutes: Int): String {
            if (minutes == 0) return "No change"
            val sign = if (minutes > 0) "+" else "−"
            val h = kotlin.math.abs(minutes) / 60
            val m = kotlin.math.abs(minutes) % 60
            return sign + listOfNotNull(h.takeIf { it > 0 }?.let { "$it h" }, m.takeIf { it > 0 }?.let { "$it min" }).joinToString(" ")
        }

        /** Unknown or damaged entries are skipped, so older and newer versions read each other's saved fixes. */
        fun decode(raw: String?): GuideFixes {
            if (raw.isNullOrBlank()) return GuideFixes()
            val po = HashMap<Long, Int>(); val co = HashMap<String, Int>(); val gs = HashMap<String, GroupPrefs>()
            raw.split(';').forEach { entry ->
                val p = entry.split('=')
                runCatching {
                    when (p[0]) {
                        "po" -> po[dec(p[1]).toLong()] = clamp(p[2].toInt())
                        "co" -> co[dec(p[1])] = clamp(p[2].toInt())
                        "g" -> gs[dec(p[1])] = GroupPrefs(
                            name = dec(p[2]).takeIf { it.isNotBlank() },
                            sort = ChannelSort.entries.firstOrNull { it.name == p[3] },
                            hidden = p[4] == "1",
                        )
                    }
                }
            }
            return GuideFixes(po, co, gs)
        }

        private fun enc(s: String) = java.net.URLEncoder.encode(s, Charsets.UTF_8)
        private fun dec(s: String) = java.net.URLDecoder.decode(s, Charsets.UTF_8)
    }
}

/** Channels of a group in the order [sort] gives; [recent] lists channel ids most recently watched first. */
object ChannelSorting {
    fun sort(rows: List<LogicalChannel>, sort: ChannelSort, recent: List<Long> = emptyList(), displayName: (String) -> String = { it }): List<LogicalChannel> = when (sort) {
        ChannelSort.PLAYLIST -> rows
        ChannelSort.NUMBER -> rows.sortedBy { it.primary.number }
        ChannelSort.NAME -> rows.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { displayName(it.primary.name) })
        ChannelSort.FAVOURITES -> rows.sortedByDescending { lc -> lc.variants.any { it.isFavorite } || lc.primary.isFavorite } // stable: keeps the playlist order within each part
        ChannelSort.RECENT -> {
            val rank = recent.withIndex().associate { (i, id) -> id to i }
            rows.sortedBy { lc -> lc.variants.minOfOrNull { rank[it.id] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE }
        }
    }
}
