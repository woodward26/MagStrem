package com.magstrem.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MagStremDatabase::class.java)

    @Test fun `v1 to v2 moves prefs to the default profile and validates schema`() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (7, 'P', 'M3U_URL', 24, 1, 0)")
            db.execSQL("INSERT INTO channel_pref (playlistId, remoteId, isFavorite, isHidden, favoriteOrder, lastWatchedAt) VALUES (7, 'a', 1, 0, 5, 99)")
            db.execSQL("INSERT INTO channel_pref (playlistId, remoteId, isFavorite, isHidden, favoriteOrder, lastWatchedAt) VALUES (7, 'b', 0, 1, 0, NULL)")
        }
        // validateDroppedTables + schema comparison against schemas/2.json happen inside runMigrationsAndValidate.
        helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2).use { db ->
            db.query("SELECT profileId, remoteId, isFavorite, isHidden, favoriteOrder, lastWatchedAt FROM channel_pref ORDER BY remoteId").use { c ->
                assertThat(c.count).isEqualTo(2)
                c.moveToFirst()
                assertThat(c.getLong(0)).isEqualTo(DEFAULT_PROFILE_ID)
                assertThat(c.getString(1)).isEqualTo("a")
                assertThat(c.getInt(2)).isEqualTo(1)
                assertThat(c.getLong(5)).isEqualTo(99)
                c.moveToNext()
                assertThat(c.getInt(3)).isEqualTo(1)
            }
            db.query("SELECT name FROM profile WHERE id = $DEFAULT_PROFILE_ID").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("Main")
            }
        }
    }

    @Test fun `v2 to v3 adds media tables and keeps data`() {
        helper.createDatabase(DB3, 2).use { db ->
            db.execSQL("INSERT INTO profile (id, name, colorIndex, createdAt) VALUES (1, 'Main', 0, 0)")
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (3, 'P', 'M3U_URL', 24, 1, 0)")
        }
        helper.runMigrationsAndValidate(DB3, 3, true, MIGRATION_2_3).use { db ->
            db.execSQL("INSERT INTO media_source (id, type, name, baseUrl, userId, playlistId, createdAt) VALUES (1, 'JELLYFIN', 'Home', 'http://nas:8096', 'u1', NULL, 0)")
            db.execSQL(
                "INSERT INTO watch_progress (profileId, sourceId, itemId, type, title, positionMs, durationMs, completed, updatedAt) " +
                    "VALUES (1, 1, 'abc', 'MOVIE', 'Film', 60000, 7200000, 0, 5)",
            )
            db.query("SELECT COUNT(*) FROM playlist").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
            // Deleting the source cascades its progress.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM media_source WHERE id = 1")
            db.query("SELECT COUNT(*) FROM watch_progress").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(0) }
        }
    }

    @Test fun `v3 to v4 adds sports tables`() {
        helper.createDatabase(DB4, 3).use { db -> db.execSQL("INSERT INTO profile (id, name, colorIndex, createdAt) VALUES (1, 'Main', 0, 0)") }
        helper.runMigrationsAndValidate(DB4, 4, true, MIGRATION_3_4).use { db ->
            db.execSQL("INSERT INTO favorite_team (profileId, provider, teamId, name, addedAt) VALUES (1, 'FOOTBALL_DATA', '57', 'Arsenal', 0)")
            db.execSQL("INSERT INTO match_reminder (profileId, fixtureId, title, league, startMillis, createdAt) VALUES (1, 'FOOTBALL_DATA:1', 'A vs B', 'PL', 10, 0)")
            db.query("SELECT COUNT(*) FROM favorite_team").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v4 to v5 adds dvr tables`() {
        helper.createDatabase(DB5, 4).use { db -> db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (3, 'P', 'M3U_URL', 24, 1, 0)") }
        helper.runMigrationsAndValidate(DB5, 5, true, MIGRATION_4_5).use { db ->
            db.execSQL("INSERT INTO recording (playlistId, channelRemoteId, channelName, title, startMillis, stopMillis, prePaddingMs, postPaddingMs, state, storageId, bytes, recordedMs, createdAt) VALUES (3, 'c', 'C', 'T', 1, 2, 0, 0, 'SCHEDULED', 'internal', 0, 0, 0)")
            db.query("SELECT COUNT(*) FROM recording").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v5 to v6 adds watch history`() {
        helper.createDatabase(DB6, 5).use { db -> db.execSQL("INSERT INTO profile (id, name, colorIndex, createdAt) VALUES (1, 'Main', 0, 0)") }
        helper.runMigrationsAndValidate(DB6, 6, true, MIGRATION_5_6).use { db ->
            db.execSQL("INSERT INTO watch_event (profileId, kind, itemKey, title, categories, startedAt, durationMs) VALUES (1, 'CHANNEL', '3:c', 'C', 'News', 0, 60000)")
            db.query("SELECT COUNT(*) FROM watch_event").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v6 to v7 adds channel drm and keeps channels`() {
        helper.createDatabase(DB7, 6).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (3, 'P', 'M3U_URL', 24, 1, 0)")
            db.execSQL(
                "INSERT INTO channel (playlistId, generation, remoteId, number, name, streamUrl, variantKey, qualityRank, sortOrder) " +
                    "VALUES (3, 1, 'c', 1, 'C', 'http://x/1.mpd', 'c', 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB7, 7, true, MIGRATION_6_7).use { db ->
            db.query("SELECT name, drmJson FROM channel").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("C")
                assertThat(c.isNull(1)).isTrue()
            }
        }
    }

    @Test fun `v7 to v8 adds the profile lock and keeps profiles unlocked`() {
        helper.createDatabase(DB8, 7).use { db -> db.execSQL("INSERT INTO profile (id, name, colorIndex, createdAt) VALUES (1, 'Main', 0, 0)") }
        helper.runMigrationsAndValidate(DB8, 8, true, MIGRATION_7_8).use { db ->
            db.query("SELECT name, pinHash, pinSalt, liveTvOff FROM profile").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("Main")
                assertThat(c.isNull(1)).isTrue()
                assertThat(c.isNull(2)).isTrue()
                assertThat(c.getInt(3)).isEqualTo(0)
            }
        }
    }

    @Test fun `v8 to v9 adds the catch-up rule and keeps channels`() {
        helper.createDatabase(DB9, 8).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (3, 'P', 'M3U_URL', 24, 1, 0)")
            db.execSQL(
                "INSERT INTO channel (playlistId, generation, remoteId, number, name, streamUrl, variantKey, qualityRank, sortOrder, catchupDays) " +
                    "VALUES (3, 1, 'c', 1, 'C', 'http://x/1.ts', 'c', 0, 0, 3)",
            )
        }
        helper.runMigrationsAndValidate(DB9, 9, true, MIGRATION_8_9).use { db ->
            db.query("SELECT name, catchupDays, catchupType, catchupSource FROM channel").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("C")
                assertThat(c.getInt(1)).isEqualTo(3)
                assertThat(c.isNull(2)).isTrue()
                assertThat(c.isNull(3)).isTrue()
            }
        }
    }

    @Test fun `v9 to v10 adds the WeTrakr scrobble queue`() {
        helper.createDatabase(DB10, 9).close()
        helper.runMigrationsAndValidate(DB10, 10, true, MIGRATION_9_10).use { db ->
            db.execSQL("INSERT INTO wetrakr_scrobble (action, media, progress, createdAt, attempts) VALUES ('start', '{}', 1.5, 1, 0)")
            db.query("SELECT COUNT(*) FROM wetrakr_scrobble").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v10 to v11 adds the catalog page cache and keeps the scrobble queue`() {
        helper.createDatabase(DB11, 10).use { db -> db.execSQL("INSERT INTO wetrakr_scrobble (action, media, progress, createdAt, attempts) VALUES ('start', '{}', 1.5, 1, 0)") }
        helper.runMigrationsAndValidate(DB11, 11, true, MIGRATION_10_11).use { db ->
            db.execSQL("INSERT INTO catalog_page (sourceId, libraryId, `offset`, json, fetchedAt) VALUES (4, 'movie/top', 0, '{}', 5)")
            db.query("SELECT COUNT(*) FROM catalog_page").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
            db.query("SELECT COUNT(*) FROM wetrakr_scrobble").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v11 to v12 adds the sports channel overrides and keeps the catalog cache`() {
        helper.createDatabase(DB12, 11).use { db -> db.execSQL("INSERT INTO catalog_page (sourceId, libraryId, `offset`, json, fetchedAt) VALUES (4, 'movie/top', 0, '{}', 5)") }
        helper.runMigrationsAndValidate(DB12, 12, true, MIGRATION_11_12).use { db ->
            db.execSQL("INSERT INTO sports_channel_override (profileId, league, teamName, channelKey, createdAt) VALUES ($DEFAULT_PROFILE_ID, 'NBA', 'Los Angeles Lakers', '1:espn.us', 1)")
            db.query("SELECT channelKey FROM sports_channel_override").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("1:espn.us") }
            db.query("SELECT COUNT(*) FROM catalog_page").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v12 to v13 marks existing recordings as connection recordings`() {
        helper.createDatabase(DB13, 12).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (1, 'p', 'M3U', 0, 0, 1)")
            db.execSQL(
                "INSERT INTO recording (playlistId, channelRemoteId, channelName, title, startMillis, stopMillis, prePaddingMs, postPaddingMs, state, storageId, bytes, recordedMs, createdAt) " +
                    "VALUES (1, 'c', 'Chan', 'Show', 1, 2, 0, 0, 'COMPLETED', 'internal', 10, 5, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB13, 13, true, MIGRATION_12_13).use { db ->
            db.query("SELECT mode, title FROM recording").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("CONNECTION"); assertThat(c.getString(1)).isEqualTo("Show") }
        }
    }

    @Test fun `v13 to v14 adds custom channels and keeps recordings`() {
        helper.createDatabase(DB14, 13).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (1, 'p', 'M3U', 0, 0, 1)")
            db.execSQL(
                "INSERT INTO recording (playlistId, channelRemoteId, channelName, title, startMillis, stopMillis, prePaddingMs, postPaddingMs, state, storageId, bytes, recordedMs, createdAt, mode) " +
                    "VALUES (1, 'c', 'Chan', 'Show', 1, 2, 0, 0, 'COMPLETED', 'internal', 10, 5, 1, 'TAP')",
            )
        }
        helper.runMigrationsAndValidate(DB14, 14, true, MIGRATION_13_14).use { db ->
            db.execSQL("INSERT INTO custom_channel (name, kind, value, epochMs, createdAt) VALUES ('Horror nights', 'GENRE', 'Horror', 5, 5)")
            db.query("SELECT name, kind FROM custom_channel").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("Horror nights"); assertThat(c.getString(1)).isEqualTo("GENRE") }
            db.query("SELECT mode FROM recording").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("TAP") }
        }
    }

    @Test fun `v14 to v15 adds followed people and keeps custom channels`() {
        helper.createDatabase(DB15, 14).use { db -> db.execSQL("INSERT INTO custom_channel (name, kind, value, epochMs, createdAt) VALUES ('Horror nights', 'GENRE', 'Horror', 5, 5)") }
        helper.runMigrationsAndValidate(DB15, 15, true, MIGRATION_14_15).use { db ->
            db.execSQL("INSERT INTO followed_person (personId, name, profileUrl, followedAt) VALUES (6193, 'Leonardo DiCaprio', NULL, 9)")
            db.query("SELECT name FROM followed_person").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("Leonardo DiCaprio") }
            db.query("SELECT COUNT(*) FROM custom_channel").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        }
    }

    @Test fun `v15 to v16 adds My list, keeps followed people, and empties a list with its source`() {
        helper.createDatabase(DB16, 15).use { db ->
            db.execSQL("INSERT INTO followed_person (personId, name, profileUrl, followedAt) VALUES (6193, 'Leonardo DiCaprio', NULL, 9)")
            db.execSQL("INSERT INTO profile (id, name, colorIndex, createdAt) VALUES (1, 'Main', 0, 0)")
            db.execSQL("INSERT INTO media_source (id, type, name, baseUrl, userId, playlistId, createdAt) VALUES (7, 'JELLYFIN', 'Home', NULL, NULL, NULL, 1)")
        }
        helper.runMigrationsAndValidate(DB16, 16, true, MIGRATION_15_16).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO saved_title (profileId, sourceId, itemId, type, title, year, posterUrl, backdropUrl, savedAt) VALUES (1, 7, 'm1', 'MOVIE', 'Sintel', 2010, NULL, NULL, 5)")
            db.query("SELECT title FROM saved_title").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("Sintel") }
            db.query("SELECT COUNT(*) FROM followed_person").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
            db.execSQL("DELETE FROM media_source WHERE id = 7")
            db.query("SELECT COUNT(*) FROM saved_title").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(0) }
        }
    }

    @Test fun `v16 to v17 keeps series rules as title rules`() {
        helper.createDatabase(DB17, 16).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (1, 'P', 'M3U_URL', 24, 1, 0)")
            db.execSQL("INSERT INTO series_rule (playlistId, title, channelRemoteId, newOnly, prePaddingMs, postPaddingMs, storageId, createdAt) VALUES (1, 'Space Patrol', NULL, 0, 0, 0, 'internal', 1)")
        }
        helper.runMigrationsAndValidate(DB17, 17, true, MIGRATION_16_17).use { db ->
            db.query("SELECT title, kind FROM series_rule").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("Space Patrol"); assertThat(c.getString(1)).isEqualTo("TITLE") }
        }
    }

    @Test fun `v17 to v18 adds the kept panel listings, which go with their playlist`() {
        helper.createDatabase(DB18, 17).use { db ->
            db.execSQL("INSERT INTO playlist (id, name, type, autoRefreshHours, activeGeneration, createdAt) VALUES (1, 'P', 'XTREAM', 24, 1, 0)")
            db.execSQL("INSERT INTO epg_source (id, name, url, playlistId, enabled, lastRefreshedAt, lastError, activeGeneration) VALUES (3, 'G', NULL, 1, 1, 77, NULL, 5)")
        }
        helper.runMigrationsAndValidate(DB18, 18, true, MIGRATION_17_18).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT lastRefreshedAt FROM epg_source WHERE id = 3").use { c -> c.moveToFirst(); assertThat(c.getLong(0)).isEqualTo(77) }
            db.execSQL("INSERT INTO panel_listing (playlistId, remoteId, kind, fetchedAt, entries) VALUES (1, '11', 'ARCHIVE', 5, '[]')")
            db.execSQL("DELETE FROM playlist WHERE id = 1")
            db.query("SELECT COUNT(*) FROM panel_listing").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(0) }
        }
    }

    @Test fun `full chain v1 to v18 validates`() {
        helper.createDatabase(DB_CHAIN, 1).close()
        helper.runMigrationsAndValidate(DB_CHAIN, 18, true, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18).close()
    }

    private companion object {
        const val DB = "migration-test"
        const val DB12 = "migration-test-12"
        const val DB13 = "migration-test-13"
        const val DB14 = "migration-test-14"
        const val DB15 = "migration-test-15"
        const val DB16 = "migration-test-16"
        const val DB17 = "migration-test-17"
        const val DB18 = "migration-test-18"
        const val DB3 = "migration-test-3"
        const val DB_CHAIN = "migration-test-chain"
        const val DB9 = "migration-test-9"
        const val DB10 = "migration-test-10"
        const val DB11 = "migration-test-11"
        const val DB4 = "migration-test-4"
        const val DB5 = "migration-test-5"
        const val DB6 = "migration-test-6"
        const val DB7 = "migration-test-7"
        const val DB8 = "migration-test-8"
    }
}
