package com.magstrem.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        PlaylistEntity::class, CategoryEntity::class, ChannelEntity::class, ChannelPrefEntity::class,
        EpgSourceEntity::class, EpgChannelEntity::class, ProgrammeEntity::class, EpgMappingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class MagStremDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun epgDao(): EpgDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): MagStremDatabase =
        Room.databaseBuilder(context, MagStremDatabase::class.java, "magstrem.db")
            // WAL lets the UI read the guide while a refresh writes in the background.
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides fun playlistDao(db: MagStremDatabase) = db.playlistDao()
    @Provides fun channelDao(db: MagStremDatabase) = db.channelDao()
    @Provides fun epgDao(db: MagStremDatabase) = db.epgDao()
}
