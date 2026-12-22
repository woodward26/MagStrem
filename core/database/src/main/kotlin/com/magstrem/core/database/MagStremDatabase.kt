package com.magstrem.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

const val DEFAULT_PROFILE_ID = 1L

@Database(
    entities = [
        PlaylistEntity::class, CategoryEntity::class, ChannelEntity::class, ChannelPrefEntity::class,
        EpgSourceEntity::class, EpgChannelEntity::class, ProgrammeEntity::class, EpgMappingEntity::class,
        ProfileEntity::class, ReminderEntity::class, StreamHealthEntity::class,
        MediaSourceEntity::class, WatchProgressEntity::class, MetadataCacheEntity::class,
        FavoriteTeamEntity::class, MatchReminderEntity::class, SportsCacheEntity::class,
        RecordingEntity::class, SeriesRuleEntity::class,
        WatchEventEntity::class,
        WeTrakrScrobbleEntity::class,
        CatalogPageEntity::class,
        SportsChannelOverrideEntity::class,
        CustomChannelEntity::class,
        FollowedPersonEntity::class,
        SavedTitleEntity::class,
        PanelListingEntity::class,
    ],
    version = 18,
    exportSchema = true,
)
abstract class MagStremDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun epgDao(): EpgDao
    abstract fun profileDao(): ProfileDao
    abstract fun reminderDao(): ReminderDao
    abstract fun streamHealthDao(): StreamHealthDao
    abstract fun mediaSourceDao(): MediaSourceDao
    abstract fun watchProgressDao(): WatchProgressDao
    abstract fun metadataCacheDao(): MetadataCacheDao
    abstract fun sportsDao(): SportsDao
    abstract fun recordingDao(): RecordingDao
    abstract fun customChannelDao(): CustomChannelDao
    abstract fun followedPersonDao(): FollowedPersonDao
    abstract fun savedTitleDao(): SavedTitleDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun weTrakrDao(): WeTrakrDao
    abstract fun catalogPageDao(): CatalogPageDao

    companion object {
        /** Fresh installs get the default profile; upgrades get it from [MIGRATION_1_2]. */
        val SEED_DEFAULT_PROFILE = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("INSERT OR IGNORE INTO profile (id, name, colorIndex, createdAt) VALUES ($DEFAULT_PROFILE_ID, 'Main', 0, 0)")
            }
        }

        fun build(context: Context): MagStremDatabase =
            Room.databaseBuilder(context, MagStremDatabase::class.java, "magstrem.db")
                // WAL lets the UI read the guide while a refresh writes in the background.
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
                .addCallback(SEED_DEFAULT_PROFILE)
                .build()
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): MagStremDatabase = MagStremDatabase.build(context)

    @Provides fun playlistDao(db: MagStremDatabase) = db.playlistDao()
    @Provides fun channelDao(db: MagStremDatabase) = db.channelDao()
    @Provides fun epgDao(db: MagStremDatabase) = db.epgDao()
    @Provides fun profileDao(db: MagStremDatabase) = db.profileDao()
    @Provides fun reminderDao(db: MagStremDatabase) = db.reminderDao()
    @Provides fun streamHealthDao(db: MagStremDatabase) = db.streamHealthDao()
    @Provides fun mediaSourceDao(db: MagStremDatabase) = db.mediaSourceDao()
    @Provides fun watchProgressDao(db: MagStremDatabase) = db.watchProgressDao()
    @Provides fun metadataCacheDao(db: MagStremDatabase) = db.metadataCacheDao()
    @Provides fun catalogPageDao(db: MagStremDatabase) = db.catalogPageDao()
    @Provides fun sportsDao(db: MagStremDatabase) = db.sportsDao()
    @Provides fun recordingDao(db: MagStremDatabase) = db.recordingDao()
    @Provides fun customChannelDao(db: MagStremDatabase) = db.customChannelDao()
    @Provides fun followedPersonDao(db: MagStremDatabase) = db.followedPersonDao()
    @Provides fun savedTitleDao(db: MagStremDatabase) = db.savedTitleDao()
    @Provides fun watchHistoryDao(db: MagStremDatabase) = db.watchHistoryDao()
    @Provides fun weTrakrDao(db: MagStremDatabase) = db.weTrakrDao()
}
