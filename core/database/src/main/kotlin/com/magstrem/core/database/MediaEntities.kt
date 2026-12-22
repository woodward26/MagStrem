package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A configured on-demand media source. Tokens/passwords live in the SecretStore under `media:<id>:*`. */
@Entity(tableName = "media_source")
data class MediaSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val name: String,
    /** Server base URL, or `smb://host/share` for shares. Never contains credentials. */
    val baseUrl: String?,
    /** Server-side user id (Jellyfin/Emby) or machine id (Plex). */
    val userId: String?,
    /** For Xtream VOD: the playlist whose login is reused. */
    val playlistId: Long?,
    val createdAt: Long,
    val lastError: String? = null,
)

@Entity(
    tableName = "watch_progress",
    primaryKeys = ["profileId", "sourceId", "itemId"],
    foreignKeys = [
        ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(MediaSourceEntity::class, ["id"], ["sourceId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sourceId"), Index("profileId", "updatedAt")],
)
data class WatchProgressEntity(
    val profileId: Long,
    val sourceId: Long,
    val itemId: String,
    val type: String,
    val title: String,
    val seriesTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val updatedAt: Long,
    /** When this position was last pushed to the server; null = not yet synced. */
    val syncedAt: Long?,
)

/** Cached provider responses (TMDB/OMDb JSON, title matches) with their fetch time for TTL checks. */
@Entity(tableName = "metadata_cache")
data class MetadataCacheEntity(
    @PrimaryKey val cacheKey: String,
    val json: String,
    val fetchedAt: Long,
)

/**
 * One page of an add-on catalog as it was last read (titles only: no stream links, no watch progress, no add-on
 * address), so Movies and TV Shows show their catalog rows at once after a restart and keep them when an add-on is
 * down. [json] is the page as `core:data` encodes it.
 */
@Entity(tableName = "catalog_page", primaryKeys = ["sourceId", "libraryId", "offset"], indices = [Index("fetchedAt")])
data class CatalogPageEntity(
    val sourceId: Long,
    val libraryId: String,
    val offset: Int,
    val json: String,
    val fetchedAt: Long,
)

@Dao
interface CatalogPageDao {
    @Query("SELECT * FROM catalog_page WHERE sourceId = :sourceId AND libraryId = :libraryId AND `offset` = :offset")
    suspend fun get(sourceId: Long, libraryId: String, offset: Int): CatalogPageEntity?

    @Upsert
    suspend fun put(entity: CatalogPageEntity)

    @Query("DELETE FROM catalog_page WHERE sourceId = :sourceId")
    suspend fun deleteSource(sourceId: Long)

    @Query("DELETE FROM catalog_page WHERE fetchedAt < :before")
    suspend fun prune(before: Long): Int
}

@Dao
interface MediaSourceDao {
    @Query("SELECT * FROM media_source ORDER BY createdAt")
    fun observeAll(): Flow<List<MediaSourceEntity>>

    @Query("SELECT * FROM media_source ORDER BY createdAt")
    suspend fun getAll(): List<MediaSourceEntity>

    @Query("SELECT * FROM media_source WHERE id = :id")
    suspend fun get(id: Long): MediaSourceEntity?

    @Query("SELECT * FROM media_source WHERE playlistId = :playlistId")
    suspend fun forPlaylist(playlistId: Long): MediaSourceEntity?

    @Insert
    suspend fun insert(entity: MediaSourceEntity): Long

    @Query("DELETE FROM media_source WHERE id = :id")
    suspend fun delete(id: Long)

    // Only when it changes: an unchanged write would still wake everything observing the sources.
    @Query("UPDATE media_source SET lastError = :error WHERE id = :id AND lastError IS NOT :error")
    suspend fun setError(id: Long, error: String?)

    @Query("UPDATE media_source SET baseUrl = :baseUrl, userId = :userId WHERE id = :id")
    suspend fun setConnection(id: Long, baseUrl: String?, userId: String?)
}

@Dao
interface WatchProgressDao {
    @Query("SELECT * FROM watch_progress WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId")
    suspend fun get(profileId: Long, sourceId: Long, itemId: String): WatchProgressEntity?

    @Upsert
    suspend fun upsert(entity: WatchProgressEntity)

    /** Continue Watching: started, not finished, most recent first. */
    @Query("SELECT * FROM watch_progress WHERE profileId = :profileId AND completed = 0 AND positionMs >= :minPositionMs ORDER BY updatedAt DESC LIMIT :limit")
    fun observeInProgress(profileId: Long, minPositionMs: Long, limit: Int): Flow<List<WatchProgressEntity>>

    /** Every title this profile started and did not finish. */
    @Query("SELECT * FROM watch_progress WHERE profileId = :profileId AND completed = 0")
    suspend fun unfinished(profileId: Long): List<WatchProgressEntity>

    /** History: everything this profile started or finished, most recent first. */
    @Query("SELECT * FROM watch_progress WHERE profileId = :profileId ORDER BY updatedAt DESC LIMIT :limit")
    fun observeHistory(profileId: Long, limit: Int): Flow<List<WatchProgressEntity>>

    @Query("SELECT * FROM watch_progress WHERE profileId = :profileId AND sourceId = :sourceId AND itemId IN (:itemIds)")
    suspend fun getMany(profileId: Long, sourceId: Long, itemIds: List<String>): List<WatchProgressEntity>

    @Query("SELECT * FROM watch_progress WHERE syncedAt IS NULL OR syncedAt < updatedAt")
    suspend fun unsynced(): List<WatchProgressEntity>

    @Query("UPDATE watch_progress SET syncedAt = :at WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId")
    suspend fun markSynced(profileId: Long, sourceId: Long, itemId: String, at: Long)

    @Query("DELETE FROM watch_progress WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId")
    suspend fun delete(profileId: Long, sourceId: Long, itemId: String)

    /** Everything started and not finished, for the profile: Continue watching empties (finished titles stay watched). */
    @Query("DELETE FROM watch_progress WHERE profileId = :profileId AND completed = 0")
    suspend fun deleteUnfinished(profileId: Long): Int
}

@Dao
interface MetadataCacheDao {
    @Query("SELECT * FROM metadata_cache WHERE cacheKey = :key")
    suspend fun get(key: String): MetadataCacheEntity?

    @Upsert
    suspend fun put(entity: MetadataCacheEntity)

    @Query("DELETE FROM metadata_cache WHERE fetchedAt < :before")
    suspend fun prune(before: Long): Int
}
