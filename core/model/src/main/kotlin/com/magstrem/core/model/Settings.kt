package com.magstrem.core.model

/**
 * Buffer profiles trade start-up / zap latency against rebuffer resilience.
 * Values are milliseconds of media.
 */
enum class BufferProfile(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val liveTargetOffsetMs: Long,
) {
    LOW_LATENCY(2_000, 12_000, 500, 1_500, 3_000),
    BALANCED(6_000, 30_000, 1_000, 2_500, 6_000),
    STABLE(15_000, 60_000, 2_500, 5_000, 12_000),
}

data class AppSettings(
    val numericEntryTimeoutMs: Long = 1_500,
    val bufferProfile: BufferProfile = BufferProfile.BALANCED,
    val epgDaysAhead: Int = 3,
    val epgTimeShiftMinutes: Int = 0,
    val showStreamInfo: Boolean = true,
    val lastChannelId: Long? = null,
    val autoPlayLastChannel: Boolean = false,
    /** Show "Sports HD / FHD / 4K" as one channel with selectable versions. */
    val groupVariants: Boolean = true,
    /** On a playback error, automatically try the channel's next version. */
    val autoFailover: Boolean = true,
    /** Timeshift ring buffer length in minutes; 0 disables pause/rewind of live TV. */
    val timeshiftMinutes: Int = 0,
    /** DVR padding: start this many minutes early / stop this many minutes late (guides are often off). */
    val recordingPrePaddingMinutes: Int = 1,
    val recordingPostPaddingMinutes: Int = 5,
)

/** Where the timeshift buffer and recordings are written. */
data class StorageLocation(val id: String, val label: String, val path: String, val freeBytes: Long, val totalBytes: Long, val removable: Boolean)

data class Profile(val id: Long, val name: String, val colorIndex: Int)

enum class HomeRow(val title: String) {
    RESUME_MEDIA("Continue watching"),
    CONTINUE_WATCHING("Recent channels"),
    ON_NOW("On now"),
    FAVORITES("Favorite channels"),
    REMINDERS("Your reminders"),
    CATEGORIES("Browse categories"),
}

data class HomeRowSetting(val row: HomeRow, val enabled: Boolean)

object HomeLayoutDefaults {
    val rows: List<HomeRowSetting> = HomeRow.entries.map { HomeRowSetting(it, true) }

    /** Encodes as "ROW:1,ROW:0"; unknown rows are dropped and missing rows appended (forward compatible). */
    fun encode(rows: List<HomeRowSetting>): String = rows.joinToString(",") { "${it.row.name}:${if (it.enabled) 1 else 0}" }

    fun decode(raw: String?): List<HomeRowSetting> {
        if (raw.isNullOrBlank()) return rows
        val parsed = raw.split(',').mapNotNull { part ->
            val row = HomeRow.entries.firstOrNull { it.name == part.substringBefore(':') } ?: return@mapNotNull null
            HomeRowSetting(row, part.substringAfter(':', "1") != "0")
        }.distinctBy { it.row }
        return parsed + HomeRow.entries.filter { r -> parsed.none { it.row == r } }.map { HomeRowSetting(it, true) }
    }
}

data class Reminder(
    val id: Long,
    val playlistId: Long,
    val remoteId: String,
    val channelName: String,
    val title: String,
    val startMillis: Long,
    val stopMillis: Long,
)
