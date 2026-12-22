package com.magstrem.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** States: SCHEDULED → RECORDING → COMPLETED | FAILED | CANCELLED. */
@Entity(
    tableName = "recording",
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId"), Index("state", "startMillis"), Index("seriesRuleId")],
)
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val channelRemoteId: String,
    val channelName: String,
    val title: String,
    val episode: String?,
    val description: String?,
    val startMillis: Long,
    val stopMillis: Long,
    val prePaddingMs: Long,
    val postPaddingMs: Long,
    val state: String,
    /** Absolute path of the .ts file once recording started. */
    val filePath: String?,
    val storageId: String,
    val bytes: Long = 0,
    /** Actual recorded duration from the segmenter's PTS, in ms. */
    val recordedMs: Long = 0,
    val error: String? = null,
    val seriesRuleId: Long? = null,
    val createdAt: Long,
    /**
     * How the bytes arrive: CONNECTION (the DVR engine opens its own request, for scheduled recordings) or TAP
     * (written from the live player's own connection while the channel plays; the engine never touches it).
     */
    @ColumnInfo(defaultValue = "CONNECTION") val mode: String = MODE_CONNECTION,
) {
    companion object {
        const val MODE_CONNECTION = "CONNECTION"
        const val MODE_TAP = "TAP"
    }
}

@Entity(
    tableName = "series_rule",
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId")],
)
data class SeriesRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val title: String,
    /** Null = any channel on the playlist. */
    val channelRemoteId: String?,
    val newOnly: Boolean,
    val prePaddingMs: Long,
    val postPaddingMs: Long,
    val storageId: String,
    val createdAt: Long,
    /** TITLE: every airing of the show named [title]. WORD: every programme with [title] in its title. */
    @ColumnInfo(defaultValue = "TITLE") val kind: String = KIND_TITLE,
) {
    companion object {
        const val KIND_TITLE = "TITLE"
        const val KIND_WORD = "WORD"
    }
}

@Dao
interface RecordingDao {
    @Insert suspend fun insert(r: RecordingEntity): Long
    @Update suspend fun update(r: RecordingEntity)
    @Query("SELECT * FROM recording WHERE id = :id") suspend fun get(id: Long): RecordingEntity?
    @Query("DELETE FROM recording WHERE id = :id") suspend fun delete(id: Long)

    /** Jobs for the DVR engine: scheduled or running recordings that open their own connection. */
    @Query("SELECT * FROM recording WHERE state IN ('SCHEDULED','RECORDING') AND mode = 'CONNECTION' ORDER BY startMillis")
    suspend fun pending(): List<RecordingEntity>

    /** Recordings being written from a player's connection (or left so by a stopped app). */
    @Query("SELECT * FROM recording WHERE state = 'RECORDING' AND mode = 'TAP'")
    suspend fun tapping(): List<RecordingEntity>

    @Query("SELECT * FROM recording ORDER BY CASE state WHEN 'RECORDING' THEN 0 WHEN 'SCHEDULED' THEN 1 ELSE 2 END, startMillis DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recording WHERE playlistId = :playlistId AND channelRemoteId = :remoteId AND startMillis = :start AND state != 'CANCELLED' LIMIT 1")
    suspend fun find(playlistId: Long, remoteId: String, start: Long): RecordingEntity?

    /**
     * What the series rules must not schedule again: everything scheduled, recorded, cancelled or recorded and then
     * deleted (kept as CANCELLED). A failed recording is not in it, so a repeat gets another chance.
     */
    @Query("SELECT * FROM recording WHERE playlistId = :playlistId AND state != 'FAILED' AND mode = 'CONNECTION'")
    suspend fun settled(playlistId: Long): List<RecordingEntity>

    @Query("UPDATE recording SET state = :state, error = :error WHERE id = :id")
    suspend fun setState(id: Long, state: String, error: String?)

    @Query("UPDATE recording SET bytes = :bytes, recordedMs = :recordedMs WHERE id = :id")
    suspend fun progress(id: Long, bytes: Long, recordedMs: Long)

    /** The series is stopped: its scheduled airings go, and so does what it remembered as cancelled or deleted. */
    @Query("DELETE FROM recording WHERE seriesRuleId = :ruleId AND state IN ('SCHEDULED','CANCELLED')")
    suspend fun deletePlansForRule(ruleId: Long)

    @Insert suspend fun insertRule(r: SeriesRuleEntity): Long
    @Query("DELETE FROM series_rule WHERE id = :id") suspend fun deleteRule(id: Long)
    @Query("SELECT * FROM series_rule ORDER BY title") suspend fun rules(): List<SeriesRuleEntity>
    @Query("SELECT * FROM series_rule ORDER BY title") fun observeRules(): Flow<List<SeriesRuleEntity>>
    @Query("SELECT * FROM series_rule WHERE playlistId = :playlistId AND kind = 'TITLE' AND title = :title AND (channelRemoteId IS :remoteId OR channelRemoteId IS NULL) LIMIT 1")
    suspend fun findRule(playlistId: Long, title: String, remoteId: String?): SeriesRuleEntity?
    @Query("SELECT * FROM series_rule WHERE playlistId = :playlistId AND kind = 'WORD' AND title = :word COLLATE NOCASE LIMIT 1")
    suspend fun findWordRule(playlistId: Long, word: String): SeriesRuleEntity?
}
