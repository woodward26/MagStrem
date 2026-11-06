package com.magstrem.core.matching

import com.magstrem.core.model.Channel
import com.magstrem.core.model.LogicalChannel

object LogicalChannels {
    /**
     * Collapses stream variants (same playlist + variant key) into logical channels, keeping the list
     * order of each group's first appearance. The primary is the best variant: not seen offline, then
     * non-backup, highest quality, then the lowest channel number.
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
        .then { a, b -> StreamVariants.preferredOrder.compare(StreamVariants.traits(a.name), StreamVariants.traits(b.name)) }
        .thenBy { it.number }
}
