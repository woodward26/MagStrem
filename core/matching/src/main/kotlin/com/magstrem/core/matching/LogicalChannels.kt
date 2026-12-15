package com.magstrem.core.matching

import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel

object LogicalChannels {
    /**
     * Collapses stream variants (same playlist + variant key) into logical channels, keeping the list
     * order of each group's first appearance. The primary is the best variant: not seen offline, then
     * non-backup, highest quality, then the lowest channel number. Quality is the picture a version really played
     * at when it has played here ("FHD" in a name is often wrong); the name's tag only for versions never played.
     */
    fun group(channels: List<Channel>): List<LogicalChannel> {
        val groups = LinkedHashMap<Pair<Long, String>, MutableList<Channel>>()
        for (c in channels) groups.getOrPut(c.playlistId to c.variantKey) { mutableListOf() } += c
        return groups.values.map { variants ->
            val ordered = variants.sortedWith(variantOrder)
            LogicalChannel(ordered.first().let { p -> if (variants.any { it.isFavorite }) p.copy(isFavorite = true) else p }, ordered)
        }
    }

    val variantOrder: Comparator<Channel> = compareBy<Channel> { if (it.health?.reachable == false) 1 else 0 }
        .thenBy { StreamVariants.traits(it.name).isBackup }
        .thenByDescending { it.knownQuality.rank }
        .thenByDescending { StreamVariants.traits(it.name).isHevc }
        .thenBy { it.number }
}
