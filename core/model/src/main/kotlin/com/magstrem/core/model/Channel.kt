package com.magstrem.core.model

/** Video quality tier inferred from a channel name or stream metadata. Ordered low → high. */
enum class StreamQuality(val label: String, val rank: Int) {
    UNKNOWN("", 0),
    SD("SD", 1),
    HD("HD", 2),
    FHD("FHD", 3),
    UHD("4K", 4),
}

/** Name-derived traits of one stream variant (e.g. "Sports Network FHD HEVC Backup"). */
data class VariantTraits(
    val quality: StreamQuality,
    val isHevc: Boolean,
    val isBackup: Boolean,
    val frameRate: Int?,
    /** Timeshift offset in hours, e.g. "+1" channels. These are NOT variants of the base channel. */
    val timeshiftHours: Int?,
)

data class Channel(
    val id: Long,
    val playlistId: Long,
    val remoteId: String,
    val number: Int,
    val name: String,
    val categoryId: Long?,
    val categoryName: String?,
    val logoUrl: String?,
    val tvgId: String?,
    val epgChannelId: String?,
    val variantKey: String,
    val quality: StreamQuality,
    val isFavorite: Boolean,
    val catchupDays: Int?,
    val isHidden: Boolean = false,
    val favoriteOrder: Long = 0,
    val epgStatus: EpgMappingStatus? = null,
    val health: ChannelHealth? = null,
)

/**
 * What is known about a stream's health. [latencyMs]/[reachable] come from an explicit probe;
 * [lastVideo] ("1080p50") is recorded from real playback, never guessed.
 */
data class ChannelHealth(
    val reachable: Boolean?,
    val latencyMs: Int?,
    val checkedAt: Long?,
    val lastVideo: String?,
) {
    /** "[1080p50 • 140ms]" style label; null when nothing is known. */
    val label: String?
        get() = listOfNotNull(lastVideo, latencyMs?.let { "${it}ms" }, if (reachable == false) "offline" else null)
            .takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

/** One logical channel with all its alternative streams; [primary] is the preferred variant. */
data class LogicalChannel(val primary: Channel, val variants: List<Channel>) {
    val hasAlternatives: Boolean get() = variants.size > 1
}

data class ChannelCategory(
    val id: Long,
    val playlistId: Long,
    val name: String,
    val channelCount: Int,
)

/** Everything the player needs to open a stream. Never log [url] or [headers]. */
data class PlaybackRequest(
    val channelId: Long,
    val url: String,
    val headers: Map<String, String>,
    val userAgent: String?,
    val isLive: Boolean = true,
    /** Where on-demand playback starts (resume position). Ignored for live streams. */
    val startPositionMs: Long = 0,
) {
    override fun toString(): String = "PlaybackRequest(channelId=$channelId, url=<redacted>, headers=${headers.keys})"
}
