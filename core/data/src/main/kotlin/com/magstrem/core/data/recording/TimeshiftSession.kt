package com.magstrem.core.data.recording

import android.util.Log
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.forStreaming
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.data.recording.HlsRing
import com.magstrem.data.recording.StreamRecorder
import com.magstrem.data.recording.TsSegmenter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject

sealed interface TimeshiftState {
    data object Off : TimeshiftState
    data class Buffering(val playlist: File, val bufferedMs: Long, val bytes: Long) : TimeshiftState
    data class Failed(val message: String) : TimeshiftState
    /** The upstream stream ended or does not support timeshift (not MPEG-TS). */
    data class Unavailable(val reason: String) : TimeshiftState
}

/**
 * Timeshift for one live channel: downloads the MPEG-TS stream on its own connection, segments it into
 * a rolling local HLS window, and exposes the local playlist for the player. Pause/rewind then work on
 * the local playlist while the ring keeps filling at the live edge.
 *
 * Only raw MPEG-TS (.ts / video/MP2T) is supported; HLS/DASH upstreams already allow seeking within their
 * own window and are reported [TimeshiftState.Unavailable]. Opening a second connection may count against
 * a provider's connection limit: the player switches the main playback to the local playlist so only this
 * connection stays open upstream.
 */
class TimeshiftSession @Inject constructor(
    baseHttp: OkHttpClient,
    private val storage: StorageLocations,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val http = baseHttp.forStreaming() // the timeshift download runs for hours
    private val _state = MutableStateFlow<TimeshiftState>(TimeshiftState.Off)
    val state: StateFlow<TimeshiftState> = _state.asStateFlow()
    private var job: Job? = null
    private var recorder: StreamRecorder? = null
    private var ring: HlsRing? = null

    fun start(scope: CoroutineScope, request: PlaybackRequest, minutes: Int) {
        stop()
        if (minutes <= 0) return
        val path = request.url.substringBefore('?').lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") || !request.url.startsWith("http")) {
            _state.value = TimeshiftState.Unavailable("Timeshift needs a direct MPEG-TS stream")
            return
        }
        val dir = File(storage.timeshiftDir(), "ch${request.channelId}")
        val free = runCatching { android.os.StatFs(storage.timeshiftDir().apply { mkdirs() }.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        // Leave 1 GB free; a 120-minute window at 8 Mbit/s is about 7 GB, so the byte cap usually binds first.
        val byteBudget = (free - 1_000_000_000L).coerceAtLeast(200_000_000L)
        val r = HlsRing(dir, minutes * 60_000L, byteBudget)
        ring = r
        val rec = StreamRecorder()
        recorder = rec
        job = scope.launch(io) {
            try {
                val req = Request.Builder().url(request.url).header("User-Agent", com.magstrem.core.common.HttpIdentity.forRequest(request.userAgent))
                    .apply { request.headers.forEach { (k, v) -> header(k, v) } }.build()
                http.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) { _state.value = TimeshiftState.Failed("HTTP ${response.code}"); return@launch }
                    val type = response.header("Content-Type").orEmpty().lowercase()
                    if (type.contains("mpegurl") || type.contains("dash+xml") || response.isPlaylist()) { _state.value = TimeshiftState.Unavailable("Timeshift needs a direct MPEG-TS stream"); return@launch }
                    val segmenter = TsSegmenter(2_000) { seg ->
                        r.add(seg)
                        _state.value = TimeshiftState.Buffering(r.playlist, r.durationMs, r.bytes)
                    }
                    val ended = rec.copy(response.body.byteStream()) { buf, n -> segmenter.feed(buf, 0, n) }
                    segmenter.finish()
                    r.end()
                    if (ended && !rec.isStopped) _state.value = TimeshiftState.Unavailable("The live stream ended")
                }
            } catch (e: Exception) {
                if (!rec.isStopped) {
                    Log.w(TAG, "timeshift stopped: ${Redaction.text(e.message)}")
                    _state.value = TimeshiftState.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    /** Local HLS playlist to play from, once at least a few seconds are buffered. */
    fun playableRequest(original: PlaybackRequest): PlaybackRequest? {
        val s = _state.value as? TimeshiftState.Buffering ?: return null
        if (s.bufferedMs < 6_000) return null
        return original.copy(url = s.playlist.toURI().toString(), headers = emptyMap(), isLive = true)
    }

    fun stop() {
        recorder?.stop()
        job?.cancel()
        job = null
        ring?.clear()
        ring = null
        _state.value = TimeshiftState.Off
    }

    private companion object { const val TAG = "MagTimeshift" }
}
