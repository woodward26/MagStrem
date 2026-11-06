package com.magstrem.core.data

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.work.ReminderWorker
import com.magstrem.core.database.ReminderDao
import com.magstrem.core.database.ReminderEntity
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.Reminder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Programme reminders. Delivery: a WorkManager job fires ~1 minute before start (survives reboot and
 * process death), posts a notification, and also emits on [alerts] so a running app can show an
 * in-app banner (many TV launchers do not surface notifications prominently).
 */
@Singleton
class ReminderRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: ReminderDao,
    private val profiles: ProfileRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val _alerts = MutableSharedFlow<Reminder>(extraBufferCapacity = 8)
    val alerts: SharedFlow<Reminder> = _alerts.asSharedFlow()

    fun observeUpcoming(): Flow<List<Reminder>> = profiles.activeProfileId.flatMapLatest { pid ->
        dao.observeUpcoming(pid, System.currentTimeMillis()).map { list -> list.map { it.toModel() } }
    }

    suspend fun find(channel: Channel, programme: EpgProgramme): Reminder? = withContext(io) {
        dao.find(profiles.activeId(), channel.playlistId, channel.remoteId, programme.startMillis)?.toModel()
    }

    suspend fun add(channel: Channel, programme: EpgProgramme): Reminder? = withContext(io) {
        if (programme.startMillis <= System.currentTimeMillis()) return@withContext null
        val entity = ReminderEntity(
            profileId = profiles.activeId(), playlistId = channel.playlistId, remoteId = channel.remoteId,
            channelName = channel.name, title = programme.title, startMillis = programme.startMillis,
            stopMillis = programme.stopMillis, createdAt = System.currentTimeMillis(),
        )
        val id = dao.insert(entity).takeIf { it > 0 } ?: dao.find(entity.profileId, entity.playlistId, entity.remoteId, entity.startMillis)?.id ?: return@withContext null
        schedule(id, programme.startMillis)
        entity.copy(id = id).toModel()
    }

    suspend fun remove(id: Long): Unit = withContext(io) {
        dao.delete(id)
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
    }

    /** Called by [ReminderWorker]; returns the reminder if it still exists. */
    internal suspend fun fire(id: Long): Reminder? = withContext(io) {
        val r = dao.get(id)?.toModel() ?: return@withContext null
        _alerts.tryEmit(r)
        r
    }

    internal suspend fun pruneEnded() = withContext(io) { dao.pruneEnded(System.currentTimeMillis()) }

    private fun schedule(id: Long, startMillis: Long) {
        val delay = (startMillis - LEAD_MS - System.currentTimeMillis()).coerceAtLeast(0)
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(id), ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(ReminderWorker.KEY_ID to id))
                .build(),
        )
    }

    private fun ReminderEntity.toModel() = Reminder(id, playlistId, remoteId, channelName, title, startMillis, stopMillis)

    companion object {
        const val LEAD_MS = 60_000L
        fun workName(id: Long) = "reminder-$id"
    }
}
