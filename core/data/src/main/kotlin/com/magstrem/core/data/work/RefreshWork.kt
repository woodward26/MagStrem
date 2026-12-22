package com.magstrem.core.data.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.ForegroundInfo
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.workDataOf
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.RefreshOutcome
import com.magstrem.core.data.recording.RecordingRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@HiltWorker
class PlaylistRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val playlists: PlaylistRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_PLAYLIST_ID, -1)
        val outcomes = when {
            id >= 0 -> listOf(playlists.refresh(id))
            inputData.getBoolean(KEY_DUE_ONLY, false) -> playlists.refreshDue().values.toList()
            else -> playlists.refreshAll().values.toList()
        }
        val retry = outcomes.any { it is RefreshOutcome.Failure && it.retryable }
        return when {
            retry && runAttemptCount < 3 -> Result.retry()
            outcomes.any { it is RefreshOutcome.Success } || outcomes.isEmpty() -> Result.success()
            else -> Result.failure(workDataOf(KEY_ERROR to (outcomes.first() as RefreshOutcome.Failure).message))
        }
    }

    companion object {
        const val KEY_PLAYLIST_ID = "playlistId"
        /** Scheduled runs refresh only playlists whose own interval has passed. */
        const val KEY_DUE_ONLY = "dueOnly"
        const val KEY_ERROR = "error"
    }
}

@HiltWorker
class EpgRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val epg: EpgRepository,
    private val recordings: RecordingRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // A provider's full guide can take longer than the ten minutes Android gives ordinary background work,
        // after which the refresh would be stopped and thrown away, again and again. As a foreground task (with
        // a quiet notification) it may run to the end. Not allowed from the background on newer Android; then
        // it runs as ordinary work.
        runCatching { setForeground(RefreshNotice.info(applicationContext, "Updating TV guide")) }
        var last = 0L
        // The guide already stored keeps showing while this runs (and if it fails): a refresh only replaces it once
        // a new copy is completely written. Anything unexpected is retried with backoff rather than dropped.
        val dueOnly = inputData.getBoolean(KEY_DUE_ONLY, false)
        val show: suspend (String) -> Unit = { line ->
            val now = System.currentTimeMillis()
            if (now - last >= 700) { last = now; runCatching { setProgress(workDataOf(KEY_STATUS to line)) } }
        }
        val results = try {
            if (dueOnly) epg.refreshDue(retry = runAttemptCount > 0, onProgress = show) else epg.refreshAll(show)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("EpgRefreshWorker", "guide refresh failed: ${e.javaClass.simpleName}")
            return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
        // New guide data may contain new airings for series recordings.
        if (results.isNotEmpty()) runCatching { recordings.applySeriesRules() }
        return if (worthRetrying(results, dueOnly) && runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_STATUS = "status"
        /** Runs nobody asked for (scheduled, at app start) update only the sources whose time has come. */
        const val KEY_DUE_ONLY = "dueOnly"
        private const val MAX_ATTEMPTS = 4

        /**
         * Whether to try again within minutes: nothing came in, and the viewer asked for it or a guide failed that has worked
         * before. An address that never worked waits for its next turn instead of "trying again" at every start.
         */
        internal fun worthRetrying(results: List<com.magstrem.core.data.EpgRefreshResult>, dueOnly: Boolean): Boolean =
            results.isNotEmpty() && results.all { it.error != null } && (!dueOnly || results.any { it.hasWorked })
    }
}

/**
 * The opt-in dead-channel check (Settings → Playback). Each run looks at a few channels on an unmetered network
 * while nothing plays; see [com.magstrem.core.data.StreamProbe.sample]. Does nothing while the setting is off.
 */
@HiltWorker
class ChannelCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val probe: com.magstrem.core.data.StreamProbe,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!settings.current().deadChannelCheck) return Result.success()
        runCatching { probe.sample(SAMPLE) }
        return Result.success()
    }

    companion object {
        /** Channels per run: a full list of a few thousand is covered in about a week, a few connections a time. */
        const val SAMPLE = 60
    }
}

/** The quiet notification a long refresh runs under. */
internal object RefreshNotice {
    private const val CHANNEL = "refresh"
    private const val ID = 0x6E0

    fun info(context: Context, text: String): ForegroundInfo {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Playlist and guide updates", NotificationManager.IMPORTANCE_MIN))
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(text)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n)
    }
}

/** Owns all background refresh scheduling. Work survives process death and reboots (WorkManager). */
@Singleton
class RefreshScheduler @Inject constructor(@ApplicationContext context: Context) {
    // Lazy: WorkManager starts (and opens its database) on first use, not when this is injected at app start.
    private val wm by lazy { WorkManager.getInstance(context) }
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic() {
        wm.enqueueUniquePeriodicWork(
            // Wakes every 3 hours (the shortest interval offered); each playlist refreshes on its own interval.
            PERIODIC_PLAYLISTS, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<PlaylistRefreshWorker>(3, TimeUnit.HOURS).setConstraints(network)
                .setInputData(workDataOf(PlaylistRefreshWorker.KEY_DUE_ONLY to true)).build(),
        )
        // Runs every few hours on Wi-Fi or Ethernet; the worker itself does nothing unless the check is switched on.
        wm.enqueueUniquePeriodicWork(
            PERIODIC_CHANNEL_CHECK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ChannelCheckWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                .build(),
        )
        wm.enqueueUniquePeriodicWork(
            // Looks every 6 hours; which guides are then downloaded is up to EpgRepository.refreshDue.
            PERIODIC_EPG, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<EpgRefreshWorker>(6, TimeUnit.HOURS).setConstraints(network)
                .setInputData(workDataOf(EpgRefreshWorker.KEY_DUE_ONLY to true))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
        )
    }

    /** Refresh one playlist (or all with null) now, then rebuild the guide and EPG links. */
    fun refreshNow(playlistId: Long? = null) {
        val playlist = OneTimeWorkRequestBuilder<PlaylistRefreshWorker>()
            .setInputData(workDataOf(PlaylistRefreshWorker.KEY_PLAYLIST_ID to (playlistId ?: -1L)))
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val epg = OneTimeWorkRequestBuilder<EpgRefreshWorker>().setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        wm.beginUniqueWork(ON_DEMAND, ExistingWorkPolicy.APPEND_OR_REPLACE, playlist).then(epg).enqueue()
    }

    /**
     * When the app opens: updates the guides that are missing, old, or about to run out, so live games can be
     * matched to the channels actually showing them. Nothing happens when they are fresh: the stored guide is used.
     */
    fun refreshEpgIfStale(epg: EpgRepository) {
        background.launch { if (runCatching { epg.needsRefresh() }.getOrDefault(false)) updateEpg(dueOnly = true) }
    }

    /**
     * Updates the guide now. A refresh that is already running carries on; one that is only waiting (for a
     * retry after a failure, say) is replaced, so pressing the button always starts something.
     */
    fun refreshEpgNow() = updateEpg(dueOnly = false)

    private fun updateEpg(dueOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<EpgRefreshWorker>()
            .setInputData(workDataOf(EpgRefreshWorker.KEY_DUE_ONLY to dueOnly))
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // Looking up the current work blocks briefly, so it is done off the caller's (often the main) thread.
        background.launch {
            val running = runCatching { wm.getWorkInfosForUniqueWork(ON_DEMAND_EPG).get(5, TimeUnit.SECONDS) }.getOrDefault(emptyList())
                .any { it.state == WorkInfo.State.RUNNING }
            wm.enqueueUniqueWork(ON_DEMAND_EPG, if (running) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, request)
        }
    }

    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * What the guide refresh is doing right now, for the viewer: "Reading … 40,000 programmes", "Waiting for a
     * network connection", or null when no guide refresh is queued or running.
     */
    val epgStatus: Flow<String?> = combine(
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND),
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND_EPG),
        wm.getWorkInfosForUniqueWorkFlow(PERIODIC_EPG),
    ) { a, b, c ->
        val all = a + b + c
        val running = all.firstOrNull { it.state == WorkInfo.State.RUNNING && it.tags.any { t -> t.endsWith("EpgRefreshWorker") } }
        when {
            running != null -> running.progress.getString(EpgRefreshWorker.KEY_STATUS) ?: "Updating the guide…"
            all.any { it.state == WorkInfo.State.RUNNING } -> "Updating the playlist first…"
            (b).any { it.state == WorkInfo.State.ENQUEUED } -> if (b.any { it.runAttemptCount > 0 }) "Guide download failed, trying again shortly…" else "Waiting for a network connection…"
            else -> null
        }
    }

    /** True while any refresh is queued or running — drives progress indicators. */
    val isRefreshing: Flow<Boolean> = combine(
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND),
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND_EPG),
    ) { a, b -> (a + b).any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } }

    private companion object {
        const val PERIODIC_PLAYLISTS = "periodic-playlists"
        const val PERIODIC_EPG = "periodic-epg"
        const val PERIODIC_CHANNEL_CHECK = "periodic-channel-check"
        const val ON_DEMAND = "refresh-now"
        const val ON_DEMAND_EPG = "refresh-epg-now"
    }
}
