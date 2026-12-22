package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val ACTIVE_CHANNEL = "c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)"
private const val ACTIVE_STATUSES = "('EXACT','AUTO','CONFIRMED','MANUAL')"

/** Every channel query is scoped to one profile through the `:profileId` join on channel_pref. */
private const val CHANNEL_ROW = """
    SELECT c.id, c.playlistId, c.remoteId, c.number, c.name, c.categoryId, cat.name AS categoryName,
           c.logoUrl, c.tvgId, c.variantKey, c.qualityRank, c.catchupDays,
           COALESCE(p.isFavorite, 0) AS isFavorite,
           COALESCE(p.isHidden, 0) AS isHidden,
           COALESCE(p.favoriteOrder, 0) AS favoriteOrder,
           CASE WHEN m.status IN $ACTIVE_STATUSES THEN m.xmltvId END AS epgChannelId,
           m.status AS epgStatus,
           h.reachable AS healthReachable, h.latencyMs AS healthLatencyMs, h.checkedAt AS healthCheckedAt,
           h.lastVideo AS lastVideo
    FROM channel c
    LEFT JOIN category cat ON cat.id = c.categoryId
    LEFT JOIN channel_pref p ON p.profileId = :profileId AND p.playlistId = c.playlistId AND p.remoteId = c.remoteId
    LEFT JOIN epg_mapping m ON m.playlistId = c.playlistId AND m.remoteId = c.remoteId
    LEFT JOIN stream_health h ON h.playlistId = c.playlistId AND h.remoteId = c.remoteId
"""
private const val VISIBLE = "COALESCE(p.isHidden, 0) = 0"

@Dao
interface PlaylistDao {
    /** Provider Health: every count for one playlist in a single query (active generation only). */
    @Query(
        """
        SELECT
          (SELECT COUNT(*) FROM channel c JOIN playlist p ON p.id = c.playlistId AND c.generation = p.activeGeneration WHERE c.playlistId = :id) AS channels,
          (SELECT COUNT(*) FROM channel c JOIN playlist p ON p.id = c.playlistId AND c.generation = p.activeGeneration
             JOIN epg_mapping m ON m.playlistId = c.playlistId AND m.remoteId = c.remoteId
             WHERE c.playlistId = :id AND m.status IN ('EXACT', 'AUTO', 'CONFIRMED', 'MANUAL')) AS withGuide,
          (SELECT COUNT(*) FROM channel c JOIN playlist p ON p.id = c.playlistId AND c.generation = p.activeGeneration
             WHERE c.playlistId = :id AND (c.catchupDays > 0 OR c.catchupType IS NOT NULL)) AS catchup,
          (SELECT COUNT(*) FROM stream_health h WHERE h.playlistId = :id AND h.reachable = 0) AS dead,
          (SELECT c.remoteId FROM channel c JOIN playlist p ON p.id = c.playlistId AND c.generation = p.activeGeneration
             WHERE c.playlistId = :id AND c.catchupDays > 0 ORDER BY c.sortOrder LIMIT 1) AS catchupSample
        """,
    )
    suspend fun health(id: Long): PlaylistHealthRow

    @Query("UPDATE playlist SET autoRefreshHours = :hours WHERE id = :playlistId")
    suspend fun setAutoRefreshHours(playlistId: Long, hours: Int)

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

    @Query("UPDATE playlist SET lastError = :error WHERE id = :id AND lastError IS NOT :error")
    suspend fun setError(id: Long, error: String?)

    @Query("UPDATE playlist SET allowedFormats = :formats WHERE id = :id")
    suspend fun setAllowedFormats(id: Long, formats: String?)

    @Query("UPDATE playlist SET epgUrlHint = :url WHERE id = :id")
    suspend fun setEpgUrlHint(id: Long, url: String?)
}

@Dao
interface ChannelDao {
    /** Channels not checked since [before], never-checked first: what the background sampler looks at next. */
    @Query(
        """SELECT c.id FROM channel c LEFT JOIN stream_health h ON h.playlistId = c.playlistId AND h.remoteId = c.remoteId
           WHERE $ACTIVE_CHANNEL AND (h.checkedAt IS NULL OR h.checkedAt < :before)
           ORDER BY COALESCE(h.checkedAt, 0), c.id LIMIT :limit""",
    )
    suspend fun dueForCheck(before: Long, limit: Int): List<Long>

    /** Longest catch-up archive any current channel has, in days (0 when none). */
    @Query("SELECT COALESCE(MAX(c.catchupDays), 0) FROM channel c JOIN playlist pl ON pl.id = c.playlistId AND c.generation = pl.activeGeneration")
    suspend fun maxCatchupDays(): Int

    @Query("SELECT COUNT(*) FROM channel c JOIN playlist pl ON pl.id = c.playlistId AND c.generation = pl.activeGeneration WHERE c.playlistId = :playlistId")
    suspend fun countForPlaylist(playlistId: Long): Int

    @Insert
    suspend fun insertChannels(channels: List<ChannelEntity>)

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    /** Atomically activates a fully written generation and drops everything older. */
    @Transaction
    suspend fun activateGeneration(playlistId: Long, generation: Long, refreshedAt: Long) {
        renumberIfPerCategory(playlistId, generation)
        setActiveGeneration(playlistId, generation, refreshedAt)
        deleteChannelsExcept(playlistId, generation)
        deleteCategoriesExcept(playlistId, generation)
    }

    /**
     * Some providers number each category from 1. Channel lists are ordered by number, so All channels would then
     * interleave the categories (every channel 1, then every channel 2, ...) and a typed number would be ambiguous.
     * When at least a fifth of a generation's channels repeat another's number, the channels are numbered 1, 2, 3...
     * in the provider's category order instead (and, within a category, in its own order).
     */
    suspend fun renumberIfPerCategory(playlistId: Long, generation: Long) {
        val (count, distinct) = numberCounts(playlistId, generation).let { it.total to it.distinctNumbers }
        if (count < 2 || (count - distinct) * 5 < count) return
        idsInCategoryOrder(playlistId, generation).forEachIndexed { i, id -> setNumber(id, i + 1) }
    }

    @Query("SELECT COUNT(*) AS total, COUNT(DISTINCT number) AS distinctNumbers FROM channel WHERE playlistId = :playlistId AND generation = :generation")
    suspend fun numberCounts(playlistId: Long, generation: Long): NumberCounts

    @Query(
        """SELECT c.id FROM channel c LEFT JOIN category cat ON cat.id = c.categoryId
           WHERE c.playlistId = :playlistId AND c.generation = :generation
           ORDER BY CASE WHEN cat.sortOrder IS NULL THEN 1 ELSE 0 END, cat.sortOrder, c.number, c.sortOrder""",
    )
    suspend fun idsInCategoryOrder(playlistId: Long, generation: Long): List<Long>

    @Query("UPDATE channel SET number = :number WHERE id = :id")
    suspend fun setNumber(id: Long, number: Int)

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
           (SELECT COUNT(*) FROM channel c LEFT JOIN channel_pref p ON p.profileId = :profileId AND p.playlistId = c.playlistId AND p.remoteId = c.remoteId
            WHERE c.categoryId = cat.id AND $VISIBLE) AS channelCount
           FROM category cat
           WHERE cat.playlistId = :playlistId AND cat.generation = (SELECT activeGeneration FROM playlist WHERE id = :playlistId)
           ORDER BY cat.sortOrder""",
    )
    fun observeCategories(playlistId: Long, profileId: Long): Flow<List<CategoryRow>>

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE AND (:categoryId IS NULL OR c.categoryId = :categoryId) ORDER BY c.number, c.sortOrder")
    fun observeChannels(playlistId: Long, categoryId: Long?, profileId: Long): Flow<List<ChannelRow>>

    /** Every channel of one group, hidden ones included (for managing the group from the phone). */
    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND c.categoryId = :categoryId ORDER BY c.number, c.sortOrder")
    suspend fun allInCategory(playlistId: Long, categoryId: Long, profileId: Long): List<ChannelRow>

    /** Groups of a playlist with how many channels each has and how many of them this profile hid. */
    @Query(
        """SELECT cat.id AS id, cat.name AS name,
           (SELECT COUNT(*) FROM channel c WHERE c.categoryId = cat.id) AS total,
           (SELECT COUNT(*) FROM channel c JOIN channel_pref p ON p.profileId = :profileId AND p.playlistId = c.playlistId AND p.remoteId = c.remoteId
             WHERE c.categoryId = cat.id AND p.isHidden = 1) AS hidden
           FROM category cat
           WHERE cat.playlistId = :playlistId AND cat.generation = (SELECT activeGeneration FROM playlist WHERE id = :playlistId)
           ORDER BY cat.sortOrder""",
    )
    suspend fun groupCounts(playlistId: Long, profileId: Long): List<GroupCount>

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE ORDER BY c.number, c.sortOrder")
    suspend fun channelsOf(playlistId: Long, profileId: Long): List<ChannelRow>

    /** The visible channels that keep an archive (catch-up days > 0), in channel order. */
    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE AND c.catchupDays > 0 ORDER BY c.number, c.sortOrder")
    suspend fun catchupChannelsOf(playlistId: Long, profileId: Long): List<ChannelRow>

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE ORDER BY c.number, c.sortOrder")
    fun observeChannelsOf(playlistId: Long, profileId: Long): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.isFavorite = 1 AND $VISIBLE ORDER BY p.favoriteOrder, c.number")
    fun observeFavorites(profileId: Long): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.isFavorite = 1 AND $VISIBLE ORDER BY p.favoriteOrder, c.number")
    suspend fun observeFavoritesOnce(profileId: Long): List<ChannelRow>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.lastWatchedAt IS NOT NULL AND $VISIBLE ORDER BY p.lastWatchedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int, profileId: Long): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND p.isHidden = 1 ORDER BY c.playlistId, c.number")
    fun observeHidden(profileId: Long): Flow<List<ChannelRow>>

    @Query("$CHANNEL_ROW WHERE $ACTIVE_CHANNEL AND $VISIBLE AND (c.name LIKE '%' || :query || '%' OR c.tvgName LIKE '%' || :query || '%') ORDER BY CASE WHEN c.name LIKE :query || '%' THEN 0 ELSE 1 END, c.number LIMIT :limit")
    suspend fun search(query: String, limit: Int, profileId: Long): List<ChannelRow>

    @Query("$CHANNEL_ROW WHERE c.id = :id")
    suspend fun getRow(id: Long, profileId: Long): ChannelRow?

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND c.remoteId = :remoteId AND $ACTIVE_CHANNEL LIMIT 1")
    suspend fun getRowByRemoteId(playlistId: Long, remoteId: String, profileId: Long): ChannelRow?

    @Query("SELECT * FROM channel WHERE id = :id")
    suspend fun get(id: Long): ChannelEntity?

    /** Channel in the playlist's active generation by its stable remote id (DVR jobs survive refreshes this way). */
    @Query("SELECT c.* FROM channel c WHERE c.playlistId = :playlistId AND c.remoteId = :remoteId AND $ACTIVE_CHANNEL LIMIT 1")
    suspend fun getByRemoteId(playlistId: Long, remoteId: String): ChannelEntity?

    @Query("$CHANNEL_ROW WHERE c.playlistId = :playlistId AND c.variantKey = :variantKey AND $ACTIVE_CHANNEL ORDER BY c.qualityRank DESC, c.sortOrder")
    suspend fun variants(playlistId: Long, variantKey: String, profileId: Long): List<ChannelRow>

    /** The same channel in the viewer's other playlists: same normalized name, or the same tvg-id when there is one. */
    @Query("$CHANNEL_ROW WHERE c.playlistId != :playlistId AND $ACTIVE_CHANNEL AND $VISIBLE AND (c.variantKey = :variantKey OR (:tvgId != '' AND c.tvgId = :tvgId)) ORDER BY c.playlistId, c.qualityRank DESC, c.sortOrder LIMIT 40")
    suspend fun otherSources(playlistId: Long, variantKey: String, tvgId: String, profileId: Long): List<ChannelRow>

    @Query("SELECT c.remoteId, c.name, c.tvgId, c.tvgName, c.logoUrl FROM channel c WHERE c.playlistId = :playlistId AND $ACTIVE_CHANNEL")
    suspend fun matchDescriptors(playlistId: Long): List<ChannelMatchRow>

    @Query("SELECT * FROM channel_pref WHERE profileId = :profileId AND playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun pref(profileId: Long, playlistId: Long, remoteId: String): ChannelPrefEntity?

    @Upsert
    suspend fun upsertPref(pref: ChannelPrefEntity)

    @Upsert
    suspend fun upsertPrefs(prefs: List<ChannelPrefEntity>)

    /** Favourite and hidden marks of every profile (for backups). */
    @Query("SELECT * FROM channel_pref WHERE isFavorite = 1 OR isHidden = 1")
    suspend fun markedPrefs(): List<ChannelPrefEntity>

    @Transaction
    suspend fun toggleFavorite(profileId: Long, playlistId: Long, remoteId: String, now: Long): Boolean {
        val current = pref(profileId, playlistId, remoteId) ?: ChannelPrefEntity(profileId, playlistId, remoteId)
        val updated = current.copy(isFavorite = !current.isFavorite, favoriteOrder = now)
        upsertPref(updated)
        return updated.isFavorite
    }

    @Transaction
    suspend fun setHidden(profileId: Long, playlistId: Long, remoteId: String, hidden: Boolean) {
        val current = pref(profileId, playlistId, remoteId) ?: ChannelPrefEntity(profileId, playlistId, remoteId)
        upsertPref(current.copy(isHidden = hidden))
    }

    @Transaction
    suspend fun markWatched(profileId: Long, playlistId: Long, remoteId: String, now: Long) {
        val current = pref(profileId, playlistId, remoteId) ?: ChannelPrefEntity(profileId, playlistId, remoteId)
        upsertPref(current.copy(lastWatchedAt = now))
    }

    /** Takes one channel off the profile's recent list (the channel itself stays). */
    @Query("UPDATE channel_pref SET lastWatchedAt = NULL WHERE profileId = :profileId AND playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun forgetWatched(profileId: Long, playlistId: Long, remoteId: String)

    /** Empties the profile's recent channels. */
    @Query("UPDATE channel_pref SET lastWatchedAt = NULL WHERE profileId = :profileId")
    suspend fun forgetAllWatched(profileId: Long)

    @Query("UPDATE channel_pref SET favoriteOrder = :order WHERE profileId = :profileId AND playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun setFavoriteOrder(profileId: Long, playlistId: Long, remoteId: String, order: Long)
}

@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_source ORDER BY id")
    fun observeSources(): Flow<List<EpgSourceEntity>>

    @Query("SELECT * FROM epg_source WHERE enabled = 1 ORDER BY id")
    suspend fun enabledSources(): List<EpgSourceEntity>

    /** Where each enabled source's active guide ends; a source without programmes is missing. */
    @Query("SELECT p.sourceId AS sourceId, MAX(p.stopMillis) AS endMillis FROM programme p JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration WHERE s.enabled = 1 GROUP BY p.sourceId")
    suspend fun guideEnds(): List<SourceEnd>

    @Upsert
    suspend fun keepPanelListing(listing: PanelListingEntity)

    @Query("SELECT * FROM panel_listing WHERE playlistId = :playlistId AND kind = :kind AND remoteId IN (:remoteIds)")
    suspend fun panelListings(playlistId: Long, kind: String, remoteIds: List<String>): List<PanelListingEntity>

    /** Drops kept panel answers older than [before], and all but the [keep] newest. */
    @Query("DELETE FROM panel_listing WHERE fetchedAt < :before OR fetchedAt < (SELECT fetchedAt FROM panel_listing ORDER BY fetchedAt DESC LIMIT 1 OFFSET :keep)")
    suspend fun prunePanelListings(before: Long, keep: Int)

    /** Programmes in each source's active guide (what the guide screen can show). */
    @Query("SELECT p.sourceId AS sourceId, COUNT(*) AS n FROM programme p JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration GROUP BY p.sourceId")
    suspend fun programmeCounts(): List<SourceCount>

    /** Channels of each playlist linked to a guide channel that is used (exact, automatic or confirmed). */
    @Query("SELECT playlistId AS sourceId, COUNT(*) AS n FROM epg_mapping WHERE status IN ('EXACT', 'AUTO', 'CONFIRMED', 'MANUAL') GROUP BY playlistId")
    suspend fun matchedChannelCounts(): List<SourceCount>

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

    @Query("UPDATE epg_source SET lastError = :error, lastFailedAt = :at WHERE id = :id")
    suspend fun setSourceError(id: Long, error: String?, at: Long)

    /** The server said the guide has not changed (HTTP 304): the stored one is current as of [at]. */
    @Query("UPDATE epg_source SET lastRefreshedAt = :at, lastError = NULL WHERE id = :id")
    suspend fun markSourceFresh(id: Long, at: Long)

    @Query("UPDATE epg_source SET enabled = :enabled WHERE id = :id")
    suspend fun setSourceEnabled(id: Long, enabled: Boolean)

    @Query("SELECT * FROM epg_source ORDER BY id")
    suspend fun allSources(): List<EpgSourceEntity>

    /**
     * Guides often declare a channel more than once (merged feeds, the same `<channel>` repeated after its
     * programmes). The first declaration is kept; a repeat must never abort the whole refresh.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertChannels(channels: List<EpgChannelEntity>)

    @Insert
    suspend fun insertProgrammes(programmes: List<ProgrammeEntity>)

    /**
     * Makes a fully written guide download the active one and drops the older rows. Programmes of the previous download
     * that had ended by [now] and that the new file no longer covers (they end before its first programme for the same
     * channel) are kept, moved into the new download: most guides list only from today on, and without this every
     * refresh would empty the catch-up days. The age prune ([pruneEndedBefore]) removes them in time.
     */
    @Transaction
    suspend fun activateGeneration(sourceId: Long, generation: Long, refreshedAt: Long, now: Long = refreshedAt) {
        val previous = activeGenerationOf(sourceId)
        if (previous != null && previous != generation) {
            val firstStart = firstStarts(sourceId, generation).associate { it.channelId to it.firstStart }
            channelsWithEnded(sourceId, previous, now).forEach { ch ->
                keepEnded(sourceId, previous, generation, ch, minOf(now, firstStart[ch] ?: now))
            }
        }
        setActiveGeneration(sourceId, generation, refreshedAt)
        deleteProgrammesExcept(sourceId, generation)
        deleteChannelsExcept(sourceId, generation)
    }

    @Query("SELECT activeGeneration FROM epg_source WHERE id = :sourceId")
    suspend fun activeGenerationOf(sourceId: Long): Long?

    @Query("SELECT channelId, MIN(startMillis) AS firstStart FROM programme WHERE sourceId = :sourceId AND generation = :generation GROUP BY channelId")
    suspend fun firstStarts(sourceId: Long, generation: Long): List<ChannelFirstStart>

    @Query("SELECT DISTINCT channelId FROM programme WHERE sourceId = :sourceId AND generation = :generation AND stopMillis <= :now")
    suspend fun channelsWithEnded(sourceId: Long, generation: Long, now: Long): List<String>

    @Query("UPDATE programme SET generation = :to WHERE sourceId = :sourceId AND generation = :from AND channelId = :channelId AND stopMillis <= :cut")
    suspend fun keepEnded(sourceId: Long, from: Long, to: Long, channelId: String, cut: Long): Int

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

    /** Guide channel picker for manual assignment. */
    @Query(
        """SELECT e.sourceId, e.xmltvId, e.displayNames, e.iconUrl FROM epg_channel e
           JOIN epg_source s ON s.id = e.sourceId
           WHERE s.enabled = 1 AND e.generation = s.activeGeneration
             AND (e.displayNames LIKE '%' || :query || '%' OR e.xmltvId LIKE '%' || :query || '%')
           ORDER BY e.displayNames LIMIT :limit""",
    )
    suspend fun searchChannels(query: String, limit: Int): List<EpgChannelRow>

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

    /** Every guide programme overlapping [from, to), with the playlist channel it is linked to. */
    @Query(
        """SELECT m.playlistId, m.remoteId, p.title, p.subTitle, p.description, p.categories, p.startMillis, p.stopMillis
           FROM programme p
           JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId AND m.status IN $ACTIVE_STATUSES
           WHERE p.stopMillis > :from AND p.startMillis < :to""",
    )
    suspend fun programmesAround(from: Long, to: Long): List<ProgrammeAroundRow>

    /** Future programmes whose title or episode title matches, for recording rules (LIKE is a coarse pre-filter; exact matching happens in code). */
    @Query(
        """SELECT m.playlistId, m.remoteId, p.title, p.subTitle, p.description, p.categories, p.startMillis, p.stopMillis
           FROM programme p
           JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId AND m.status IN $ACTIVE_STATUSES
           WHERE m.playlistId = :playlistId AND p.startMillis > :after
             AND (p.title LIKE '%' || :titleFragment || '%' OR p.subTitle LIKE '%' || :titleFragment || '%')""",
    )
    suspend fun upcomingByTitle(playlistId: Long, titleFragment: String, after: Long): List<ProgrammeAroundRow>

    @Query(
        """SELECT p.episode, p.isNew FROM programme p JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId
           WHERE m.playlistId = :playlistId AND m.remoteId = :remoteId AND p.startMillis = :start LIMIT 1""",
    )
    suspend fun programmeTag(playlistId: Long, remoteId: String, start: Long): ProgrammeTagRow?

    @Query("SELECT c.name FROM channel c WHERE c.playlistId = :playlistId AND c.remoteId = :remoteId AND $ACTIVE_CHANNEL LIMIT 1")
    suspend fun channelName(playlistId: Long, remoteId: String): String?

    /** Programmes overlapping [from, to) for a set of channels (≤ 900 ids per call: SQLite variable limit). */
    @Query(
        """SELECT m.remoteId AS remoteId, p.channelId, p.startMillis, p.stopMillis, p.title, p.subTitle, p.description,
                  p.categories, p.episode, p.iconUrl, p.isLive, p.isNew
           FROM epg_mapping m
           JOIN programme p ON p.sourceId = m.sourceId AND p.channelId = m.xmltvId
           JOIN epg_source s ON s.id = p.sourceId AND s.enabled = 1
           WHERE m.playlistId = :playlistId AND m.remoteId IN (:remoteIds) AND m.status IN $ACTIVE_STATUSES
             AND p.generation = s.activeGeneration AND p.stopMillis > :from AND p.startMillis < :to
           ORDER BY m.remoteId, p.startMillis""",
    )
    suspend fun guideWindow(playlistId: Long, remoteIds: List<String>, from: Long, to: Long): List<GuideProgrammeRow>

    @Query(
        """SELECT c.id AS channelDbId, c.name AS channelName, c.number AS channelNumber, c.logoUrl, c.playlistId, c.remoteId,
                  p.title, p.subTitle, p.startMillis, p.stopMillis
           FROM programme p
           JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId AND m.status IN $ACTIVE_STATUSES
           JOIN channel c ON c.playlistId = m.playlistId AND c.remoteId = m.remoteId
                AND c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)
           LEFT JOIN channel_pref cp ON cp.profileId = :profileId AND cp.playlistId = c.playlistId AND cp.remoteId = c.remoteId
           WHERE p.stopMillis > :now AND p.title LIKE '%' || :query || '%' AND COALESCE(cp.isHidden, 0) = 0
           ORDER BY p.startMillis LIMIT :limit""",
    )
    suspend fun searchProgrammes(query: String, now: Long, limit: Int, profileId: Long): List<ProgrammeSearchRow>

    /**
     * Programmes already shown whose channel keeps an archive reaching back to their start (its catch-up days),
     * newest first: what can still be watched from catch-up.
     */
    @Query(
        """SELECT c.id AS channelDbId, c.name AS channelName, c.number AS channelNumber, c.logoUrl, c.playlistId, c.remoteId,
                  p.title, p.subTitle, p.startMillis, p.stopMillis
           FROM programme p
           JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId AND m.status IN $ACTIVE_STATUSES
           JOIN channel c ON c.playlistId = m.playlistId AND c.remoteId = m.remoteId
                AND c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)
           LEFT JOIN channel_pref cp ON cp.profileId = :profileId AND cp.playlistId = c.playlistId AND cp.remoteId = c.remoteId
           WHERE p.stopMillis <= :now AND COALESCE(c.catchupDays, 0) > 0 AND p.startMillis >= :now - c.catchupDays * 86400000
             AND p.title LIKE '%' || :query || '%' AND COALESCE(cp.isHidden, 0) = 0
           ORDER BY p.startMillis DESC LIMIT :limit""",
    )
    suspend fun searchCatchupProgrammes(query: String, now: Long, limit: Int, profileId: Long): List<ProgrammeSearchRow>

    /** Programmes whose description (not title) matches: asked only when titles did not fill the list. */
    @Query(
        """SELECT c.id AS channelDbId, c.name AS channelName, c.number AS channelNumber, c.logoUrl, c.playlistId, c.remoteId,
                  p.title, p.subTitle, p.startMillis, p.stopMillis
           FROM programme p
           JOIN epg_source s ON s.id = p.sourceId AND p.generation = s.activeGeneration
           JOIN epg_mapping m ON m.sourceId = p.sourceId AND m.xmltvId = p.channelId AND m.status IN $ACTIVE_STATUSES
           JOIN channel c ON c.playlistId = m.playlistId AND c.remoteId = m.remoteId
                AND c.generation = (SELECT activeGeneration FROM playlist WHERE id = c.playlistId)
           LEFT JOIN channel_pref cp ON cp.profileId = :profileId AND cp.playlistId = c.playlistId AND cp.remoteId = c.remoteId
           WHERE p.stopMillis > :now AND p.title NOT LIKE '%' || :query || '%' AND p.description LIKE '%' || :query || '%'
             AND COALESCE(cp.isHidden, 0) = 0
           ORDER BY p.startMillis LIMIT :limit""",
    )
    suspend fun searchProgrammeDescriptions(query: String, now: Long, limit: Int, profileId: Long): List<ProgrammeSearchRow>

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

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profile ORDER BY id")
    fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profile ORDER BY id")
    suspend fun getAll(): List<ProfileEntity>

    @Query("SELECT * FROM profile WHERE id = :id")
    suspend fun get(id: Long): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(profile: ProfileEntity): Long

    @Query("UPDATE profile SET name = :name, colorIndex = :colorIndex WHERE id = :id")
    suspend fun update(id: Long, name: String, colorIndex: Int)

    @Query("UPDATE profile SET pinHash = :hash, pinSalt = :salt WHERE id = :id")
    suspend fun setPin(id: Long, hash: String?, salt: String?)

    @Query("UPDATE profile SET liveTvOff = :off WHERE id = :id")
    suspend fun setLiveTvOff(id: Long, off: Boolean)

    @Query("DELETE FROM profile WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ReminderDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(reminder: ReminderEntity): Long

    @Query("DELETE FROM reminder WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM reminder WHERE id = :id")
    suspend fun get(id: Long): ReminderEntity?

    @Query("SELECT * FROM reminder WHERE profileId = :profileId AND playlistId = :playlistId AND remoteId = :remoteId AND startMillis = :startMillis")
    suspend fun find(profileId: Long, playlistId: Long, remoteId: String, startMillis: Long): ReminderEntity?

    @Query("SELECT * FROM reminder WHERE profileId = :profileId AND stopMillis > :now ORDER BY startMillis")
    fun observeUpcoming(profileId: Long, now: Long): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminder WHERE stopMillis > :now ORDER BY startMillis")
    suspend fun allUpcoming(now: Long): List<ReminderEntity>

    @Query("DELETE FROM reminder WHERE stopMillis <= :now")
    suspend fun pruneEnded(now: Long): Int
}

@Dao
interface StreamHealthDao {
    @Query("SELECT * FROM stream_health WHERE playlistId = :playlistId AND remoteId = :remoteId")
    suspend fun get(playlistId: Long, remoteId: String): StreamHealthEntity?

    @Upsert
    suspend fun upsert(entity: StreamHealthEntity)

    @Transaction
    suspend fun recordProbe(playlistId: Long, remoteId: String, at: Long, reachable: Boolean, latencyMs: Int?, httpCode: Int?, error: String?) {
        val current = get(playlistId, remoteId) ?: StreamHealthEntity(playlistId, remoteId)
        upsert(current.copy(checkedAt = at, reachable = reachable, latencyMs = latencyMs, httpCode = httpCode, error = error))
    }

    @Transaction
    suspend fun recordPlayback(playlistId: Long, remoteId: String, at: Long, video: String?, startupMs: Int?) {
        val current = get(playlistId, remoteId) ?: StreamHealthEntity(playlistId, remoteId)
        // Real playback proves the stream works: an earlier failed check no longer marks it offline.
        upsert(current.copy(lastVideo = video ?: current.lastVideo, lastStartupMs = startupMs ?: current.lastStartupMs, lastPlayedAt = at,
            reachable = if (current.reachable == false) true else current.reachable, error = if (current.reachable == false) null else current.error))
    }
}

/** A count per id (source or playlist), for guide status lines. */
data class SourceCount(val sourceId: Long, val n: Int)

data class SourceEnd(val sourceId: Long, val endMillis: Long)

/** A group with its channel count and how many the profile hid. */
data class GroupCount(val id: Long, val name: String, val total: Int, val hidden: Int)

@Dao
interface WeTrakrDao {
    @Insert
    suspend fun insert(event: WeTrakrScrobbleEntity): Long

    /** Oldest first: events are sent in the order they happened. */
    @Query("SELECT * FROM wetrakr_scrobble ORDER BY id LIMIT :limit")
    suspend fun oldest(limit: Int): List<WeTrakrScrobbleEntity>

    @Query("DELETE FROM wetrakr_scrobble WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM wetrakr_scrobble WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<Long>)

    @Query("UPDATE wetrakr_scrobble SET attempts = attempts + 1 WHERE id = :id")
    suspend fun bumpAttempts(id: Long)

    @Query("SELECT COUNT(*) FROM wetrakr_scrobble")
    fun observeCount(): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT COUNT(*) FROM wetrakr_scrobble")
    suspend fun count(): Int

    /** Drops events older than [before] and, beyond [keep], the oldest ones. */
    @Query("DELETE FROM wetrakr_scrobble WHERE createdAt < :before OR id NOT IN (SELECT id FROM wetrakr_scrobble ORDER BY id DESC LIMIT :keep)")
    suspend fun trim(before: Long, keep: Int)

    @Query("DELETE FROM wetrakr_scrobble")
    suspend fun clear()
}

/** One playlist's counts for Provider Health. */
data class PlaylistHealthRow(val channels: Int, val withGuide: Int, val catchup: Int, val dead: Int, val catchupSample: String?)

/** The first programme start of each channel in one guide download. */
data class ChannelFirstStart(val channelId: String, val firstStart: Long)

/** How many channels a generation has, and how many different numbers they use. */
data class NumberCounts(val total: Int, val distinctNumbers: Int)
