package com.magstrem.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 → v2: profiles. Existing favourites/history move to the default profile (id 1); adds the
 * reminder and stream_health tables. SQL mirrors schemas/…/2.json exactly (verified by MigrationTest).
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `profile` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorIndex` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
        db.execSQL("INSERT OR IGNORE INTO profile (id, name, colorIndex, createdAt) VALUES ($DEFAULT_PROFILE_ID, 'Main', 0, 0)")

        db.execSQL(SQL_CREATE_CHANNEL_PREF_V2.replace("`channel_pref`", "`channel_pref_new`"))
        db.execSQL(
            "INSERT INTO channel_pref_new (profileId, playlistId, remoteId, isFavorite, isHidden, favoriteOrder, lastWatchedAt) " +
                "SELECT $DEFAULT_PROFILE_ID, playlistId, remoteId, isFavorite, isHidden, favoriteOrder, lastWatchedAt FROM channel_pref",
        )
        db.execSQL("DROP TABLE channel_pref")
        db.execSQL("ALTER TABLE channel_pref_new RENAME TO channel_pref")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_pref_lastWatchedAt` ON `channel_pref` (`lastWatchedAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_pref_isFavorite` ON `channel_pref` (`isFavorite`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_pref_playlistId` ON `channel_pref` (`playlistId`)")

        db.execSQL(SQL_CREATE_REMINDER_V2)
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reminder_profileId_playlistId_remoteId_startMillis` ON `reminder` (`profileId`, `playlistId`, `remoteId`, `startMillis`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminder_playlistId` ON `reminder` (`playlistId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminder_startMillis` ON `reminder` (`startMillis`)")

        db.execSQL(SQL_CREATE_STREAM_HEALTH_V2)
    }
}

// Exact createSql from the exported v2 schema (schemas/.../2.json).
internal const val SQL_CREATE_CHANNEL_PREF_V2 = "CREATE TABLE IF NOT EXISTS `channel_pref` (`profileId` INTEGER NOT NULL, `playlistId` INTEGER NOT NULL, `remoteId` TEXT NOT NULL, `isFavorite` INTEGER NOT NULL, `isHidden` INTEGER NOT NULL, `favoriteOrder` INTEGER NOT NULL, `lastWatchedAt` INTEGER, PRIMARY KEY(`profileId`, `playlistId`, `remoteId`), FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
internal const val SQL_CREATE_REMINDER_V2 = "CREATE TABLE IF NOT EXISTS `reminder` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, `playlistId` INTEGER NOT NULL, `remoteId` TEXT NOT NULL, `channelName` TEXT NOT NULL, `title` TEXT NOT NULL, `startMillis` INTEGER NOT NULL, `stopMillis` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
internal const val SQL_CREATE_STREAM_HEALTH_V2 = "CREATE TABLE IF NOT EXISTS `stream_health` (`playlistId` INTEGER NOT NULL, `remoteId` TEXT NOT NULL, `checkedAt` INTEGER, `reachable` INTEGER, `latencyMs` INTEGER, `httpCode` INTEGER, `error` TEXT, `lastVideo` TEXT, `lastStartupMs` INTEGER, `lastPlayedAt` INTEGER, PRIMARY KEY(`playlistId`, `remoteId`), FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
