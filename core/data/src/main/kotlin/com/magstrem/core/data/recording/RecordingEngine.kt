package com.magstrem.core.data.recording

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.forStreaming
import com.magstrem.core.database.RecordingDao
import com.magstrem.core.database.RecordingEntity
import com.magstrem.core.model.RecordingState
import com.magstrem.data.recording.HlsRing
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

    private class Handle(@Volatile var until: Long, val playlistId: Long, val remoteId: String) {
        /** A viewer watching this channel from this recording's connection (see [share]). */
        @Volatile var mirror: Mirror? = null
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

    /**
     * The recording's stream, also cut into a rolling local HLS window for the live player. It starts with the
     * last [SEED_MS] already in the file, so there is a picture at once, and then follows every packet the
     * recording receives. Fed on the recording's own thread, in order; closed by the viewer or when the
     * recording ends.
     */
    private class Mirror(val watch: SharedWatch, dir: File, windowMs: Long) {
        private val ring = HlsRing(dir, windowMs, MIRROR_MAX_BYTES)
        private val segmenter = TsSegmenter(2_000) { seg ->
            ring.add(seg)
            watch.state.value = SharedWatchState.Ready(ring.durationMs)
        }
        @Volatile var seeded = false
        private var closed = false

        @Synchronized fun feed(b: ByteArray, off: Int, len: Int) {
            if (!closed) runCatching { segmenter.feed(b, off, len) }
        }

        /** The last [SEED_MS] of [file] (whole packets: the file only ever holds whole ones), as a start. */
        fun seed(file: File, bytes: Long, recordedMs: Long) {
            seeded = true
            val length = file.length() - file.length() % TS_PACKET
            if (length <= 0) return
            val want = if (recordedMs > 0) bytes * SEED_MS / recordedMs else SEED_MIN_BYTES
            val tail = (want.coerceIn(SEED_MIN_BYTES, SEED_MAX_BYTES).coerceAtMost(length) / TS_PACKET) * TS_PACKET
            runCatching {
                java.io.RandomAccessFile(file, "r").use { raf ->
                    raf.seek(length - tail)
                    val buf = ByteArray(256 * 1024)
                    var left = tail
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        feed(buf, 0, n)
                        left -= n
                    }
                }
            }
        }

        @Synchronized fun end() {
            if (closed) return
            runCatching { segmenter.finish(); ring.end() }
            watch.state.value = SharedWatchState.Ended
        }

        @Synchronized fun close() {
            closed = true
            ring.clear()
            if (watch.state.value !is SharedWatchState.Ended) watch.state.value = SharedWatchState.Ended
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

    /**
     * Watching a channel this engine is recording right now: rather than a second provider connection, the player
     * plays a local live window fed from the recording's connection ([SharedWatch.playlist], once
     * [SharedWatchState.Ready]). Null when the channel is not being recorded. [windowMs]: how far back the viewer
     * can rewind. Hand it back with [unshare] when the player leaves the channel.
     */
    fun share(playlistId: Long, remoteId: String, windowMs: Long): SharedWatch? {
        val (id, handle) = running.entries.firstOrNull { (_, h) -> h.playlistId == playlistId && h.remoteId == remoteId && !h.stopped }
            ?.let { it.key to it.value } ?: return null
        synchronized(handle) {
            handle.mirror?.let { old -> old.close(); handle.mirror = null }
            val dir = File(storage.timeshiftDir(), "rec$id")
            val watch = SharedWatch(id, File(dir, "live.m3u8"))
            handle.mirror = Mirror(watch, dir, windowMs.coerceAtLeast(MIN_MIRROR_WINDOW_MS))
            return watch
        }
    }

    /** The viewer left the channel: stop cutting the recording into the local window and delete it. */
    fun unshare(watch: SharedWatch) {
        val handle = running[watch.recordingId]
        if (handle != null) synchronized(handle) {
            handle.mirror?.takeIf { it.watch === watch }?.let { it.close(); handle.mirror = null }
        }
        // The recording finished already (its window was left to play out): delete what is left of it.
        if (handle == null) runCatching { watch.playlist.parentFile?.listFiles()?.forEach { it.delete() } }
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
        val handle = Handle(row.stopMillis + row.postPaddingMs, row.playlistId, row.channelRemoteId)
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
                            val req = Request.Builder().url(request.url).header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(request.userAgent))
                                .apply { request.headers.forEach { (k, v) -> header(k, v) } }.build()
                            val call = http.newCall(req)
                            handle.call = call
                            call.execute().use { response ->
                                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                                val type = response.header("Content-Type").orEmpty().lowercase()
                                if (type.contains("mpegurl") || type.contains("dash+xml") || response.isPlaylist()) {
                                    lastError = UNSUPPORTED
                                    return@use
                                }
                                val segmenter = TsSegmenter(10_000) { seg -> recordedMs += seg.durationMs }
                                val recorder = StreamRecorder()
                                handle.recorder = recorder
                                if (handle.stopped) recorder.stop()
                                // Whole packets only, so a reconnect appended to the file starts on a packet boundary.
                                val aligner = TsPacketAligner { b, off, len ->
                                    // A viewer just asked to watch: start their window from what is already in the file.
                                    handle.mirror?.takeIf { !it.seeded }?.let { m -> out.flush(); m.seed(file, bytes, recordedMs) }
                                    out.write(b, off, len)
                                    segmenter.feed(b, off, len)
                                    handle.mirror?.feed(b, off, len)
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
                    // A viewer watching from this recording goes back to the provider (its window plays out first).
                    synchronized(handle) { handle.mirror?.end() }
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
        private const val TS_PACKET = 188L
        /** How much of the recording a viewer's window starts with. */
        private const val SEED_MS = 30_000L
        private const val SEED_MIN_BYTES = 1L * 1024 * 1024
        private const val SEED_MAX_BYTES = 48L * 1024 * 1024
        private const val MIN_MIRROR_WINDOW_MS = 60_000L
        private const val MIRROR_MAX_BYTES = 4L * 1024 * 1024 * 1024

        fun RecordingEntity.toPlanned() = PlannedRecording(id, playlistId, channelRemoteId, startMillis, stopMillis, prePaddingMs, postPaddingMs, episode, title)
    }
}

/** What a [SharedWatch] can be played from yet. */
sealed interface SharedWatchState {
    /** Waiting for the recording's first packets. */
    data object Starting : SharedWatchState
    /** [bufferedMs] of the channel are in the local window. */
    data class Ready(val bufferedMs: Long) : SharedWatchState
    /** The recording finished (or the watch was handed back): play the channel from the provider again. */
    data object Ended : SharedWatchState
}

/** A channel watched from the connection of a recording in progress (see [RecordingEngine.share]). */
class SharedWatch internal constructor(val recordingId: Long, val playlist: File) {
    internal val state = MutableStateFlow<SharedWatchState>(SharedWatchState.Starting)
    val status: StateFlow<SharedWatchState> = state.asStateFlow()
}

/** An HLS or DASH playlist whose address and content type do not say so. Reads ahead without consuming. */
internal fun okhttp3.Response.isPlaylist(): Boolean {
    val source = body.source()
    // Text may arrive in pieces and ends by itself, so it can be waited for; a stream of video starts with neither.
    if (source.request(1) && (source.buffer[0].toInt() and 0xFF).toChar() in "#<\u00EF \r\n") source.request(com.magstrem.core.playback.StreamHead.BYTES.toLong())
    val head = source.peek().readByteArray(minOf(source.buffer.size, com.magstrem.core.playback.StreamHead.BYTES.toLong()))
    return com.magstrem.core.playback.StreamHead.kindOf(head) != null
}
