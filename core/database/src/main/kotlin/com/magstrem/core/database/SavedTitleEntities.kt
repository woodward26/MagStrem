package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A film or show the viewer put on their list (My list), per profile. The title and artwork are kept so the row
 * shows at once, before any source answers. Removing a source removes its titles from every list.
 */
@Entity(
    tableName = "saved_title",
    primaryKeys = ["profileId", "sourceId", "itemId"],
    foreignKeys = [
        ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(MediaSourceEntity::class, ["id"], ["sourceId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sourceId"), Index("profileId", "savedAt")],
)
data class SavedTitleEntity(
    val profileId: Long,
    val sourceId: Long,
    val itemId: String,
    /** MOVIE, SERIES or VIDEO (a loose file on a share). */
    val type: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val savedAt: Long,
)

@Dao
interface SavedTitleDao {
    /** The profile's list, last added first. */
    @Query("SELECT * FROM saved_title WHERE profileId = :profileId ORDER BY savedAt DESC")
    fun observe(profileId: Long): Flow<List<SavedTitleEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_title WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId)")
    fun observeSaved(profileId: Long, sourceId: Long, itemId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_title WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId)")
    suspend fun isSaved(profileId: Long, sourceId: Long, itemId: String): Boolean

    /** Every profile's list (for a backup). */
    @Query("SELECT * FROM saved_title ORDER BY profileId, savedAt")
    suspend fun all(): List<SavedTitleEntity>

    @Upsert
    suspend fun upsert(entity: SavedTitleEntity)

    @Query("DELETE FROM saved_title WHERE profileId = :profileId AND sourceId = :sourceId AND itemId = :itemId")
    suspend fun delete(profileId: Long, sourceId: Long, itemId: String)
}
