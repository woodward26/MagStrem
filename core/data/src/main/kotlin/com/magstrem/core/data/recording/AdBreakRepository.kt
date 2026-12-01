package com.magstrem.core.data.recording

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.magstrem.core.common.ApplicationScope
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.database.RecordingDao
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.AdBreakMode
import com.magstrem.core.model.RecordingState
import com.magstrem.data.recording.AdBreakFinder
import com.magstrem.data.recording.AdBreakScan
import com.magstrem.data.recording.SilenceSpans
import com.magstrem.data.recording.TsBreakScanner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ad breaks in finished recordings, found on this TV after the recording ends (nothing leaves the device) and kept
 * in a small file next to the recording. The channel's own ad markers are used when the stream kept them;
 * otherwise breaks are guessed from black keyframes that line up with silence ([AdBreakFinder]). The sound is
 * decoded by the TV's own audio decoder; when it has none for the recording's format, the picture alone is used.
 */
@Singleton
class AdBreakRepository @Inject constructor(
    private val dao: RecordingDao,
    private val settings: SettingsRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val lock = Mutex() // one recording at a time: each pass reads the whole file

    /** Looks [id] over in the background once it has finished, unless ad breaks are off. */
    fun scanLater(id: Long) {
        scope.launch(io) {
            if (settings.current().adBreaks == AdBreakMode.OFF) return@launch
            runCatching { breaks(id) }.onFailure { Log.w(TAG, "Ad break scan failed: ${it.javaClass.simpleName}") }
        }
    }

    /** The breaks of finished recording [id], scanning it first if it has not been; null while it is not finished. */
    suspend fun breaks(id: Long): AdBreakScan? = withContext(io) {
        val row = dao.get(id) ?: return@withContext null
        if (row.state != RecordingState.COMPLETED.name) return@withContext null
        val path = row.filePath ?: return@withContext null
        val file = File(path)
        if (!file.isFile) return@withContext null
        saved(path)?.let { return@withContext it }
        lock.withLock {
            saved(path)?.let { return@withLock it }
            val scan = scan(file)
            runCatching { File(AdBreakFinder.sidecarPath(path)).writeText(AdBreakFinder.encode(scan)) }
            scan
        }
    }

    private fun saved(path: String): AdBreakScan? =
        File(AdBreakFinder.sidecarPath(path)).takeIf { it.isFile }?.let { runCatching { AdBreakFinder.decode(it.readText()) }.getOrNull() }

    private suspend fun scan(file: File): AdBreakScan {
        val scanner = TsBreakScanner()
        val buf = ByteArray(1 shl 20)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                scanner.feed(buf, 0, n)
            }
        }
        val signals = scanner.finish()
        val cued = AdBreakFinder.fromCues(signals.cues, signals.durationMs)
        if (cued.breaks.isNotEmpty()) return cued
        val dark = signals.darkMs()
        if (dark.size < 2) return AdBreakScan.NONE
        val silent = runCatching { silence(file) }.getOrNull()?.map { (it.first + signals.audioOffsetMs)..(it.last + signals.audioOffsetMs) }
        return AdBreakFinder.fromSignals(dark, silent)
    }

    /** Quiet stretches of the first audio track (ms from its first sample), or null when it cannot be decoded. */
    private suspend fun silence(file: File): List<LongRange>? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val spans = SilenceSpans()
            val info = MediaCodec.BufferInfo()
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var float = false
            var firstUs = -1L
            var inputDone = false
            var shorts = ShortArray(0)
            var floats = FloatArray(0)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else {
                            if (firstUs < 0) firstUs = ex.sampleTime
                            c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val out = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    out.position(info.offset).limit(info.offset + info.size)
                    val at = (info.presentationTimeUs - firstUs.coerceAtLeast(0)) / 1000
                    if (float) {
                        val fb = out.asFloatBuffer(); val n = fb.remaining()
                        if (floats.size < n) floats = FloatArray(n)
                        fb.get(floats, 0, n); spans.feed(at, floats, n, channels, rate)
                    } else {
                        val sb = out.asShortBuffer(); val n = sb.remaining()
                        if (shorts.size < n) shorts = ShortArray(n)
                        sb.get(shorts, 0, n); spans.feed(at, shorts, n, channels, rate)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return spans.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }

    private companion object {
        const val TAG = "MagAds"
        const val TIMEOUT_US = 10_000L
    }
}
