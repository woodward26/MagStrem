package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Local viewing history for recommendations (never uploaded). kind = CHANNEL (key = "playlistId:remoteId")
 * or MEDIA (key = encoded MediaKey). [categories] is a "|"-joined channel group or genre list.
 */
@Entity(
    tableName = "watch_event",
    foreignKeys = [ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profileId", "startedAt"), Index("profileId", "kind", "itemKey")],
)
data class WatchEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val kind: String,
    val itemKey: String,
    val title: String,
    val categories: String,
    val startedAt: Long,
    val durationMs: Long,
)

@Dao
interface WatchHistoryDao {
    @Insert suspend fun insert(e: WatchEventEntity): Long

    @Query("SELECT * FROM watch_event WHERE profileId = :profileId AND startedAt >= :since ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recent(profileId: Long, since: Long, limit: Int = 5_000): List<WatchEventEntity>

    @Query("DELETE FROM watch_event WHERE startedAt < :before")
    suspend fun prune(before: Long)

    @Query("DELETE FROM watch_event WHERE profileId = :profileId")
    suspend fun clear(profileId: Long)
}
