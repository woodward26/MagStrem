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
)
