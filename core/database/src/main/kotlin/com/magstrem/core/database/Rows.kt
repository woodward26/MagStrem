package com.magstrem.core.database

/** Query projections. */
data class PlaylistRow(
    val id: Long,
    val name: String,
    val type: String,
    val epgUrlHint: String?,
    val userAgent: String?,
    val autoRefreshHours: Int,
    val lastRefreshedAt: Long?,
    val lastError: String?,
    val channelCount: Int,
)

data class CategoryRow(val id: Long, val playlistId: Long, val name: String, val channelCount: Int)

data class ChannelRow(
    val id: Long,
    val playlistId: Long,
    val remoteId: String,
    val number: Int,
    val name: String,
    val categoryId: Long?,
    val categoryName: String?,
    val logoUrl: String?,
    val tvgId: String?,
    val variantKey: String,
    val qualityRank: Int,
    val catchupDays: Int?,
    val isFavorite: Boolean,
    val epgChannelId: String?,
)

data class ChannelMatchRow(
    val remoteId: String,
    val name: String,
    val tvgId: String?,
    val tvgName: String?,
    val logoUrl: String?,
)

data class EpgChannelRow(val sourceId: Long, val xmltvId: String, val displayNames: String, val iconUrl: String?)

data class NowPlayingRow(val remoteId: String, val title: String, val startMillis: Long, val stopMillis: Long)

data class SuggestionRow(
    val playlistId: Long,
    val remoteId: String,
    val channelName: String,
    val sourceId: Long,
    val xmltvId: String,
    val epgNames: String?,
    val confidence: Double,
    val reason: String,
)
