package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val ACTIVE_CHANNEL = "c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)"
private const val ACTIVE_STATUSES = "('EXACT','AUTO','CONFIRMED','MANUAL')"
private const val CHANNEL_ROW = """
    SELECT c.id, c.playlistId, c.remoteId, c.number, c.name, c.categoryId, cat.name AS categoryName,
           c.logoUrl, c.tvgId, c.variantKey, c.qualityRank, c.catchupDays,
           COALESCE(p.isFavorite, 0) AS isFavorite,
           CASE WHEN m.status IN $ACTIVE_STATUSES THEN m.xmltvId END AS epgChannelId
    FROM channel c
    LEFT JOIN category cat ON cat.id = c.categoryId
    LEFT JOIN channel_pref p ON p.playlistId = c.playlistId AND p.remoteId = c.remoteId
    LEFT JOIN epg_mapping m ON m.playlistId = c.playlistId AND m.remoteId = c.remoteId
"""
private const val VISIBLE = "COALESCE(p.isHidden, 0) = 0"

@Dao
interface PlaylistDao {
    @Query(
        """SELECT pl.id, pl.name, pl.type, pl.epgUrlHint, pl.userAgent, pl.autoRefreshHours, pl.lastRefreshedAt, pl.lastError,
           (SELECT COUNT(*) FROM channel c WHERE c.playlistId = pl.id AND c.generation = pl.activeGeneration) AS channelCount
           FROM playlist pl ORDER BY pl.createdAt""",
    )
    fun observeAll(): Flow<List<PlaylistRow>>

    @Query("SELECT * FROM playlist WHERE id = :id")
    suspend fun get(id: Long): PlaylistEntity?

    @Query("SELECT * FROM playlist ORDER BY createdAt")
    suspend fun getAll(): List<PlaylistEntity>

    @Insert
    suspend fun insert(entity: PlaylistEntity): Long

    @Query("DELETE FROM playlist WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE playlist SET lastError = :error WHERE id = :id")
    suspend fun setError(id: Long, error: String?)

    @Query("UPDATE playlist SET allowedFormats = :formats WHERE id = :id")
    suspend fun setAllowedFormats(id: Long, formats: String?)

    @Query("UPDATE playlist SET epgUrlHint = :url WHERE id = :id")
    suspend fun setEpgUrlHint(id: Long, url: String?)
}

@Dao
interface ChannelDao {
    @Insert
    suspend fun insertChannels(channels: List<ChannelEntity>)

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    /** Atomically activates a fully written generation and drops everything older. */
    @Transaction
    suspend fun activateGeneration(playlistId: Long, generation: Long, refreshedAt: Long) {
        setActiveGeneration(playlistId, generation, refreshedAt)
        deleteChannelsExcept(playlistId, generation)
        deleteCategoriesExcept(playlistId, generation)
    }

    /** Removes rows from an abandoned (failed/cancelled) refresh. */
    @Transaction
    suspend fun discardGeneration(playlistId: Long, generation: Long) {
        deleteChannelGeneration(playlistId, generation)
        deleteCategoryGeneration(playlistId, generation)
    }

    @Query("UPDATE playlist SET activeGeneration = :generation, lastRefreshedAt = :refreshedAt, lastError = NULL WHERE id = :playlistId")
    suspend fun setActiveGeneration(playlistId: Long, generation: Long, refreshedAt: Long)

    @Query("DELETE FROM channel WHERE playlistId = :playlistId AND generation != :generation")
    suspend fun deleteChannelsExcept(playlistId: Long, generation: Long)

    @Query("DELETE FROM category WHERE playlistId = :playlistId AND generation != :generation")
    suspend fun deleteCategoriesExcept(playlistId: Long, generation: Long)

    @Query("DELETE FROM channel WHERE playlistId = :playlistId AND generation = :generation")
    suspend fun deleteChannelGeneration(playlistId: Long, generation: Long)

    @Query("DELETE FROM category WHERE playlistId = :playlistId AND generation = :generation")
    suspend fun deleteCategoryGeneration(playlistId: Long, generation: Long)

    @Query(
        """SELECT cat.id, cat.playlistId, cat.name,
           (SELECT COUNT(*) FROM channel c LEFT JOIN channel_pref p ON p.playlistId = c.playlistId AND p.remoteId = c.remoteId
            WHERE c.categoryId = cat.id AND $VISIBLE) AS channelCount
           FROM category cat
           WHERE cat.playlistId = :playlistId AND cat.generation = (SELECT activeGeneration FROM playlist WHERE id = :playlistId)
           ORDER BY cat.sortOrder""",
    )
    fun observeCategories(playlistId: Long): Flow<List<CategoryRow>>

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE AND (:categoryId IS NULL OR c.categoryId = :categoryId) ORDER BY c.number, c.sortOrder")
    fun observeChannels(playlistId: Long, categoryId: Long?): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE ORDER BY c.number, c.sortOrder")
    suspend fun channelsOf(playlistId: Long): List<ChannelRow>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.isFavorite = 1 AND $VISIBLE ORDER BY p.favoriteOrder, c.number")
    fun observeFavorites(): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.lastWatchedAt IS NOT NULL AND $VISIBLE ORDER BY p.lastWatchedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE c.id = :id")
    suspend fun getRow(id: Long): ChannelRow?

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND c.remoteId = :remoteId AND $ACTIVE_CHANNEL LIMIT 1")
    suspend fun getRowByRemoteId(playlistId: Long, remoteId: String): ChannelRow?

    @Query("SELECT * FROM channel WHERE id = :id")
    suspend fun get(id: Long): ChannelEntity?

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND c.variantKey = :variantKey AND $ACTIVE_CHANNEL ORDER BY c.qualityRank DESC")
    suspend fun variants(playlistId: Long, variantKey: String): List<ChannelRow>

    @Query("SELECT c.remoteId, c.name, c.tvgId, c.tvgName, c.logoUrl FROM channel c WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL")
    suspend fun matchDescriptors(playlistId: Long): List<ChannelMatchRow>

    @Query("SELECT * FROM channel_pref WHERE playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun pref(playlistId: Long, remoteId: String): ChannelPrefEntity?

    @Upsert
    suspend fun upsertPref(pref: ChannelPrefEntity)

    @Transaction
    suspend fun toggleFavorite(playlistId: Long, remoteId: String, now: Long): Boolean {
        val current = pref(playlistId, remoteId) ?: ChannelPrefEntity(playlistId, remoteId)
        val updated = current.copy(isFavorite = !current.isFavorite, favoriteOrder = now)
        upsertPref(updated)
        return updated.isFavorite
    }

    @Transaction
    suspend fun markWatched(playlistId: Long, remoteId: String, now: Long) {
        val current = pref(playlistId, remoteId) ?: ChannelPrefEntity(playlistId, remoteId)
        upsertPref(current.copy(lastWatchedAt = now))
    }
}

@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_source ORDER BY id")
    fun observeSources(): Flow<List<EpgSourceEntity>>

    @Query("SELECT * FROM epg_source WHERE enabled = 1 ORDER BY id")
    suspend fun enabledSources(): List<EpgSourceEntity>

    @Query("SELECT * FROM epg_source WHERE id = :id")
    suspend fun source(id: Long): EpgSourceEntity?

    @Query("SELECT * FROM epg_source WHERE playlistId = :playlistId")
    suspend fun sourcesForPlaylist(playlistId: Long): List<EpgSourceEntity>

    @Insert
    suspend fun insertSource(source: EpgSourceEntity): Long

    @Query("DELETE FROM epg_source WHERE id = :id")
    suspend fun deleteSource(id: Long)

    @Query("DELETE FROM epg_source WHERE playlistId = :playlistId")
    suspend fun deleteSourcesForPlaylist(playlistId: Long)

    @Query("UPDATE epg_source SET lastError = :error WHERE id = :id")
    suspend fun setSourceError(id: Long, error: String?)

    @Insert
    suspend fun insertChannels(channels: List<EpgChannelEntity>)

    @Insert
    suspend fun insertProgrammes(programmes: List<ProgrammeEntity>)

    @Transaction
    suspend fun activateGeneration(sourceId: Long, generation: Long, refreshedAt: Long) {
        setActiveGeneration(sourceId, generation, refreshedAt)
        deleteProgrammesExcept(sourceId, generation)
        deleteChannelsExcept(sourceId, generation)
    }

    @Transaction
    suspend fun discardGeneration(sourceId: Long, generation: Long) {
        deleteProgrammeGeneration(sourceId, generation)
        deleteChannelGeneration(sourceId, generation)
    }

    @Query("UPDATE epg_source SET activeGeneration = :generation, lastRefreshedAt = :refreshedAt, lastError = NULL WHERE id = :sourceId")
    suspend fun setActiveGeneration(sourceId: Long, generation: Long, refreshedAt: Long)

    @Query("DELETE FROM programme WHERE sourceId = :sourceId AND generation != :generation")
    suspend fun deleteProgrammesExcept(sourceId: Long, generation: Long)

    @Query("DELETE FROM epg_channel WHERE sourceId = :sourceId AND generation != :generation")
    suspend fun deleteChannelsExcept(sourceId: Long, generation: Long)

    @Query("DELETE FROM programme WHERE sourceId = :sourceId AND generation = :generation")
    suspend fun deleteProgrammeGeneration(sourceId: Long, generation: Long)

    @Query("DELETE FROM epg_channel WHERE sourceId = :sourceId AND generation = :generation")
    suspend fun deleteChannelGeneration(sourceId: Long, generation: Long)

    @Query("DELETE FROM programme WHERE stopMillis < :before")
    suspend fun pruneEndedBefore(before: Long): Int

    @Query(
        """SELECT e.sourceId, e.xmltvId, e.displayNames, e.iconUrl FROM epg_channel e
           JOIN epg_source s ON s.id = e.sourceId
           WHERE s.enabled = 1 AND e.generation = s.activeGeneration""",
    )
    suspend fun activeChannels(): List<EpgChannelRow>

    @Query("SELECT * FROM epg_mapping WHERE playlistId = :playlistId")
    suspend fun mappings(playlistId: Long): List<EpgMappingEntity>

    @Upsert
    suspend fun upsertMappings(mappings: List<EpgMappingEntity>)

    @Query("UPDATE epg_mapping SET status = :status, updatedAt = :now WHERE playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun setMappingStatus(playlistId: Long, remoteId: String, status: String, now: Long)

    @Query(
        """SELECT p.* FROM programme p
           JOIN epg_mapping m ON p.sourceId = m.sourceId AND p.channelId = m.xmltvId
           JOIN epg_source s ON s.id = p.sourceId
           WHERE m.playlistId = :playlistId AND m.remoteId = :remoteId AND m.status IN $ACTIVE_STATUSES
             AND p.generation = s.activeGeneration AND p.stopMillis > :now
           ORDER BY p.startMillis LIMIT :limit""",
    )
    suspend fun upcoming(playlistId: Long, remoteId: String, now: Long, limit: Int): List<ProgrammeEntity>

    @Query(
        """SELECT m.remoteId, p.title, p.startMillis, p.stopMillis FROM epg_mapping m
           JOIN programme p ON p.sourceId = m.sourceId AND p.channelId = m.xmltvId
           JOIN epg_source s ON s.id = p.sourceId
           WHERE m.playlistId = :playlistId AND m.status IN $ACTIVE_STATUSES
             AND p.generation = s.activeGeneration AND p.startMillis <= :now AND p.stopMillis > :now""",
    )
    suspend fun nowPlaying(playlistId: Long, now: Long): List<NowPlayingRow>

    @Query(
        """SELECT m.playlistId, m.remoteId, c.name AS channelName, m.sourceId, m.xmltvId,
                  (SELECT e.displayNames FROM epg_channel e JOIN epg_source s ON s.id = e.sourceId
                   WHERE e.sourceId = m.sourceId AND e.xmltvId = m.xmltvId AND e.generation = s.activeGeneration) AS epgNames,
                  m.confidence, m.reason
           FROM epg_mapping m
           JOIN channel c ON c.playlistId = m.playlistId AND c.remoteId = m.remoteId
           WHERE m.status = 'SUGGESTED' AND c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)
           GROUP BY m.playlistId, m.remoteId
           ORDER BY m.confidence DESC""",
    )
    fun observeSuggestions(): Flow<List<SuggestionRow>>
}
