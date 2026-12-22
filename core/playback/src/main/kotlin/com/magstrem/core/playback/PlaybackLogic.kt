package com.magstrem.core.playback

import com.magstrem.core.model.StreamQuality
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.tanh

/** A display mode as Android reports it (Display.Mode), reduced to what the chooser needs. */
data class DisplayMode(val id: Int, val width: Int, val height: Int, val refreshHz: Float)

/**
 * Refresh-rate matching: picks a mode at the current resolution whose refresh rate is a whole multiple of
 * the video frame rate (24p film on a 24/48 Hz mode, 25/50 fps broadcast on 50 Hz, 29.97 on 59.94 Hz).
 * 23.976 and 24 are different rates (0.1 %); a mismatch shows as a judder every ~40 s, so the tolerance is
 * tight. Returns null when the current mode already fits or nothing better exists.
 */
object DisplayModeChooser {
    private const val TOLERANCE = 0.0005

    fun fits(refreshHz: Float, fps: Float): Boolean {
        if (fps <= 0f || refreshHz <= 0f) return false
        val ratio = refreshHz / fps
        val k = ratio.roundToInt()
        return k >= 1 && abs(ratio - k) / k < TOLERANCE
    }

    /**
     * [only5060]: consider just the 50 Hz and 60 Hz (59.94) modes, so 25/50 fps video moves the TV to 50 Hz and
     * 30/60 fps to 60 Hz, while film rates (23.976/24) never cause a switch. Fewer black flashes on slow TVs.
     */
    fun choose(modes: List<DisplayMode>, current: DisplayMode, videoFps: Float, only5060: Boolean = false): DisplayMode? {
        if (videoFps < 10f || fits(current.refreshHz, videoFps)) return null
        return modes
            .filter { it.width == current.width && it.height == current.height && fits(it.refreshHz, videoFps) }
            .filter { !only5060 || is5060(it.refreshHz) }
            .minByOrNull { (it.refreshHz / videoFps).roundToInt() } // the exact rate before its multiples
    }

    private fun is5060(hz: Float) = abs(hz - 50f) < 0.1f || abs(hz - 59.94f) < 0.1f || abs(hz - 60f) < 0.1f
}

/** Volume boost for quiet streams: linear gain with a soft knee so peaks round off instead of clipping. */
object Gain {
    fun dbToLinear(db: Float): Float = Math.pow(10.0, db / 20.0).toFloat()

    /** Identity below 0.8 full scale, then compresses smoothly towards (never past) 1.0. */
    fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        return sign(x) * (KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE)))
    }

    fun pcm16(sample: Short, gain: Float): Short =
        (softClip(sample / 32768f * gain) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()

    fun float(sample: Float, gain: Float): Float = softClip(sample * gain)

    private const val KNEE = 0.8f
}

/**
 * Sound but no picture: a live stream that plays (its sound runs) with a video track selected and a surface to draw
 * on, but has drawn no frame [graceMs] after it started playing, is re-opened once per channel change. Some relays
 * start the video late or send a broken first segment; one fresh connection usually brings the picture. A second
 * failure is left alone (the channel may really be radio-like, or the TV cannot decode it).
 */
class NoPictureCheck(private val graceMs: Long = 8_000) {
    private var playingSince: Long? = null
    var retried = false
        private set

    /** A new channel: one retry available again. */
    fun onTune() { playingSince = null; retried = false }

    /** The stream was opened again (for any reason): wait the full time again. */
    fun onReopen() { playingSince = null }

    /** One sample a second; true once, when the stream should be opened again. */
    fun sample(now: Long, playing: Boolean, videoSelected: Boolean, canDraw: Boolean, drewFrame: Boolean): Boolean {
        if (!playing || !videoSelected || !canDraw || drewFrame) { playingSince = null; return false }
        val since = playingSince ?: now.also { playingSince = it }
        if (retried || now - since < graceMs) return false
        retried = true
        playingSince = null
        return true
    }
}

/**
 * The picture of a live channel stops while its sound goes on, so the position keeps moving and [StallWatchdog] sees
 * nothing: a decoder that gave up quietly, or a feed that lost its video. After [frozenMs] without a new frame the
 * channel is opened again, at most [maxRecoveries] times until the picture has moved for a minute.
 *
 * Only a picture that had moved for [steadyMs] can freeze: a radio channel that shows a cover sends a frame now and then.
 */
class FrozenPictureCheck(private val frozenMs: Long = 10_000, private val steadyMs: Long = 10_000, private val maxRecoveries: Int = 2) {
    private var lastFrames = -1
    private var movingSince: Long? = null
    private var lastMoveAt = 0L
    private var recoveries = 0

    /** A new channel: all tries available again. */
    fun onTune() { onReopen(); recoveries = 0 }

    /** The stream was opened again (for any reason): the picture has to move steadily again first. */
    fun onReopen() { movingSince = null; lastFrames = -1 }

    /** One sample a second with the [frames] drawn so far; true when the channel should be opened again. */
    fun sample(now: Long, playing: Boolean, canDraw: Boolean, frames: Int): Boolean {
        if (!playing || !canDraw) { onReopen(); return false }
        if (frames != lastFrames) {
            // A gap in between: the picture was not moving steadily, the count starts here.
            if (movingSince == null || now - lastMoveAt > GAP_MS) movingSince = now
            lastFrames = frames
            lastMoveAt = now
            if (now - (movingSince ?: now) >= SETTLED_MS) recoveries = 0
            return false
        }
        val since = movingSince ?: return false
        if (lastMoveAt - since < steadyMs || now - lastMoveAt < frozenMs || recoveries >= maxRecoveries) return false
        recoveries++
        onReopen()
        return true
    }

    private companion object {
        const val GAP_MS = 2_500L
        const val SETTLED_MS = 60_000L
    }
}

/**
 * Detects playback that is stuck although nothing failed: buffering that never ends (a stalled CDN connection, a
 * server that stopped sending), or a live stream whose picture and sound freeze while the player still says it
 * plays (its position stands still). After [stallMs] buffering, or [frozenMs] frozen, the player should re-open
 * the stream; at most [maxRecoveries] times until playback runs normally again.
 */
class StallWatchdog(private val stallMs: Long = 12_000, private val maxRecoveries: Int = 3, private val frozenMs: Long = 8_000) {
    private var bufferingSince: Long? = null
    private var frozenSince: Long? = null
    private var lastPosition: Long? = null
    private var lastSampleAt: Long? = null
    var recoveries = 0
        private set

    /** Whether the last recovery [shouldRecover] asked for was for a frozen picture (else for buffering). */
    var lastWasFrozen = false
        private set

    fun onBuffering(now: Long) {
        if (bufferingSince == null) bufferingSince = now
        clearFrozen()
    }

    /** Playing, position not watched (on-demand, or a caller without one). */
    fun onPlaying() {
        bufferingSince = null
        clearFrozen()
        recoveries = 0
    }

    /**
     * Playing at [positionMs]. A position that moves is normal playback (the recovery count starts again); one that
     * stands still since the previous sample counts as frozen from that sample on.
     */
    fun onPlayingAt(now: Long, positionMs: Long) {
        bufferingSince = null
        val previous = lastPosition
        val previousAt = lastSampleAt
        lastPosition = positionMs
        lastSampleAt = now
        if (previous == null) {
            frozenSince = null // first sample (after a start or a re-open): nothing to compare yet
        } else if (positionMs != previous) {
            frozenSince = null
            recoveries = 0
        } else if (frozenSince == null) {
            frozenSince = previousAt ?: now
        }
    }

    fun onIdle() {
        bufferingSince = null
        clearFrozen()
    }

    /** True once per stall period; the caller then re-prepares the source. */
    fun shouldRecover(now: Long): Boolean {
        val buffering = bufferingSince
        val frozen = frozenSince
        val due = when {
            buffering != null -> now - buffering >= stallMs
            frozen != null -> now - frozen >= frozenMs
            else -> false
        }
        if (!due || recoveries >= maxRecoveries) return false
        recoveries++
        lastWasFrozen = buffering == null
        if (buffering != null) bufferingSince = now
        clearFrozen()
        return true
    }

    private fun clearFrozen() {
        frozenSince = null
        lastPosition = null
        lastSampleAt = null
    }
}

/**
 * Connection-aware version choice. The player's bandwidth estimates are averaged per network kind
 * (Wi-Fi and Ethernet differ a lot on the same TV); versions the connection cannot sustain are moved
 * behind the ones it can, so "4K" is not auto-picked on a 6 Mbit/s link.
 */
object ThroughputRanking {
    /** Typical IPTV bitrates in kbit/s; conservative because IPTV peaks well above the average. */
    fun requiredKbps(q: StreamQuality): Long = when (q) {
        StreamQuality.UNKNOWN -> 0
        StreamQuality.SD -> 2_500
        StreamQuality.HD -> 5_000
        StreamQuality.FHD -> 9_000
        StreamQuality.UHD -> 25_000
    }

    /** Exponentially weighted average; new samples move it by [alpha]. */
    fun ewma(previous: Long?, sampleKbps: Long, alpha: Double = 0.3): Long =
        if (previous == null) sampleKbps else (previous + alpha * (sampleKbps - previous)).toLong()

    /**
     * Indices of [qualities] in preferred order: affordable versions best-first, then the rest
     * cheapest-first. Without an estimate the order is simply best-first.
     */
    fun order(qualities: List<StreamQuality>, estimateKbps: Long?, headroom: Double = 0.8): List<Int> {
        val idx = qualities.indices
        if (estimateKbps == null || estimateKbps <= 0) return idx.sortedByDescending { qualities[it].rank }
        val budget = estimateKbps * headroom
        val (ok, tooBig) = idx.partition { requiredKbps(qualities[it]) <= budget }
        return ok.sortedByDescending { qualities[it].rank } + tooBig.sortedBy { qualities[it].rank }
    }
}

/** Playback speeds offered for on-demand content (pitch is preserved by the player). */
object PlaybackSpeeds {
    val steps = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    fun next(current: Float): Float = steps.firstOrNull { it > current + 0.01f } ?: steps.first()
    fun label(speed: Float): String = if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×"
}

/**
 * Episode navigator for long seasons: free-text or number search ("5", "e5", "s2e5", "pilot"),
 * newest/oldest ordering and an unwatched-only filter.
 */
object EpisodeNavigator {
    enum class Sort(val label: String) { OLDEST("Oldest first"), NEWEST("Newest first") }

    private val numberQuery = Regex("""^(?:s(\d+)\s*)?e?p?\s*(\d+)$""", RegexOption.IGNORE_CASE)

    fun apply(
        episodes: List<com.magstrem.core.model.MediaItem>,
        query: String = "",
        sort: Sort = Sort.OLDEST,
        unwatchedOnly: Boolean = false,
    ): List<com.magstrem.core.model.MediaItem> {
        val q = query.trim()
        val number = numberQuery.matchEntire(q)
        val filtered = episodes.filter { e ->
            if (unwatchedOnly && (e.progress?.completed == true || e.serverCompleted)) return@filter false
            when {
                q.isEmpty() -> true
                number != null -> {
                    val season = number.groupValues[1].toIntOrNull()
                    e.episodeNumber == number.groupValues[2].toInt() && (season == null || e.seasonNumber == season)
                }
                else -> e.title.contains(q, ignoreCase = true) || e.overview?.contains(q, ignoreCase = true) == true
            }
        }
        val ordered = filtered.sortedWith(compareBy({ it.seasonNumber ?: 0 }, { it.episodeNumber ?: 0 }))
        return if (sort == Sort.NEWEST) ordered.reversed() else ordered
    }
}

/**
 * Wrong-file check for films and episodes: a file that runs clearly longer or shorter than the title's listed
 * runtime is usually a different title served under the same name (a 23-minute cartoon episode that arrives as
 * a 64-minute drama). The viewer is asked before the file plays on; nothing is rejected on this alone, because
 * extended cuts and sloppy listings exist too.
 *
 * Only meaningful where the listed runtime does not come from the file itself: a media server that analysed
 * the file reports the file's own length, so the two always agree there.
 */
object RuntimeCheck {
    /** Off by more than this share of the listed runtime, either way, asks. */
    const val TOLERANCE = 0.10

    /** Listed runtimes are whole minutes, so short titles get at least this much slack. */
    const val MIN_SLACK_MS = 60_000L

    /** Below this the listing is too coarse to judge (clips, trailers, extras). */
    const val MIN_LISTED_MS = 5 * 60_000L

    /** The question rewinds to the start, so it is only asked this early in playback. */
    const val ASK_WITHIN_MS = 60_000L

    data class Mismatch(val fileMs: Long, val listedMs: Long) {
        val longer: Boolean get() = fileMs > listedMs
    }

    /**
     * @param fileMs the file's real length once the player knows it
     * @param listedMs the title's listed runtime
     * @param resumed playback started from a saved position: the viewer already accepted this file
     */
    fun evaluate(fileMs: Long?, listedMs: Long?, resumed: Boolean): Mismatch? {
        if (resumed) return null
        val listed = listedMs?.takeIf { it >= MIN_LISTED_MS } ?: return null
        val file = fileMs?.takeIf { it > 0 } ?: return null
        val slack = maxOf((listed * TOLERANCE).toLong(), MIN_SLACK_MS)
        return if (abs(file - listed) > slack) Mismatch(file, listed) else null
    }

    /** "23 min", "1 h 04 min". */
    fun label(ms: Long): String {
        val minutes = (ms + 30_000) / 60_000
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${"%02d".format(minutes % 60)} min"
    }
}

/**
 * How long to wait before opening a failed stream again: 0.5 s, 1 s, 2 s, 4 s, never more than [maxMs], each
 * stretched or shortened by up to a fifth. The spread matters when a provider drops many viewers at once: without
 * it every TV would come back in the same instant and knock the server over again.
 */
object RetryBackoff {
    fun delayMs(attempt: Int, random: () -> Double = Math::random, baseMs: Long = 500, maxMs: Long = 8_000): Long {
        val plain = (baseMs shl (attempt - 1).coerceIn(0, 10)).coerceAtMost(maxMs)
        val spread = 0.8 + 0.4 * random().coerceIn(0.0, 1.0) // 0.8 … 1.2
        return (plain * spread).toLong()
    }
}
