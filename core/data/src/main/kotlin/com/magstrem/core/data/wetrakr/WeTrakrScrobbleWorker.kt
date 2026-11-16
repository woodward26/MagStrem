package com.magstrem.core.data.wetrakr

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Sends queued WeTrakr scrobbles when there is a network. Network and server trouble retries with backoff; with
 * no app key or no signed-in account the queue is left alone (paused) and resumes when WeTrakr is set up.
 */
@HiltWorker
class WeTrakrScrobbleWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val weTrakr: WeTrakrRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (weTrakr.flush()) {
        FlushResult.DONE, FlushResult.PAUSED -> Result.success()
        FlushResult.RETRY_LATER -> if (runAttemptCount < 8) Result.retry() else Result.success()
    }
}
