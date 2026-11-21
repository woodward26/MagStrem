package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A channel the viewer made from their on-demand library ("Custom TV"). Only the recipe and the schedule's start are
 * stored: what plays when is worked out from them (see CustomSchedule), so nothing grows with time.
 */
@Entity(tableName = "custom_channel")
data class CustomChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** GENRE, KEYWORD or FOLDER. */
    val kind: String,
    /** The genre, the word, or the folder's library id. */
    val value: String,
    /** The source of a FOLDER recipe. */
    val sourceId: Long? = null,
    /** The folder's name, for display. */
    val label: String? = null,
    /** When the loop started: the schedule's anchor. */
    val epochMs: Long,
    val createdAt: Long,
)

@Dao
interface CustomChannelDao {
    @Insert suspend fun insert(c: CustomChannelEntity): Long
    @Query("SELECT * FROM custom_channel ORDER BY createdAt") fun observeAll(): Flow<List<CustomChannelEntity>>
    @Query("SELECT * FROM custom_channel WHERE id = :id") suspend fun get(id: Long): CustomChannelEntity?
    @Query("UPDATE custom_channel SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)
    @Query("DELETE FROM custom_channel WHERE id = :id") suspend fun delete(id: Long)
}

/** People the viewer follows (a local list: no notifications service exists for it). */
@Entity(tableName = "followed_person")
data class FollowedPersonEntity(
    @PrimaryKey val personId: Long,
    val name: String,
    val profileUrl: String?,
    val followedAt: Long,
)

@Dao
interface FollowedPersonDao {
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun follow(p: FollowedPersonEntity)
    @Query("DELETE FROM followed_person WHERE personId = :id") suspend fun unfollow(id: Long)
    @Query("SELECT EXISTS(SELECT 1 FROM followed_person WHERE personId = :id)") fun observeFollowing(id: Long): Flow<Boolean>
    @Query("SELECT * FROM followed_person ORDER BY followedAt DESC") fun observeAll(): Flow<List<FollowedPersonEntity>>
}
