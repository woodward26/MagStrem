package com.magstrem.core.data.recording

import com.magstrem.core.data.corrected
import com.magstrem.core.data.widestMillis
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.recording.RecordingEngine.Companion.toPlanned
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.ProgrammeAroundRow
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
import com.magstrem.core.model.WordMatch
import com.magstrem.core.matching.StreamVariants
import com.magstrem.data.recording.AdBreakFinder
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
    private val taps: TapRegistry,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    internal var clock: () -> Long = System::currentTimeMillis
    var maxConcurrentPerPlaylist: (Long) -> Int = { 1 }

    fun observe(): Flow<List<Recording>> = dao.observeAll().map { rows -> rows.map { it.toModel() } }
    fun observeRules(): Flow<List<SeriesRecordingRule>> = dao.observeRules().map { rows -> rows.map { it.toModel() } }
    val activeIds: Flow<Set<Long>> get() = kotlinx.coroutines.flow.combine(engine.active, taps.active) { a, b -> a + b }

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

    /** Records [channel] from [start] for [minutes], exactly then: the viewer chose the times, so no padding is added. */
    suspend fun scheduleAt(channel: Channel, start: Long, minutes: Int): ScheduleResult = withContext(io) {
        scheduleInternal(channel.playlistId, channel.remoteId, channel.name, channel.name, null, null, start, start + minutes * 60_000L, null, padding = false)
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

    // ---- Recording from the live player's connection (no request of its own) ----

    sealed interface TapStart {
        data class Started(val session: TapSession) : TapStart
        data class Rejected(val reason: String) : TapStart
    }

    /**
     * Opens the file and the row for recording what [channel] plays now, from the player's connection: until the end
     * of [programme], or [minutes] without a guide. [onStopRequested] is called when the viewer stops it elsewhere
     * (Recordings screen). The caller attaches the session's sink to the player and calls [finishTap] when it ends.
     */
    suspend fun beginTap(channel: Channel, programme: EpgProgramme?, minutes: Int, onStopRequested: () -> Unit): TapStart = withContext(io) {
        val now = clock()
        val onNow = programme?.takeIf { it.stopMillis > now && it.startMillis <= now }
        val location = selectedStorage()
        val dir = File(location.path)
        dir.mkdirs()
        if (dir.usableSpace in 0 until MIN_FREE_BYTES) return@withContext TapStart.Rejected("Not enough free space on ${location.label} to record")
        val entity = RecordingEntity(
            playlistId = channel.playlistId, channelRemoteId = channel.remoteId, channelName = channel.name,
            title = onNow?.title ?: channel.name, episode = onNow?.episodeNumber, description = onNow?.description,
            startMillis = now, stopMillis = onNow?.stopMillis ?: (now + minutes * 60_000L), prePaddingMs = 0, postPaddingMs = 0,
            state = RecordingState.RECORDING.name, filePath = null, storageId = location.id, createdAt = now,
            mode = RecordingEntity.MODE_TAP,
        )
        val file = engine.newFile(entity)
        val measured = try {
            MeasuredTsOutput(java.io.BufferedOutputStream(java.io.FileOutputStream(file), 256 * 1024))
        } catch (e: java.io.IOException) {
            return@withContext TapStart.Rejected("The recording file could not be created on ${location.label}")
        }
        val id = dao.insert(entity.copy(filePath = file.absolutePath))
        taps.add(id, onStopRequested)
        TapStart.Started(TapSession(id, entity.title, now, entity.stopMillis, com.magstrem.core.playback.TapSink(measured), measured))
    }

    /** Saves how far a running tap recording got (size, duration) so the Recordings screen shows it growing. */
    suspend fun tapProgress(session: TapSession) = withContext(io) {
        if (!session.finished.get()) dao.progress(session.id, session.sink.bytesWritten, session.recordedMs)
    }

    /** Records how a tap recording ended; an incomplete file keeps what was written and says why. Idempotent. */
    suspend fun finishTap(session: TapSession, result: com.magstrem.core.playback.TapResult) = withContext(io) {
        if (!session.finished.compareAndSet(false, true)) return@withContext
        taps.remove(session.id)
        val current = dao.get(session.id) ?: return@withContext // deleted while recording
        val state = if (result.bytes > 0) RecordingState.COMPLETED else RecordingState.FAILED
        val error = result.error?.let { if (result.complete) it else "Incomplete: $it" } ?: if (result.bytes == 0L) "No data was received" else null
        dao.update(current.copy(state = state.name, bytes = result.bytes, recordedMs = session.recordedMs, error = error, stopMillis = minOf(current.stopMillis, clock())))
    }

    /** Ends a running recording now (keeps what was recorded) or cancels a scheduled one. */
    suspend fun stop(id: Long) = withContext(io) {
        val r = dao.get(id) ?: return@withContext
        if (r.mode == RecordingEntity.MODE_TAP && r.state == RecordingState.RECORDING.name) {
            // The player writing it finishes the file; with no player (an app restart), close the row here.
            if (!taps.requestStop(id)) dao.update(r.copy(state = (if (r.bytes > 0) RecordingState.COMPLETED else RecordingState.FAILED).name, error = INTERRUPTED))
            return@withContext
        }
        when (r.state) {
            RecordingState.SCHEDULED.name -> dao.setState(id, RecordingState.CANCELLED.name, null)
            RecordingState.RECORDING.name -> {
                dao.update(r.copy(stopMillis = minOf(r.stopMillis, clock()), postPaddingMs = 0))
                engine.stop(id)
            }
        }
        scheduler.sync(now = clock())
    }

    /**
     * Removes the recording and its file. One that a series rule made leaves a hidden CANCELLED row behind, so the
     * rule does not record the same episode again at its next repeat.
     */
    suspend fun delete(id: Long) = withContext(io) {
        val r = dao.get(id) ?: return@withContext
        val remember = r.seriesRuleId != null && r.state != RecordingState.FAILED.name
        // The row changes first: a job that is stopped now finds nothing to finish, and none is started for it.
        if (remember) dao.setState(id, RecordingState.CANCELLED.name, null) else dao.delete(id)
        taps.requestStop(id)
        engine.stop(id)
        if (remember) dao.update(r.copy(state = RecordingState.CANCELLED.name, filePath = null, bytes = 0, recordedMs = 0, error = null))
        r.filePath?.let { File(it).delete(); File(AdBreakFinder.sidecarPath(it)).delete() }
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

    /**
     * Records every programme of [playlistId] with [word] (a word or a few) in its title or episode title, on any
     * channel. Null when the word is too short to mean anything. The same word again returns the rule there is.
     */
    suspend fun addWordRule(playlistId: Long, word: String): SeriesRecordingRule? = withContext(io) {
        if (!isUsableWord(word)) return@withContext null
        val rule = dao.findWordRule(playlistId, word.trim()) ?: wordRule(playlistId, word).let { it.copy(id = dao.insertRule(it)) }
        applyRules(listOf(rule))
        rule.toModel()
    }

    /** What [addWordRule] would record from the current guide, soonest first; nothing is saved. */
    suspend fun wordMatches(playlistId: Long, word: String): List<WordMatch> = withContext(io) {
        if (!isUsableWord(word)) return@withContext emptyList()
        airingsFor(wordRule(playlistId, word), clock()).map { (airing, row) ->
            WordMatch(row.title, row.subTitle, epgDao.channelName(playlistId, airing.channelRemoteId) ?: airing.channelRemoteId, airing.startMillis, airing.stopMillis)
        }
    }

    private suspend fun wordRule(playlistId: Long, word: String): SeriesRuleEntity {
        val s = settings.current()
        return SeriesRuleEntity(
            playlistId = playlistId, title = word.trim(), channelRemoteId = null, newOnly = false,
            prePaddingMs = s.recordingPrePaddingMinutes * 60_000L, postPaddingMs = s.recordingPostPaddingMinutes * 60_000L,
            storageId = selectedStorage().id, createdAt = clock(), kind = SeriesRuleEntity.KIND_WORD,
        )
    }

    /** "F1" is a word; a single letter or only punctuation would match far too much or nothing. */
    private fun isUsableWord(word: String) = SeriesMatcher.normalize(word).length >= 2

    suspend fun removeSeriesRule(id: Long) = withContext(io) {
        dao.deletePlansForRule(id)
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
            for ((airing, row) in airingsFor(rule, now)) {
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

    /** The airings in the guide that [rule] has still to schedule, with their guide rows. */
    private suspend fun airingsFor(rule: SeriesRuleEntity, now: Long): List<Pair<GuideProgramme, ProgrammeAroundRow>> {
        val byWord = rule.kind == SeriesRuleEntity.KIND_WORD
        val fragment = SeriesMatcher.normalize(rule.title).split(' ').maxByOrNull { it.length } ?: return emptyList()
        // Guide times corrected by the viewer (the playlist's or channel's offset), so recordings start on time.
        val fixes = settings.current().guideFixes
        val rows = epgDao.upcomingByTitle(rule.playlistId, fragment, now - fixes.widestMillis())
            .map { it.corrected(fixes) }.filter { it.startMillis > now }
        val guide = rows.map { row ->
            val tag = epgDao.programmeTag(row.playlistId, row.remoteId, row.startMillis)
            GuideProgramme(row.playlistId, row.remoteId, row.title, tag?.episode, row.startMillis, row.stopMillis, tag?.isNew ?: false, row.subTitle) to row
        }
        // The same programme on several versions of a channel is recorded once: from the best one by name.
        val quality = if (byWord) rows.map { it.remoteId }.distinct().associateWith { StreamVariants.traits(epgDao.channelName(rule.playlistId, it).orEmpty()).quality.rank } else emptyMap()
        val ordered = if (byWord) guide.sortedByDescending { quality[it.first.channelRemoteId] ?: 0 } else guide
        val airings = SeriesMatcher.newAirings(
            SeriesRule(rule.id, rule.title, rule.playlistId, rule.channelRemoteId, rule.newOnly, byWord, rule.prePaddingMs, rule.postPaddingMs),
            ordered.map { it.first }, dao.settled(rule.playlistId).map { it.toPlanned() }, now,
            busy = if (byWord) dao.pending().map { it.toPlanned() } else emptyList(),
            maxAtOnce = if (byWord) maxConcurrentPerPlaylist(rule.playlistId) else Int.MAX_VALUE,
        )
        return airings.map { a -> ordered.first { it.first === a } }
            .filter { (a, _) -> dao.find(rule.playlistId, a.channelRemoteId, a.startMillis) == null }
    }

    private fun RecordingEntity.toModel() = Recording(
        id, playlistId, channelRemoteId, channelName, title, episode, description, startMillis, stopMillis,
        prePaddingMs, postPaddingMs, RecordingState.valueOf(state), filePath, storageId, bytes, recordedMs, error, seriesRuleId,
    )

    private fun SeriesRuleEntity.toModel() = SeriesRecordingRule(id, playlistId, title, channelRemoteId, newOnly, kind == SeriesRuleEntity.KIND_WORD)

    companion object {
        private const val MIN_FREE_BYTES = 200L * 1024 * 1024
        const val INTERRUPTED = "Interrupted: the app was stopped during the recording"
    }
}
