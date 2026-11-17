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
import kotlinx.coroutines.launch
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

    @Test fun `when a reminder fires the TV shows a notification that opens the channel, and the app gets a banner, not a channel change`() = runBlocking {
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        // The app's TV launcher entry, which the notification opens (this library's test has no activity of its own).
        val main = android.content.ComponentName(context.packageName, "com.magstrem.tv.MainActivity")
        org.robolectric.Shadows.shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(main)
            addIntentFilterForActivity(main, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
        val now = System.currentTimeMillis()
        val r = repo.add(channel, EpgProgramme("x", now + 3_600_000, now + 7_200_000, "Late News"))!!
        val banner = kotlinx.coroutines.CompletableDeferred<com.magstrem.core.model.Reminder>()
        val watcher = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { banner.complete(repo.alerts.first()) }
        kotlinx.coroutines.delay(100)
        val worker = androidx.work.testing.TestListenableWorkerBuilder<com.magstrem.core.data.work.ReminderWorker>(context)
            .setInputData(androidx.work.workDataOf(com.magstrem.core.data.work.ReminderWorker.KEY_ID to r.id))
            .setWorkerFactory(object : androidx.work.WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: androidx.work.WorkerParameters) =
                    com.magstrem.core.data.work.ReminderWorker(appContext, workerParameters, repo)
            })
            .build()
        assertThat(worker.doWork()).isEqualTo(androidx.work.ListenableWorker.Result.success())

        // In the app: an event the shell shows as a banner (OK opens the channel); nothing tunes by itself.
        assertThat(kotlinx.coroutines.withTimeout(5_000) { banner.await() }.title).isEqualTo("Late News")
        watcher.cancel()
        // Outside the app: a notification whose action opens the app on that channel. High importance, no full-screen intent.
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        val posted = org.robolectric.Shadows.shadowOf(nm).allNotifications.single()
        assertThat(posted.extras.getString(android.app.Notification.EXTRA_TITLE)).isEqualTo("Late News")
        assertThat(posted.fullScreenIntent).isNull()
        assertThat(nm.getNotificationChannel("reminders").importance).isEqualTo(android.app.NotificationManager.IMPORTANCE_HIGH)
        val opened = org.robolectric.Shadows.shadowOf(posted.contentIntent).savedIntent
        assertThat(opened.getLongExtra(com.magstrem.core.data.work.ReminderWorker.EXTRA_PLAYLIST_ID, -1)).isEqualTo(channel.playlistId)
        assertThat(opened.getStringExtra(com.magstrem.core.data.work.ReminderWorker.EXTRA_REMOTE_ID)).isEqualTo("r1")
    }
}
