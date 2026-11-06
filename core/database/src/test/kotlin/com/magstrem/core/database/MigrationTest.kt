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

    private companion object { const val DB = "migration-test" }
}
