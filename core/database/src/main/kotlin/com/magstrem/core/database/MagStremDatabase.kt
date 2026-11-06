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
    ],
    version = 2,
    exportSchema = true,
)
abstract class MagStremDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun epgDao(): EpgDao
    abstract fun profileDao(): ProfileDao
    abstract fun reminderDao(): ReminderDao
    abstract fun streamHealthDao(): StreamHealthDao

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
                .addMigrations(MIGRATION_1_2)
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
}
