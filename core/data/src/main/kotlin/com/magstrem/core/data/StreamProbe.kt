package com.magstrem.core.data

import android.os.SystemClock
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.PlaybackGate
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.di.DEFAULT_USER_AGENT
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class ProbeResult(val reachable: Boolean, val latencyMs: Int?, val httpCode: Int?, val error: String?)

/** A channel is looked at again by the background check after a day. */
const val SAMPLE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

data class ProbeProgress(val done: Int, val total: Int, val reachable: Int)

/**
 * User-triggered stream reachability check.
 *
 * Measures time to first byte of the stream (or HLS playlist) and the HTTP status. It does NOT decode
 * video, so it cannot know resolution or frame rate; those come from real playback. Probes run one at
 * a time, wait while a player is open, and stop at the first body byte, keeping provider connection
 * usage minimal.
 */
@Singleton
class StreamProbe @Inject constructor(
    http: OkHttpClient,
    private val channels: ChannelRepository,
    private val health: StreamHealthRepository,
    private val gate: PlaybackGate,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val client = http.newBuilder()
        .callTimeout(10, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun probeAll(channelIds: List<Long>, onProgress: (ProbeProgress) -> Unit = {}) = withContext(io) {
        var ok = 0
        channelIds.forEachIndexed { i, id ->
            gate.isPlaying.first { it == 0 }
            currentCoroutineContext().ensureActive()
            val channel = channels.channel(id) ?: return@forEachIndexed
            val result = runCatching { probe(id) }.getOrElse { ProbeResult(false, null, null, Redaction.text(it.message)) }
            health.recordProbe(channel.playlistId, channel.remoteId, result.reachable, result.latencyMs, result.httpCode, result.error)
            if (result.reachable) ok++
            onProgress(ProbeProgress(i + 1, channelIds.size, ok))
        }
    }

    /**
     * The opt-in background check: looks at up to [limit] channels not checked for [maxAge], oldest first. A stream
     * that fails is tried once more after the others, and only marked offline when that fails too, so one bad
     * moment on the provider's side does not hide a channel. Stops as soon as anything starts playing.
     * Returns how many were checked.
     */
    suspend fun sample(limit: Int, maxAge: Long = SAMPLE_MAX_AGE_MS, retryDelayMs: Long = 20_000): Int = withContext(io) {
        val ids = channels.dueForCheck(System.currentTimeMillis() - maxAge, limit)
        val failed = mutableListOf<Long>()
        var checked = 0
        suspend fun check(id: Long, record: (ProbeResult) -> Boolean): Boolean {
            if (gate.isPlaying.value != 0) return false
            currentCoroutineContext().ensureActive()
            val channel = channels.channel(id) ?: return true
            val result = runCatching { probe(id) }.getOrElse { ProbeResult(false, null, null, Redaction.text(it.message)) }
            if (record(result)) health.recordProbe(channel.playlistId, channel.remoteId, result.reachable, result.latencyMs, result.httpCode, result.error)
            return true
        }
        for (id in ids) {
            if (!check(id) { r -> if (!r.reachable) failed += id; r.reachable }) return@withContext checked
            checked++
        }
        if (failed.isNotEmpty()) kotlinx.coroutines.delay(retryDelayMs)
        for (id in failed) if (!check(id) { true }) break
        checked
    }

    internal suspend fun probe(channelId: Long): ProbeResult {
        // Nothing is shown, so a parental lock does not stop the check (it would read as a dead stream).
        val request = channels.playbackRequest(channelId, enforceLocks = false)
        val builder = Request.Builder().url(request.url).header("User-Agent", request.userAgent ?: DEFAULT_USER_AGENT)
        request.headers.forEach { (k, v) -> builder.header(k, v) }
        val started = SystemClock.elapsedRealtime()
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) return ProbeResult(false, null, response.code, "HTTP ${response.code}")
            val source = response.body.source()
            val isHls = request.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                response.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true)
            if (!source.request(1)) return ProbeResult(false, null, response.code, "Empty response")
            val ttfb = (SystemClock.elapsedRealtime() - started).toInt()
            if (isHls) {
                val head = source.peek().readUtf8(minOf(source.buffer.size, 64)).trimStart('\uFEFF', ' ', '\n', '\r')
                if (!head.startsWith("#EXTM3U")) return ProbeResult(false, ttfb, response.code, "Not an HLS playlist")
            }
            return ProbeResult(true, ttfb, response.code, null)
        }
    }
}
