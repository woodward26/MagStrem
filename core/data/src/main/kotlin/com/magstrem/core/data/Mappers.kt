package com.magstrem.core.data

import com.magstrem.core.database.ChannelRow
import com.magstrem.core.database.PlaylistRow
import com.magstrem.core.database.ProgrammeEntity
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelHealth
import com.magstrem.core.model.EpgMappingStatus
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.PlaylistSourceType
import com.magstrem.core.model.StreamQuality

internal fun ChannelRow.toModel() = Channel(
    id = id, playlistId = playlistId, remoteId = remoteId, number = number,
    name = if (ChannelNameStyle.normalCase.value) com.magstrem.core.model.ChannelNames.normalCase(name) else name,
    categoryId = categoryId,
    // Group names repeat across thousands of channels; one shared copy each instead of one per row read.
    categoryName = categoryName?.intern(), logoUrl = logoUrl, tvgId = tvgId,
    epgChannelId = epgChannelId, variantKey = variantKey,
    quality = StreamQuality.entries.firstOrNull { it.rank == qualityRank } ?: StreamQuality.UNKNOWN,
    isFavorite = isFavorite, catchupDays = catchupDays, isHidden = isHidden, favoriteOrder = favoriteOrder,
    epgStatus = epgStatus?.let { s -> EpgMappingStatus.entries.firstOrNull { it.name == s } },
    health = if (healthCheckedAt == null && lastVideo == null) null else ChannelHealth(healthReachable, healthLatencyMs, healthCheckedAt, lastVideo),
)

internal fun PlaylistRow.toModel() = Playlist(
    id = id, name = name,
    type = PlaylistSourceType.entries.firstOrNull { it.name == type } ?: PlaylistSourceType.M3U_URL,
    epgUrlHint = epgUrlHint, userAgent = userAgent, autoRefreshHours = autoRefreshHours,
    lastRefreshedAt = lastRefreshedAt, lastError = lastError, channelCount = channelCount,
)

internal fun ProgrammeEntity.toModel() = EpgProgramme(
    channelId = channelId, startMillis = startMillis, stopMillis = stopMillis, title = title,
    subTitle = subTitle, description = description,
    categories = categories?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
    episodeNumber = episode, iconUrl = iconUrl, isLive = isLive, isNew = isNew,
)
