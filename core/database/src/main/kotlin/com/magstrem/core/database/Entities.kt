package com.magstrem.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Refresh strategy ("generation swap"): a refresh writes rows tagged with a new generation, then a
 * single transaction flips [PlaylistEntity.activeGeneration] and deletes the old generation. Queries
 * only read the active generation, so a failed or cancelled refresh never leaves a half-empty list.
 */
@Entity(tableName = "playlist")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,
    val epgUrlHint: String?,
    val userAgent: String?,
    val autoRefreshHours: Int,
    val lastRefreshedAt: Long?,
    val lastError: String?,
    val activeGeneration: Long = 0,
    /** Comma separated Xtream output formats ("ts,m3u8"); null for M3U. */
    val allowedFormats: String? = null,
    val createdAt: Long,
)

@Entity(
    tableName = "category",
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId", "generation")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val generation: Long,
    val remoteId: String,
    val name: String,
    val sortOrder: Int,
)

@Entity(
    tableName = "channel",
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [
        Index("playlistId", "generation", "number"),
        Index("playlistId", "remoteId"),
        Index("categoryId"),
    ],
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val generation: Long,
    /** Stable across refreshes (Xtream stream_id, or a name-derived key for M3U) so prefs survive. */
    val remoteId: String,
    val number: Int,
    val name: String,
    val categoryId: Long?,
    val logoUrl: String?,
    /** Direct URL for M3U; `xtream:<streamId>` for Xtream (credentials are resolved at play time). */
    val streamUrl: String,
    val tvgId: String?,
    val tvgName: String?,
    val variantKey: String,
    val qualityRank: Int,
    val userAgent: String?,
    val referrer: String?,
    val headersJson: String?,
    val catchupDays: Int?,
    val sortOrder: Int,
    /** M3U catch-up rule (`catchup` type and `catchup-source` template); null for Xtream and plain channels. */
    val catchupType: String? = null,
    val catchupSource: String? = null,
    /** DRM the playlist declared (StreamDrm.toMap as JSON); holds licence URLs or keys, never log it. */
    val drmJson: String? = null,
)

/** A viewer profile. Favourites, history, hidden channels and home layout are per profile. */
@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorIndex: Int,
    val createdAt: Long,
    /** PBKDF2 hash of the profile's remote-key PIN (Base64), null when the profile is not locked. Never the PIN itself. */
    val pinHash: String? = null,
    val pinSalt: String? = null,
    /**
     * Live TV (guide, channels, live sport) hidden for this profile. Needs an SQL default: the fresh-install
     * seed inserts the default profile without naming this column.
     */
    @androidx.room.ColumnInfo(defaultValue = "0") val liveTvOff: Boolean = false,
)

/** Per-profile channel preferences, keyed by the stable id so they survive playlist refreshes. */
@Entity(
    tableName = "channel_pref",
    primaryKeys = ["profileId", "playlistId", "remoteId"],
    foreignKeys = [
        ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("lastWatchedAt"), Index("isFavorite"), Index("playlistId")],
)
data class ChannelPrefEntity(
    val profileId: Long,
    val playlistId: Long,
    val remoteId: String,
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val favoriteOrder: Long = 0,
    val lastWatchedAt: Long? = null,
)

@Entity(
    tableName = "reminder",
    foreignKeys = [
        ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId", "playlistId", "remoteId", "startMillis", unique = true), Index("playlistId"), Index("startMillis")],
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val playlistId: Long,
    val remoteId: String,
    val channelName: String,
    val title: String,
    val startMillis: Long,
    val stopMillis: Long,
    val createdAt: Long,
)

/**
 * Latest health information per channel. Probe fields come from an explicit reachability check;
 * `lastVideo*` fields are recorded from real playback (resolution/fps cannot be known without decoding).
 */
@Entity(
    tableName = "stream_health",
    primaryKeys = ["playlistId", "remoteId"],
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
)
data class StreamHealthEntity(
    val playlistId: Long,
    val remoteId: String,
    val checkedAt: Long? = null,
    val reachable: Boolean? = null,
    val latencyMs: Int? = null,
    val httpCode: Int? = null,
    val error: String? = null,
    val lastVideo: String? = null,
    val lastStartupMs: Int? = null,
    val lastPlayedAt: Long? = null,
)

@Entity(tableName = "epg_source")
data class EpgSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Null when the URL is derived at refresh time (Xtream xmltv.php needs the stored credentials). */
    val url: String?,
    val playlistId: Long?,
    val enabled: Boolean = true,
    val lastRefreshedAt: Long? = null,
    val lastError: String? = null,
    val activeGeneration: Long = 0,
    /** When an update last failed; with [lastError] it keeps a guide that cannot be had from being asked at every start. */
    val lastFailedAt: Long? = null,
)

/**
 * What an Xtream panel answered for one channel's programmes ([kind]: its archive listing, or now and next), kept so a
 * restart does not ask again. [entries] is JSON (core/data PanelListings).
 */
@Entity(
    tableName = "panel_listing",
    primaryKeys = ["playlistId", "remoteId", "kind"],
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("fetchedAt")],
)
data class PanelListingEntity(
    val playlistId: Long,
    val remoteId: String,
    val kind: String,
    val fetchedAt: Long,
    val entries: String,
)

@Entity(tableName = "epg_channel", primaryKeys = ["sourceId", "xmltvId", "generation"])
data class EpgChannelEntity(
    val sourceId: Long,
    val xmltvId: String,
    val generation: Long,
    /** Display names joined with '\n'. */
    val displayNames: String,
    val iconUrl: String?,
)

@Entity(
    tableName = "programme",
    indices = [Index("sourceId", "channelId", "startMillis"), Index("stopMillis")],
)
data class ProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val generation: Long,
    val channelId: String,
    val startMillis: Long,
    val stopMillis: Long,
    val title: String,
    val subTitle: String?,
    val description: String?,
    val categories: String?,
    val episode: String?,
    val iconUrl: String?,
    val isLive: Boolean,
    val isNew: Boolean,
)

@Entity(tableName = "epg_mapping", primaryKeys = ["playlistId", "remoteId"], indices = [Index("status")])
data class EpgMappingEntity(
    val playlistId: Long,
    val remoteId: String,
    val sourceId: Long,
    val xmltvId: String,
    val confidence: Double,
    /** [com.magstrem.core.model.EpgMappingStatus] name. */
    val status: String,
    val reason: String,
    val updatedAt: Long,
)

/** One WeTrakr scrobble event waiting to be sent ([media] is the title as JSON: ids, title, year, episode). */
@Entity(tableName = "wetrakr_scrobble")
data class WeTrakrScrobbleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** start, pause or stop. */
    val action: String,
    val media: String,
    val progress: Double,
    val createdAt: Long,
    val attempts: Int = 0,
)
