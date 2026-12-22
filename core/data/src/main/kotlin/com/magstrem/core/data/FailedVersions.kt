package com.magstrem.core.data

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Versions of a channel (HD, FHD, backup entries) that failed while another version of it played. For half an hour the
 * channel opens on one that works, instead of waiting for the broken one to fail again on every visit. Kept in memory
 * only, and only by what really happened: when every version fails (no internet) nothing is remembered.
 */
@Singleton
class FailedVersions internal constructor(private val clock: () -> Long) {
    @Inject constructor() : this(System::currentTimeMillis)

    private val failedAt = ConcurrentHashMap<Long, Long>()

    /** Channel row [id] played, after the versions in [instead] had failed. */
    fun worked(id: Long, instead: Set<Long>) {
        val now = clock()
        instead.forEach { failedAt[it] = now }
        failedAt.remove(id)
    }

    /** The viewer picked this version: it gets its chance again. */
    fun forget(id: Long) { failedAt.remove(id) }

    /** The versions to pass over now. */
    fun recent(): Set<Long> {
        val now = clock()
        failedAt.entries.removeAll { now - it.value >= SKIP_MS }
        return failedAt.keys.toSet()
    }

    companion object { const val SKIP_MS = 30 * 60_000L }
}
