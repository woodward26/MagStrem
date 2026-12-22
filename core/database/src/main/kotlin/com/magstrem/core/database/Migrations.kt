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

/** v2 → v3: media center (sources, per-profile watch progress, metadata cache). Additive only. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        V3_STATEMENTS.forEach(db::execSQL)
    }
}

// Exact createSql (tables then indices) from the exported v3 schema.
internal val V3_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `media_source` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `name` TEXT NOT NULL, `baseUrl` TEXT, `userId` TEXT, `playlistId` INTEGER, `createdAt` INTEGER NOT NULL, `lastError` TEXT)",
    "CREATE TABLE IF NOT EXISTS `watch_progress` (`profileId` INTEGER NOT NULL, `sourceId` INTEGER NOT NULL, `itemId` TEXT NOT NULL, `type` TEXT NOT NULL, `title` TEXT NOT NULL, `seriesTitle` TEXT, `seasonNumber` INTEGER, `episodeNumber` INTEGER, `posterUrl` TEXT, `backdropUrl` TEXT, `positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `syncedAt` INTEGER, PRIMARY KEY(`profileId`, `sourceId`, `itemId`), FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`sourceId`) REFERENCES `media_source`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_watch_progress_sourceId` ON `watch_progress` (`sourceId`)",
    "CREATE INDEX IF NOT EXISTS `index_watch_progress_profileId_updatedAt` ON `watch_progress` (`profileId`, `updatedAt`)",
    "CREATE TABLE IF NOT EXISTS `metadata_cache` (`cacheKey` TEXT NOT NULL, `json` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))",
)

/** v3 → v4: sports (favourite teams, match reminders, provider cache). Additive only. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        V4_STATEMENTS.forEach(db::execSQL)
    }
}

// Exact createSql (tables then indices) from the exported v4 schema.
internal val V4_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `favorite_team` (`profileId` INTEGER NOT NULL, `provider` TEXT NOT NULL, `teamId` TEXT NOT NULL, `name` TEXT NOT NULL, `badgeUrl` TEXT, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `provider`, `teamId`), FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE IF NOT EXISTS `match_reminder` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, `fixtureId` TEXT NOT NULL, `title` TEXT NOT NULL, `league` TEXT NOT NULL, `startMillis` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_match_reminder_profileId_fixtureId` ON `match_reminder` (`profileId`, `fixtureId`)",
    "CREATE INDEX IF NOT EXISTS `index_match_reminder_startMillis` ON `match_reminder` (`startMillis`)",
    "CREATE TABLE IF NOT EXISTS `sports_cache` (`cacheKey` TEXT NOT NULL, `json` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))",
)

/** v4 → v5: DVR (recordings, series rules). Additive only. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        V5_STATEMENTS.forEach(db::execSQL)
    }
}

// Exact createSql (tables then indices) from the exported v5 schema.
internal val V5_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `recording` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `channelRemoteId` TEXT NOT NULL, `channelName` TEXT NOT NULL, `title` TEXT NOT NULL, `episode` TEXT, `description` TEXT, `startMillis` INTEGER NOT NULL, `stopMillis` INTEGER NOT NULL, `prePaddingMs` INTEGER NOT NULL, `postPaddingMs` INTEGER NOT NULL, `state` TEXT NOT NULL, `filePath` TEXT, `storageId` TEXT NOT NULL, `bytes` INTEGER NOT NULL, `recordedMs` INTEGER NOT NULL, `error` TEXT, `seriesRuleId` INTEGER, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_recording_playlistId` ON `recording` (`playlistId`)",
    "CREATE INDEX IF NOT EXISTS `index_recording_state_startMillis` ON `recording` (`state`, `startMillis`)",
    "CREATE INDEX IF NOT EXISTS `index_recording_seriesRuleId` ON `recording` (`seriesRuleId`)",
    "CREATE TABLE IF NOT EXISTS `series_rule` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `title` TEXT NOT NULL, `channelRemoteId` TEXT, `newOnly` INTEGER NOT NULL, `prePaddingMs` INTEGER NOT NULL, `postPaddingMs` INTEGER NOT NULL, `storageId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_series_rule_playlistId` ON `series_rule` (`playlistId`)",
)

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        V6_STATEMENTS.forEach(db::execSQL)
    }
}

// Exact createSql (table then indices) from the exported v6 schema.
internal val V6_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `watch_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `itemKey` TEXT NOT NULL, `title` TEXT NOT NULL, `categories` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_watch_event_profileId_startedAt` ON `watch_event` (`profileId`, `startedAt`)",
    "CREATE INDEX IF NOT EXISTS `index_watch_event_profileId_kind_itemKey` ON `watch_event` (`profileId`, `kind`, `itemKey`)",
)

/** v7: DRM declared by the playlist (#KODIPROP licence type/key) per channel. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `channel` ADD COLUMN `drmJson` TEXT")
    }
}

/** v8: profile lock (PIN hash and salt) and Live TV off per profile. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `profile` ADD COLUMN `pinHash` TEXT")
        db.execSQL("ALTER TABLE `profile` ADD COLUMN `pinSalt` TEXT")
        db.execSQL("ALTER TABLE `profile` ADD COLUMN `liveTvOff` INTEGER NOT NULL DEFAULT 0")
    }
}

/** v9: each M3U channel keeps its catch-up rule (type and address template), for playing past programmes. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `channel` ADD COLUMN `catchupType` TEXT")
        db.execSQL("ALTER TABLE `channel` ADD COLUMN `catchupSource` TEXT")
    }
}

/** 0.29: the WeTrakr scrobble queue (events wait here while offline, signed out or without an app key). */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wetrakr_scrobble` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `action` TEXT NOT NULL, " +
                "`media` TEXT NOT NULL, `progress` REAL NOT NULL, `createdAt` INTEGER NOT NULL, `attempts` INTEGER NOT NULL)",
        )
    }
}

/** v11: add-on catalog pages kept between restarts (titles only). */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `catalog_page` (`sourceId` INTEGER NOT NULL, `libraryId` TEXT NOT NULL, `offset` INTEGER NOT NULL, " +
                "`json` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`sourceId`, `libraryId`, `offset`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_page_fetchedAt` ON `catalog_page` (`fetchedAt`)")
    }
}

/** v12: the viewer's "Fix channel" corrections for sports games (per team or per league). */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sports_channel_override` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, " +
                "`league` TEXT NOT NULL, `teamName` TEXT NOT NULL, `channelKey` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sports_channel_override_profileId_league_teamName` ON `sports_channel_override` (`profileId`, `league`, `teamName`)")
    }
}

/** v13: how a recording gets its bytes (its own connection, or a tap on the live player's connection). */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recording` ADD COLUMN `mode` TEXT NOT NULL DEFAULT 'CONNECTION'")
    }
}

/** v14: the viewer's own channels made from their library (Custom TV). */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `custom_channel` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `value` TEXT NOT NULL, `sourceId` INTEGER, `label` TEXT, `epochMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
        )
    }
}

/** v15: people the viewer follows (local list). */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `followed_person` (`personId` INTEGER NOT NULL, `name` TEXT NOT NULL, `profileUrl` TEXT, `followedAt` INTEGER NOT NULL, PRIMARY KEY(`personId`))")
    }
}

/** v16: My list, the films and shows a profile saved for later. */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_title` (`profileId` INTEGER NOT NULL, `sourceId` INTEGER NOT NULL, `itemId` TEXT NOT NULL, " +
                "`type` TEXT NOT NULL, `title` TEXT NOT NULL, `year` INTEGER, `posterUrl` TEXT, `backdropUrl` TEXT, `savedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`profileId`, `sourceId`, `itemId`), " +
                "FOREIGN KEY(`profileId`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`sourceId`) REFERENCES `media_source`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_saved_title_sourceId` ON `saved_title` (`sourceId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_saved_title_profileId_savedAt` ON `saved_title` (`profileId`, `savedAt`)")
    }
}

/** v17: recording rules by a word in the title, next to the series rules. */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `series_rule` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'TITLE'")
    }
}

/** v18: what a panel answered about channels' programmes is kept over a restart; a guide's last failure has a time. */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `epg_source` ADD COLUMN `lastFailedAt` INTEGER")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `panel_listing` (`playlistId` INTEGER NOT NULL, `remoteId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`fetchedAt` INTEGER NOT NULL, `entries` TEXT NOT NULL, PRIMARY KEY(`playlistId`, `remoteId`, `kind`), " +
                "FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_panel_listing_fetchedAt` ON `panel_listing` (`fetchedAt`)")
    }
}
