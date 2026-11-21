package com.magstrem.core.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** How hard Android is asking the app to give memory back (mapped from its trim callbacks). */
enum class TrimLevel {
    /** The app's screens are no longer visible. */
    UI_HIDDEN,
    /** Running, but the TV is low on memory. */
    LOW,
    /** In the background, on the list of processes Android may stop. */
    BACKGROUND,
    /** About to be stopped, or Android reports low memory outright. */
    CRITICAL;

    /** At least as severe as [other]. */
    fun atLeast(other: TrimLevel) = ordinal >= other.ordinal
}

/**
 * Something holding memory it can rebuild (a cache of network answers, a catalogue snapshot). [trim] drops what the
 * [level] warrants. Never the playing stream, the database, or anything the viewer saved.
 */
interface Trimmable {
    /** Short name for diagnostics. */
    val trimName: String
    fun trim(level: TrimLevel)
}

/**
 * Hands Android's memory callbacks to every [Trimmable] in the app (bound into a set by each module). Reacts to the
 * callbacks only: no polling, no forced garbage collection. Image memory is not here: Coil registers its own
 * callbacks and trims its cache itself.
 */
@Singleton
class MemoryManager @Inject constructor(private val parts: Set<@JvmSuppressWildcards Trimmable>) {
    private val _last = MutableStateFlow<TrimLevel?>(null)
    /** The last level Android asked for in this process (null: none yet). */
    val lastLevel: StateFlow<TrimLevel?> = _last.asStateFlow()
    @Volatile var trims: Int = 0
        private set

    val names: List<String> get() = parts.map { it.trimName }.sorted()

    fun trim(level: TrimLevel) {
        _last.value = level
        trims++
        parts.forEach { p -> runCatching { p.trim(level) } }
    }

    companion object {
        // android.content.ComponentCallbacks2 levels (kept here so this module stays plain Kotlin).
        private const val RUNNING_MODERATE = 5
        private const val RUNNING_LOW = 10
        private const val RUNNING_CRITICAL = 15
        private const val UI_HIDDEN = 20
        private const val BACKGROUND = 40
        private const val MODERATE = 60
        private const val COMPLETE = 80

        /** The [TrimLevel] for an `onTrimMemory` level, or null for one that asks nothing of the app. */
        fun levelOf(androidLevel: Int): TrimLevel? = when {
            androidLevel >= COMPLETE -> TrimLevel.CRITICAL
            androidLevel >= BACKGROUND || androidLevel == MODERATE -> TrimLevel.BACKGROUND
            androidLevel >= UI_HIDDEN -> TrimLevel.UI_HIDDEN
            androidLevel >= RUNNING_CRITICAL -> TrimLevel.CRITICAL
            androidLevel >= RUNNING_LOW -> TrimLevel.LOW
            androidLevel >= RUNNING_MODERATE -> null
            else -> null
        }
    }
}

/**
 * A size-bounded map that drops the least recently used entry beyond [maxEntries]. Thread-safe. For caches of
 * answers that can be fetched again: it keeps a long session from growing them without limit.
 */
class BoundedMap<K, V>(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > maxEntries
    }

    operator fun get(key: K): V? = synchronized(map) { map[key] }
    operator fun set(key: K, value: V) { synchronized(map) { map[key] = value } }
    fun remove(key: K): V? = synchronized(map) { map.remove(key) }
    fun clear() = synchronized(map) { map.clear() }
    val size: Int get() = synchronized(map) { map.size }
    fun removeKeysIf(predicate: (K) -> Boolean) = synchronized(map) { map.keys.removeAll { predicate(it) } }
    /** Keeps the [keep] most recently used entries. */
    fun trimTo(keep: Int) = synchronized(map) {
        val drop = map.size - keep
        if (drop > 0) map.keys.take(drop).toList().forEach { map.remove(it) }
    }
}
