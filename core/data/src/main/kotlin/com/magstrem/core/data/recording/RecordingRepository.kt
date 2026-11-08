package com.magstrem.core.data.recording

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.recording.RecordingEngine.Companion.toPlanned
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.RecordingDao
import com.magstrem.core.database.RecordingEntity
import com.magstrem.core.database.SeriesRuleEntity
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.Recording
import com.magstrem.core.model.RecordingState
import com.magstrem.core.model.ScheduleResult
import com.magstrem.core.model.SeriesRecordingRule
import com.magstrem.core.model.StorageLocation
import com.magstrem.data.recording.GuideProgramme
import com.magstrem.data.recording.RecordingPlanner
import com.magstrem.data.recording.SeriesMatcher
import com.magstrem.data.recording.SeriesRule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DVR bookkeeping: one-off and series recordings, conflict detection, storage choice and deletion.
 * Starting/stopping the actual downloads is the job of [RecordingEngine] inside [RecordingService];
 * every change here re-syncs the [RecordingScheduler] alarm.
 *
 * Connection limit: IPTV accounts usually allow very few simultaneous streams, so by default only one
 * recording per playlist may run at a time ([maxConcurrentPerPlaylist]); overlapping ones are saved but
 * reported as conflicts so the UI can warn before the user relies on them.
 */
@Singleton
class RecordingRepository @Inject constructor(
    private val dao: RecordingDao,
    private val epgDao: EpgDao,
    private val settings: SettingsRepository,
    private val storage: StorageLocations,
    private val scheduler: RecordingScheduler,
    private val engine: RecordingEngine,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    internal var clock: () -> Long = System::currentTimeMillis
    var maxConcurrentPerPlaylist: (Long) -> Int = { 1 }

    fun observe(): Flow<List<Recording>> = dao.observeAll().map { rows -> rows.map { it.toModel() } }
    fun observeRules(): Flow<List<SeriesRecordingRule>> = dao.observeRules().map { rows -> rows.map { it.toModel() } }
    val activeIds: Flow<Set<Long>> get() = engine.active

    fun storageLocations(): List<StorageLocation> = storage.available()
    suspend fun selectedStorage(): StorageLocation = storage.byId(settings.recordingStorageId.first())
    suspend fun selectStorage(id: String) = settings.setRecordingStorage(id)

    /** Whether recordings can wake the device reliably (exact alarms allowed). */
    fun canWakeReliably(): Boolean = scheduler.canScheduleExact()

    suspend fun find(channel: Channel, programme: EpgProgramme): Recording? = withContext(io) {
        dao.find(channel.playlistId, channel.remoteId, programme.startMillis)?.toModel()
    }

    /** Schedules [programme] on [channel] with the user's padding. A programme already on air starts at once. */
    suspend fun schedule(channel: Channel, programme: EpgProgramme, seriesRuleId: Long? = null): ScheduleResult = withContext(io) {
        scheduleInternal(channel.playlistId, channel.remoteId, channel.name, programme.title, programme.episodeNumber, programme.description, programme.startMillis, programme.stopMillis, seriesRuleId)
    }

    /** Records [channel] from now for [minutes] (no guide data needed). */
    suspend fun recordNow(channel: Channel, title: String?, minutes: Int): ScheduleResult = withContext(io) {
        val now = clock()
        val result = scheduleInternal(channel.playlistId, channel.remoteId, channel.name, title ?: channel.name, null, null, now, now + minutes * 60_000L, null, padding = false)
        result
    }

    private suspend fun scheduleInternal(
        playlistId: Long, remoteId: String, channelName: String, title: String, episode: String?, description: String?,
        start: Long, stop: Long, seriesRuleId: Long?, padding: Boolean = true,
    ): ScheduleResult {
        val now = clock()
        if (stop <= now) return ScheduleResult.Rejected("This programme has already ended")
        if (stop <= start) return ScheduleResult.Rejected("Invalid programme times")
        dao.find(playlistId, remoteId, start)?.let { existing ->
            if (existing.state != RecordingState.FAILED.name) return ScheduleResult.AlreadyScheduled(existing.toModel())
        }
        val s = settings.current()
        val location = selectedStorage()
        val entity = RecordingEntity(
            playlistId = playlistId, channelRemoteId = remoteId, channelName = channelName, title = title,
            episode = episode, description = description, startMillis = start, stopMillis = stop,
            prePaddingMs = if (padding) s.recordingPrePaddingMinutes * 60_000L else 0,
            postPaddingMs = if (padding) s.recordingPostPaddingMinutes * 60_000L else 0,
            state = RecordingState.SCHEDULED.name, filePath = null, storageId = location.id,
            seriesRuleId = seriesRuleId, createdAt = now,
        )
        val id = dao.insert(entity)
        val saved = entity.copy(id = id)
        val conflicts = conflictsFor(saved)
        scheduler.sync(now = now)
        return ScheduleResult.Scheduled(saved.toModel(), conflicts)
    }

    /** Other pending recordings that, together with [entity], exceed the playlist's connection limit. */
    private suspend fun conflictsFor(entity: RecordingEntity): List<Recording> {
        val pending = dao.pending()
        val byId = pending.associateBy { it.id }
        val conflict = RecordingPlanner.conflicts(pending.map { it.toPlanned() }, maxConcurrentPerPlaylist)
            .firstOrNull { it.recording.id == entity.id } ?: return emptyList()
        return conflict.overlapping.mapNotNull { byId[it.id]?.toModel() }
    }

    /** All pending recordings that are part of a conflict (for warnings in the list). */
    suspend fun conflictingIds(): Set<Long> = withContext(io) {
        RecordingPlanner.conflicts(dao.pending().map { it.toPlanned() }, maxConcurrentPerPlaylist).mapTo(HashSet()) { it.recording.id }
    }

    /** Ends a running recording now (keeps what was recorded) or cancels a scheduled one. */
    suspend fun stop(id: Long) = withContext(io) {
        val r = dao.get(id) ?: return@withContext
        when (r.state) {
            RecordingState.SCHEDULED.name -> dao.setState(id, RecordingState.CANCELLED.name, null)
            RecordingState.RECORDING.name -> {
                dao.update(r.copy(stopMillis = minOf(r.stopMillis, clock()), postPaddingMs = 0))
                engine.stop(id)
            }
        }
        scheduler.sync(now = clock())
    }

    /** Removes the recording and its file. */
    suspend fun delete(id: Long) = withContext(io) {
        val r = dao.get(id) ?: return@withContext
        dao.delete(id)
        engine.stop(id)
        r.filePath?.let { File(it).delete() }
        scheduler.sync(now = clock())
    }

    /** Records every airing of [programme]'s title (optionally only on [channel] and only new episodes). */
    suspend fun addSeriesRule(channel: Channel, programme: EpgProgramme, anyChannel: Boolean, newOnly: Boolean): SeriesRecordingRule = withContext(io) {
        val remoteId = if (anyChannel) null else channel.remoteId
        val existing = dao.findRule(channel.playlistId, programme.title, remoteId)
        val rule = existing ?: run {
            val s = settings.current()
            val e = SeriesRuleEntity(
                playlistId = channel.playlistId, title = programme.title, channelRemoteId = remoteId, newOnly = newOnly,
                prePaddingMs = s.recordingPrePaddingMinutes * 60_000L, postPaddingMs = s.recordingPostPaddingMinutes * 60_000L,
                storageId = selectedStorage().id, createdAt = clock(),
            )
            e.copy(id = dao.insertRule(e))
        }
        // The airing the user picked is recorded even if it is a repeat.
        if (programme.stopMillis > clock()) schedule(channel, programme, rule.id)
        applyRules(listOf(rule))
        rule.toModel()
    }

    suspend fun removeSeriesRule(id: Long) = withContext(io) {
        dao.deleteScheduledForRule(id)
        dao.deleteRule(id)
        scheduler.sync(now = clock())
    }

    /** Schedules new airings for every series rule; called after each guide refresh. Returns the count added. */
    suspend fun applySeriesRules(): Int = withContext(io) { applyRules(dao.rules()) }

    private suspend fun applyRules(rules: List<SeriesRuleEntity>): Int {
        if (rules.isEmpty()) return 0
        val now = clock()
        var added = 0
        for (rule in rules) {
            val fragment = SeriesMatcher.normalize(rule.title).split(' ').maxByOrNull { it.length } ?: continue
            val rows = epgDao.upcomingByTitle(rule.playlistId, fragment, now)
            val guide = rows.map { row ->
                val tag = epgDao.programmeTag(row.playlistId, row.remoteId, row.startMillis)
                GuideProgramme(row.playlistId, row.remoteId, row.title, tag?.episode, row.startMillis, row.stopMillis, tag?.isNew ?: false) to row
            }
            val scheduled = dao.pending().filter { it.playlistId == rule.playlistId }.map { it.toPlanned() }
            val airings = SeriesMatcher.newAirings(
                SeriesRule(rule.id, rule.title, rule.playlistId, rule.channelRemoteId, rule.newOnly),
                guide.map { it.first }, scheduled, now,
            )
            for (airing in airings) {
                val row = guide.first { it.first === airing }.second
                val existing = dao.find(rule.playlistId, airing.channelRemoteId, airing.startMillis)
                if (existing != null) continue
                dao.insert(
                    RecordingEntity(
                        playlistId = rule.playlistId, channelRemoteId = airing.channelRemoteId,
                        channelName = epgDao.channelName(rule.playlistId, airing.channelRemoteId) ?: airing.channelRemoteId,
                        title = row.title, episode = airing.episode, description = row.description,
                        startMillis = airing.startMillis, stopMillis = airing.stopMillis,
                        prePaddingMs = rule.prePaddingMs, postPaddingMs = rule.postPaddingMs,
                        state = RecordingState.SCHEDULED.name, filePath = null, storageId = rule.storageId,
                        seriesRuleId = rule.id, createdAt = now,
                    ),
                )
                added++
            }
        }
        if (added > 0) scheduler.sync(now = now)
        return added
    }

    private fun RecordingEntity.toModel() = Recording(
        id, playlistId, channelRemoteId, channelName, title, episode, description, startMillis, stopMillis,
        prePaddingMs, postPaddingMs, RecordingState.valueOf(state), filePath, storageId, bytes, recordedMs, error, seriesRuleId,
    )

    private fun SeriesRuleEntity.toModel() = SeriesRecordingRule(id, playlistId, title, channelRemoteId, newOnly)
}
