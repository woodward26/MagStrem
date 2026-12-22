package com.magstrem.core.matching

import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel

object LogicalChannels {
    /**
     * Collapses stream variants (same playlist + variant key) into logical channels, keeping the list
     * order of each group's first appearance. The primary is the best variant: not one that just [failed], not seen
     * offline, then non-backup, highest quality, 50 or 60 pictures a second before 25 or 30 (sport is smoother), then
     * the lowest channel number. Quality is the picture a version really played at when it has played here ("FHD" in a
     * name is often wrong); the name's tag only for versions never played.
     */
    fun group(channels: List<Channel>, failed: Set<Long> = emptySet()): List<LogicalChannel> {
        val groups = LinkedHashMap<Pair<Long, String>, MutableList<Channel>>()
        for (c in channels) groups.getOrPut(c.playlistId to c.variantKey) { mutableListOf() } += c
        return groups.values.map { variants ->
            val ordered = order(variants, failed)
            LogicalChannel(ordered.first().let { p -> if (variants.any { it.isFavorite }) p.copy(isFavorite = true) else p }, ordered)
        }
    }

    /** The versions of one channel best-first; those that just [failed] last. */
    fun order(variants: List<Channel>, failed: Set<Long> = emptySet()): List<Channel> =
        if (failed.isEmpty()) variants.sortedWith(variantOrder) else variants.sortedWith(compareBy<Channel> { it.id in failed }.then(variantOrder))

    private val variantOrder: Comparator<Channel> = compareBy<Channel> { if (it.health?.reachable == false) 1 else 0 }
        .thenBy { StreamVariants.traits(it.name).isBackup }
        .thenByDescending { it.knownQuality.rank }
        .thenByDescending { isSmooth(it) }
        .thenByDescending { StreamVariants.traits(it.name).isHevc }
        .thenBy { it.number }

    /** 50 or 60 pictures a second: as it played here ("1080p50"), else as its name says. */
    private fun isSmooth(c: Channel): Boolean = ((playedRate.find(c.health?.lastVideo.orEmpty())?.groupValues?.get(1)?.toIntOrNull())
        ?: StreamVariants.traits(c.name).frameRate ?: 0) >= 48

    private val playedRate = Regex("""^\d{3,4}p(\d{2,3})""")
}
