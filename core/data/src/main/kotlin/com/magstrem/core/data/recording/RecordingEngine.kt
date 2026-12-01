package com.magstrem.core.data.recording

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.di.DEFAULT_USER_AGENT
import com.magstrem.core.data.forStreaming
import com.magstrem.core.database.RecordingDao
import com.magstrem.core.database.RecordingEntity
import com.magstrem.core.model.RecordingState
import com.magstrem.data.recording.PlannedRecording
import com.magstrem.data.recording.RecordingPlanner
import com.magstrem.data.recording.StreamRecorder
import com.magstrem.data.recording.TsPacketAligner
import com.magstrem.data.recording.TsSegmenter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs DVR jobs. [tick] is called by the foreground [RecordingService]: it starts recordings whose padded
 * window has begun and stops ones whose window ended or that were cancelled/deleted.
 *
 * Each job keeps one upstream connection and appends the raw MPEG-TS bytes to a file. Dropped connections are
 * retried (with backoff) until the window ends, appending to the same file: MPEG-TS can be concatenated, so a
 * reconnect leaves a short gap rather than a broken file. A job interrupted by process death is picked up
 * the same way on the next tick (state RECORDING, file path already set).
 *
 * The recorded duration is measured from the stream's own PTS through [TsSegmenter], not wall time.
 */
@Singleton
class RecordingEngine @Inject constructor(
    private val dao: RecordingDao,
    private val channels: ChannelRepository,
    baseHttp: OkHttpClient,
    private val storage: StorageLocations,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    /** Looks finished recordings over for ad breaks (null in tests that do not need it). */
    private val adBreaks: AdBreakRepository? = null,
) {
    private val http = baseHttp.forStreaming() // a recording is one call lasting the whole programme
    internal var clock: () -> Long = System::currentTimeMillis
    internal var retryDelayMs = 5_000L
    internal var progressIntervalMs = 5_000L

    private class Handle(@Volatile var until: Long) {
        @Volatile var stopped = false
        @Volatile var stopReason: String? = null
        @Volatile var recorder: StreamRecorder? = null
        @Volatile var call: Call? = null
        var job: Job? = null
        fun stop(reason: String? = null) {
            if (reason != null && stopReason == null) stopReason = reason
            stopped = true
            recorder?.stop()
            call?.cancel()
        }
    }

    private val running = ConcurrentHashMap<Long, Handle>()
    private val _active = MutableStateFlow<Set<Long>>(emptySet())
    /** Ids of recordings currently being written. */
    val active: StateFlow<Set<Long>> = _active.asStateFlow()

    /** Starts due recordings, stops finished ones; returns the next time something has to happen. */
    suspend fun tick(scope: CoroutineScope): Long? = withContext(io) {
        val now = clock()
        val pending = dao.pending()
        val planned = pending.map { it.toPlanned() }
        val due = RecordingPlanner.due(planned, now).mapTo(HashSet()) { it.id }

        for ((id, handle) in running) {
            val row = pending.firstOrNull { it.id == id }
            if (row == null || id !in due) handle.stop() else handle.until = row.stopMillis + row.postPaddingMs
        }
        for (row in pending) {
            if (row.id in due && !running.containsKey(row.id)) start(scope, row)
            // RECORDING rows whose window passed while the app was dead: finalise them.
            if (row.id !in due && !running.containsKey(row.id) && row.state == RecordingState.RECORDING.name && now >= row.stopMillis + row.postPaddingMs) {
                finalize(row.id, row.bytes, row.recordedMs, "Interrupted: the app was stopped during the recording")
            }
        }
        RecordingPlanner.nextWake(planned, now)
    }

    /** Stops one job and waits until its file is closed (before the file is deleted, for example). */
    suspend fun stop(id: Long) {
        val handle = running[id] ?: return
        handle.stop()
        handle.job?.join()
    }

    /** Stops everything (service timeout or shutdown). */
    suspend fun stopAll(reason: String) {
        val handles = running.values.toList()
        handles.forEach { it.stop(reason) }
        handles.forEach { it.job?.join() }
    }

    private fun start(scope: CoroutineScope, row: RecordingEntity) {
        val handle = Handle(row.stopMillis + row.postPaddingMs)
        running[row.id] = handle
        _active.update { it + row.id }
        handle.job = scope.launch(io) {
            var bytes = row.bytes
            var recordedMs = row.recordedMs
            var lastError: String? = null
            try {
                val file = row.filePath?.let(::File) ?: newFile(row)
                file.parentFile?.mkdirs()
                dao.update(row.copy(state = RecordingState.RECORDING.name, filePath = file.absolutePath, error = null))
                BufferedOutputStream(FileOutputStream(file, true), 256 * 1024).use { out ->
                    var lastProgress = 0L
                    while (isActive && !handle.stopped && clock() < handle.until) {
                        try {
                            val request = channels.playbackRequest(row.playlistId, row.channelRemoteId)
                            val path = request.url.substringBefore('?').lowercase()
                            if (path.endsWith(".m3u8") || path.endsWith(".mpd") || !request.url.startsWith("http")) {
                                lastError = UNSUPPORTED
                                break
                            }
                            val req = Request.Builder().url(request.url).header("User-Agent", request.userAgent ?: DEFAULT_USER_AGENT)
                                .apply { request.headers.forEach { (k, v) -> header(k, v) } }.build()
                            val call = http.newCall(req)
                            handle.call = call
                            call.execute().use { response ->
                                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                                val type = response.header("Content-Type").orEmpty().lowercase()
                                if (type.contains("mpegurl") || type.contains("dash+xml")) {
                                    lastError = UNSUPPORTED
                                    return@use
                                }
                                val segmenter = TsSegmenter(10_000) { seg -> recordedMs += seg.durationMs }
                                val recorder = StreamRecorder()
                                handle.recorder = recorder
                                if (handle.stopped) recorder.stop()
                                // Whole packets only, so a reconnect appended to the file starts on a packet boundary.
                                val aligner = TsPacketAligner { b, off, len ->
                                    out.write(b, off, len)
                                    segmenter.feed(b, off, len)
                                    bytes += len
                                }
                                recorder.copy(response.body.byteStream()) { b, n ->
                                    aligner.feed(b, 0, n)
                                    val now = clock()
                                    if (now >= handle.until) recorder.stop()
                                    if (now - lastProgress >= progressIntervalMs) {
                                        lastProgress = now
                                        out.flush()
                                        if (file.usableSpace < MIN_FREE_BYTES) handle.stop("Storage is full")
                                        kotlinx.coroutines.runBlocking { dao.progress(row.id, bytes, recordedMs) }
                                    }
                                }
                                segmenter.finish()
                                lastError = null
                            }
                            if (lastError == UNSUPPORTED) break
                        } catch (e: com.magstrem.core.data.PlaybackUnavailableException) {
                            lastError = e.message
                            break
                        } catch (e: Exception) {
                            if (handle.stopped) break
                            lastError = Redaction.text(e.message ?: e.javaClass.simpleName)
                            Log.w(TAG, "recording ${row.id}: $lastError; retrying")
                        }
                        // Upstream ended or dropped before the window closed: reconnect after a pause.
                        if (!handle.stopped && clock() < handle.until) delay(retryDelayMs)
                    }
                }
            } catch (e: Exception) {
                lastError = Redaction.text(e.message ?: e.javaClass.simpleName)
            } finally {
                withContext(NonCancellable) {
                    finalize(row.id, bytes, recordedMs, handle.stopReason ?: lastError)
                    running.remove(row.id)
                    _active.update { it - row.id }
                }
            }
        }
    }

    private suspend fun finalize(id: Long, bytes: Long, recordedMs: Long, error: String?) {
        val current = dao.get(id) ?: return // deleted while recording
        val state = when {
            current.state == RecordingState.CANCELLED.name -> RecordingState.CANCELLED
            bytes > 0 -> RecordingState.COMPLETED
            else -> RecordingState.FAILED
        }
        val message = if (state == RecordingState.FAILED) error ?: "No data was received" else error
        dao.update(current.copy(state = state.name, bytes = bytes, recordedMs = recordedMs, error = message))
        if (state == RecordingState.COMPLETED) adBreaks?.scanLater(id)
    }

    internal fun newFile(row: RecordingEntity): File {
        val dir = File(storage.byId(row.storageId).path)
        val name = RecordingPlanner.fileName(row.startMillis, row.channelName, row.title, TimeZone.getDefault().getOffset(row.startMillis).toLong())
        var file = File(dir, name)
        var n = 2
        while (file.exists()) file = File(dir, name.removeSuffix(".ts") + " ($n).ts").also { n++ }
        return file
    }

    companion object {
        private const val TAG = "MagDvr"
        const val UNSUPPORTED = "Recording needs a direct MPEG-TS stream; this channel is HLS/DASH"
        private const val MIN_FREE_BYTES = 200L * 1024 * 1024

        fun RecordingEntity.toPlanned() = PlannedRecording(id, playlistId, channelRemoteId, startMillis, stopMillis, prePaddingMs, postPaddingMs, episode)
    }
}
