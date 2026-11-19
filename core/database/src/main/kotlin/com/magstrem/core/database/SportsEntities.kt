package com.magstrem.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "favorite_team",
    primaryKeys = ["profileId", "provider", "teamId"],
    foreignKeys = [ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
)
data class FavoriteTeamEntity(
    val profileId: Long,
    val provider: String,
    val teamId: String,
    val name: String,
    val badgeUrl: String?,
    val addedAt: Long,
)

@Entity(
    tableName = "match_reminder",
    foreignKeys = [ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profileId", "fixtureId", unique = true), Index("startMillis")],
)
data class MatchReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val fixtureId: String,
    val title: String,
    val league: String,
    val startMillis: Long,
    val createdAt: Long,
)

/** Provider responses cached with fetch time (schedules, tables, team lookups). */
@Entity(tableName = "sports_cache")
data class SportsCacheEntity(@PrimaryKey val cacheKey: String, val json: String, val fetchedAt: Long)

/**
 * The viewer's correction of where a team's (or a whole league's) games are shown: "Fix channel" in the Sports Hub.
 * [teamName] empty means every game of [league]. [channelKey] is "playlistId:remoteId", which survives playlist
 * refreshes (channel row ids do not). Read before the matcher's guesses, which it overrides.
 */
@Entity(
    tableName = "sports_channel_override",
    indices = [Index(value = ["profileId", "league", "teamName"], unique = true)],
    foreignKeys = [ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
)
data class SportsChannelOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val league: String,
    val teamName: String,
    val channelKey: String,
    val createdAt: Long,
)

@Dao
interface SportsDao {
    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertOverride(o: SportsChannelOverrideEntity): Long

    /** The team's override for [league] and, failing that, the league-wide one (empty team name). Team first. */
    @Query("SELECT * FROM sports_channel_override WHERE profileId = :profileId AND league = :league AND (teamName IN (:teams) OR teamName = '') ORDER BY CASE WHEN teamName = '' THEN 1 ELSE 0 END, createdAt DESC")
    suspend fun overridesFor(profileId: Long, league: String, teams: List<String>): List<SportsChannelOverrideEntity>

    @Query("SELECT * FROM sports_channel_override WHERE profileId = :profileId")
    suspend fun overrides(profileId: Long): List<SportsChannelOverrideEntity>

    @Query("DELETE FROM sports_channel_override WHERE profileId = :profileId AND league = :league AND teamName = :teamName")
    suspend fun deleteOverride(profileId: Long, league: String, teamName: String)

    @Query("SELECT * FROM favorite_team WHERE profileId = :profileId ORDER BY name")
    fun observeFavorites(profileId: Long): Flow<List<FavoriteTeamEntity>>

    @Query("SELECT * FROM favorite_team WHERE profileId = :profileId")
    suspend fun favorites(profileId: Long): List<FavoriteTeamEntity>

    @Upsert
    suspend fun addFavorite(team: FavoriteTeamEntity)

    @Query("DELETE FROM favorite_team WHERE profileId = :profileId AND provider = :provider AND teamId = :teamId")
    suspend fun removeFavorite(profileId: Long, provider: String, teamId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addReminder(r: MatchReminderEntity): Long

    @Query("SELECT * FROM match_reminder WHERE profileId = :profileId AND fixtureId = :fixtureId")
    suspend fun reminder(profileId: Long, fixtureId: String): MatchReminderEntity?

    @Query("SELECT * FROM match_reminder WHERE id = :id")
    suspend fun reminderById(id: Long): MatchReminderEntity?

    @Query("DELETE FROM match_reminder WHERE id = :id")
    suspend fun deleteReminder(id: Long)

    @Query("SELECT * FROM match_reminder WHERE profileId = :profileId AND startMillis > :after ORDER BY startMillis")
    fun observeReminders(profileId: Long, after: Long): Flow<List<MatchReminderEntity>>

    @Query("SELECT * FROM sports_cache WHERE cacheKey = :key")
    suspend fun cached(key: String): SportsCacheEntity?

    @Upsert
    suspend fun putCache(e: SportsCacheEntity)

    @Query("DELETE FROM sports_cache WHERE fetchedAt < :before")
    suspend fun pruneCache(before: Long): Int
}

/** Programme text around a time window, used to find where a fixture is broadcast. */
data class ProgrammeAroundRow(
    val playlistId: Long,
    val remoteId: String,
    val title: String,
    val subTitle: String?,
    val description: String?,
    val categories: String?,
    val startMillis: Long,
    val stopMillis: Long,
)

data class ProgrammeTagRow(val episode: String?, val isNew: Boolean)
