package com.magstrem.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.database.ChannelEntity
import com.magstrem.core.database.MagStremDatabase
import com.magstrem.core.database.PlaylistEntity
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.StreamQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: MagStremDatabase
    private lateinit var repo: ReminderRepository
    private lateinit var channel: Channel

    @Before fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        db = Room.inMemoryDatabaseBuilder(context, MagStremDatabase::class.java).addCallback(MagStremDatabase.SEED_DEFAULT_PROFILE).allowMainThreadQueries().build()
        val profiles = ProfileRepository(db.profileDao(), SettingsRepository(context), Dispatchers.IO)
        repo = ReminderRepository(context, db.reminderDao(), profiles, Dispatchers.IO)
        val pl = db.playlistDao().insert(PlaylistEntity(name = "P", type = "M3U_URL", epgUrlHint = null, userAgent = null, autoRefreshHours = 24, lastRefreshedAt = null, lastError = null, createdAt = 0))
        channel = Channel(1, pl, "r1", 1, "News", null, null, null, null, null, "news", StreamQuality.UNKNOWN, false, null)
    }

    @After fun tearDown() = db.close()

    @Test fun `future reminders are stored, scheduled and cancellable`() = runBlocking {
        val now = System.currentTimeMillis()
        val programme = EpgProgramme("x", now + 3_600_000, now + 7_200_000, "Late News")
        val r = repo.add(channel, programme)!!
        assertThat(repo.find(channel, programme)?.id).isEqualTo(r.id)
        assertThat(repo.add(channel, programme)?.id).isEqualTo(r.id) // idempotent
        assertThat(repo.observeUpcoming().first().map { it.title }).containsExactly("Late News")
        val work = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReminderRepository.workName(r.id)).get()
        assertThat(work.single().state).isEqualTo(WorkInfo.State.ENQUEUED)

        repo.remove(r.id)
        assertThat(repo.find(channel, programme)).isNull()
        val after = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReminderRepository.workName(r.id)).get()
        assertThat(after.single().state).isEqualTo(WorkInfo.State.CANCELLED)
    }

    @Test fun `programmes that already started cannot get a reminder`() = runBlocking {
        val now = System.currentTimeMillis()
        assertThat(repo.add(channel, EpgProgramme("x", now - 60_000, now + 60_000, "Running"))).isNull()
    }
}
