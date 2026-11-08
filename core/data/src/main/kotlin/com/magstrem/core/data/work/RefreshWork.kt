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
        val outcomes = if (id >= 0) listOf(playlists.refresh(id)) else playlists.refreshAll().values.toList()
        val retry = outcomes.any { it is RefreshOutcome.Failure && it.retryable }
        return when {
            retry && runAttemptCount < 3 -> Result.retry()
            outcomes.any { it is RefreshOutcome.Success } || outcomes.isEmpty() -> Result.success()
            else -> Result.failure(workDataOf(KEY_ERROR to (outcomes.first() as RefreshOutcome.Failure).message))
        }
    }

    companion object {
        const val KEY_PLAYLIST_ID = "playlistId"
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
        val results = epg.refreshAll()
        // New guide data may contain new airings for series recordings.
        runCatching { recordings.applySeriesRules() }
        return if (results.isNotEmpty() && results.all { it.error != null } && runAttemptCount < 3) Result.retry() else Result.success()
    }
}

/** Owns all background refresh scheduling. Work survives process death and reboots (WorkManager). */
@Singleton
class RefreshScheduler @Inject constructor(@ApplicationContext context: Context) {
    private val wm = WorkManager.getInstance(context)
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic() {
        wm.enqueueUniquePeriodicWork(
            PERIODIC_PLAYLISTS, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PlaylistRefreshWorker>(24, TimeUnit.HOURS).setConstraints(network).build(),
        )
        wm.enqueueUniquePeriodicWork(
            PERIODIC_EPG, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<EpgRefreshWorker>(12, TimeUnit.HOURS).setConstraints(network).build(),
        )
    }

    /** Refresh one playlist (or all with null) now, then rebuild the guide and EPG links. */
    fun refreshNow(playlistId: Long? = null) {
        val playlist = OneTimeWorkRequestBuilder<PlaylistRefreshWorker>()
            .setInputData(workDataOf(PlaylistRefreshWorker.KEY_PLAYLIST_ID to (playlistId ?: -1L)))
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val epg = OneTimeWorkRequestBuilder<EpgRefreshWorker>().setConstraints(network).build()
        wm.beginUniqueWork(ON_DEMAND, ExistingWorkPolicy.APPEND_OR_REPLACE, playlist).then(epg).enqueue()
    }

    fun refreshEpgNow() {
        wm.enqueueUniqueWork(ON_DEMAND_EPG, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<EpgRefreshWorker>().setConstraints(network).build())
    }

    /** True while any refresh is queued or running — drives progress indicators. */
    val isRefreshing: Flow<Boolean> = combine(
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND),
        wm.getWorkInfosForUniqueWorkFlow(ON_DEMAND_EPG),
    ) { a, b -> (a + b).any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } }

    private companion object {
        const val PERIODIC_PLAYLISTS = "periodic-playlists"
        const val PERIODIC_EPG = "periodic-epg"
        const val ON_DEMAND = "refresh-now"
        const val ON_DEMAND_EPG = "refresh-epg-now"
    }
}
