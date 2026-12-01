package com.magstrem.core.data.recording

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.PlaylistEntity
import com.magstrem.core.database.RecordingEntity
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.RecordingState
import com.magstrem.data.recording.AdBreak
import com.magstrem.data.recording.AdBreakFinder
import com.magstrem.data.recording.AdBreakSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A real recording (ffmpeg: black + silence around two 15 s spots) looked over by the repository. Robolectric has no
 * audio decoder, so this also covers the picture-only fallback; the decode step itself is only exercised on a TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AdBreakRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: MagStremDatabase
    private lateinit var ads: AdBreakRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).allowMainThreadQueries().build()
        ads = AdBreakRepository(db.recordingDao(), SettingsRepository(context), Dispatchers.IO, CoroutineScope(SupervisorJob()))
    }

    @After fun tearDown() = db.close()

    private fun recording(state: RecordingState, file: File?): Long = runBlocking {
        val pid = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        db.recordingDao().insert(RecordingEntity(
            playlistId = pid, channelRemoteId = "1", channelName = "One", title = "Show", episode = null, description = null,
            startMillis = 0, stopMillis = 60_000, prePaddingMs = 0, postPaddingMs = 0, state = state.name, filePath = file?.absolutePath,
            storageId = "internal", bytes = file?.length() ?: 0, createdAt = 0,
        ))
    }

    private fun file(): File = tmp.newFile("show.ts").apply { writeBytes(AdBreakRepositoryTest::class.java.getResourceAsStream("/ts/breaks.ts")!!.readBytes()) }

    @Test fun `a finished recording is looked over once and the result kept beside it`() = runBlocking<Unit> {
        val f = file()
        val id = recording(RecordingState.COMPLETED, f)
        val scan = ads.breaks(id)!!
        assertThat(scan.source).isEqualTo(AdBreakSource.PICTURE) // no audio decoder here: the picture alone, and it says so
        assertThat(scan.breaks).hasSize(1)
        assertThat(scan.breaks[0].startMs).isIn(5_900L..6_100L)
        assertThat(scan.breaks[0].endMs).isIn(35_900L..36_100L)

        val sidecar = File(AdBreakFinder.sidecarPath(f.absolutePath))
        assertThat(sidecar.isFile).isTrue()
        // The kept result is what a second look returns (the file is not read again).
        sidecar.writeText(AdBreakFinder.encode(scan.copy(breaks = listOf(AdBreak(1_000, 31_000)))))
        assertThat(ads.breaks(id)!!.breaks).containsExactly(AdBreak(1_000, 31_000))
    }

    @Test fun `recordings still running or missing their file are not looked at`() = runBlocking<Unit> {
        assertThat(ads.breaks(recording(RecordingState.RECORDING, file()))).isNull()
        assertThat(ads.breaks(recording(RecordingState.COMPLETED, File(tmp.root, "gone.ts")))).isNull()
        assertThat(ads.breaks(9_999)).isNull()
    }
}
