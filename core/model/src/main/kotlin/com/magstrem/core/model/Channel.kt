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
)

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
) {
    override fun toString(): String = "PlaybackRequest(channelId=$channelId, url=<redacted>, headers=${headers.keys})"
}
