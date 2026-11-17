package com.magstrem.core.model

/** The automatic refresh choices for a playlist, in hours (0 = off). */
val REFRESH_INTERVALS = listOf(0, 3, 6, 12, 24)

/** How long the guide may go without an update before screens say it may be out of date (twice its 6 h cadence). */
const val EPG_STALE_AFTER_MS = 12 * 3_600_000L

/**
 * "Updated 2 h ago", and whether that is stale: older than twice the refresh interval (a missed run is normal, two
 * are not). With automatic refresh off nothing is ever called stale; the date still shows.
 */
data class Freshness(val label: String, val stale: Boolean) {
    companion object {
        fun of(lastRefreshedAt: Long?, intervalHours: Int, now: Long): Freshness {
            if (lastRefreshedAt == null) return Freshness("Not loaded yet", stale = false)
            val ageMs = (now - lastRefreshedAt).coerceAtLeast(0)
            val label = "Updated " + ago(ageMs)
            return Freshness(label, stale = intervalHours > 0 && ageMs > 2L * intervalHours * 3_600_000L)
        }

        fun ago(ms: Long): String {
            val min = ms / 60_000
            return when {
                min < 1 -> "just now"
                min < 60 -> "$min min ago"
                min < 48 * 60 -> "${min / 60} h ago"
                else -> "${min / (24 * 60)} days ago"
            }
        }

        fun intervalLabel(hours: Int): String = if (hours <= 0) "Off" else "Every $hours h"
    }
}
