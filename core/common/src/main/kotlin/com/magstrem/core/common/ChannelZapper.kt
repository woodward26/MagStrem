package com.magstrem.core.common

/**
 * Channel up/down navigation over an ordered list of channel ids, wrapping at both ends.
 * Kept free of Android types so behaviour is covered by host unit tests.
 */
object ChannelZapper {
    fun <T> step(items: List<T>, current: T?, delta: Int): T? {
        if (items.isEmpty()) return null
        val index = current?.let(items::indexOf) ?: -1
        if (index < 0) return if (delta >= 0) items.first() else items.last()
        val size = items.size
        return items[((index + delta) % size + size) % size]
    }

    /** Resolves a typed channel number: exact match, else the nearest higher number, else null. */
    fun <T> byNumber(items: List<T>, number: Int, numberOf: (T) -> Int): T? =
        items.firstOrNull { numberOf(it) == number }
            ?: items.filter { numberOf(it) > number }.minByOrNull(numberOf)
}
