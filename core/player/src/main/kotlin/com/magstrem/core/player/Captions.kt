@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.magstrem.core.playback.AudioChunk
import com.magstrem.core.playback.CaptionChunker
import com.magstrem.core.playback.CaptionSegment
import com.magstrem.core.playback.CaptionTimeline
import com.magstrem.core.playback.SpeechResampler
import com.magstrem.core.playback.SpscShortRing
import com.magstrem.core.playback.TranscriptionProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume

/**
 * Pass-through audio processor that, only while captions are on, hands a copy of the decoded PCM to the
 * caption engine as 16 kHz mono. It never alters the audio. Encoded passthrough (AC-3/DTS to a receiver)
 * never reaches processors, so captions are unavailable in that mode (reported to the user).
 */
class AudioTapProcessor : BaseAudioProcessor() {
    /**
     * Where the 16 kHz mono copy goes; null = tap off (zero cost). Written on the audio thread without locks or
     * allocation; the caption engine reads it on a background thread.
     */
    @Volatile var ring: SpscShortRing? = null
    /** Ring sample number of the last anchor and the media time it stands for. */
    @Volatile var anchorSample: Long = 0
        private set
    @Volatile var anchorMs: Long = 0
        private set
    /** Changes at every anchor, so the reader knows to drop what it buffered before. */
    @Volatile var anchorEpoch: Int = 0
        private set
    @Volatile var needsAnchor = true
    @Volatile var sawPcm = false
    private var resampler: SpeechResampler? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        resampler = SpeechResampler(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        sawPcm = true
        val out = ring
        val r = resampler
        if (out != null && r != null && !needsAnchor) {
            val lost = out.dropped
            r.feed(inputBuffer, inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT, out)
            // The reader fell seconds behind and audio was refused: sample numbers no longer map to media time.
            if (out.dropped != lost) needsAnchor = true
        }
        replaceOutputBuffer(remaining).put(inputBuffer).flip()
    }

    /** Seek / re-prepare: positions restart, so the engine must re-anchor. */
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) { needsAnchor = true }

    /** The next sample written to the ring plays at media time [positionMs]. */
    fun anchor(positionMs: Long) {
        anchorSample = ring?.written ?: 0
        anchorMs = positionMs
        anchorEpoch++
        needsAnchor = false
    }

    /** Media time of ring sample [sample]. */
    fun positionOf(sample: Long): Long = anchorMs + (sample - anchorSample) * 1000 / AudioChunk.SPEECH_RATE
}

/**
 * Live captions for one player: tap → 16 kHz chunks (speech only) → [TranscriptionProvider] → timeline.
 * Chunks are transcribed one at a time on IO; if recognition falls behind, the oldest pending chunk is
 * dropped rather than letting captions drift minutes late.
 */
class CaptionEngine(private val tap: AudioTapProcessor, private val scope: CoroutineScope) {
    sealed interface Status {
        data object Off : Status
        data object Listening : Status
        data class Error(val message: String) : Status
    }

    val timeline = CaptionTimeline()
    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status.asStateFlow()
    private var job: Job? = null
    private var chunker = CaptionChunker()

    fun start(provider: TranscriptionProvider, language: String?, translate: Boolean, positionMs: () -> Long) {
        stop()
        val queue = Channel<AudioChunk>(capacity = 2, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
        // The audio thread writes its 16 kHz copy into a lock-free ring (no allocation, never waits). A background
        // loop drains it into one reusable array and cuts chunks; it alone owns the chunker. If recognition lags,
        // the chunk queue drops the oldest chunks.
        val pcm = SpscShortRing(AudioChunk.SPEECH_RATE * RING_SECONDS)
        chunker = CaptionChunker()
        tap.needsAnchor = true // positions restart with the new ring; nothing is written until re-anchored
        tap.ring = pcm
        _status.value = Status.Listening
        job = scope.launch {
            launch(Dispatchers.Default) {
                val c = chunker
                val block = ShortArray(AudioChunk.SPEECH_RATE / 2)
                var epoch = tap.anchorEpoch
                while (true) {
                    if (tap.anchorEpoch != epoch) { epoch = tap.anchorEpoch; c.reset(); pcm.skipTo(tap.anchorSample) }
                    val start = pcm.readPosition
                    val n = pcm.read(block)
                    if (n == 0) { kotlinx.coroutines.delay(100); continue }
                    c.add(block, tap.positionOf(start), n).forEach { queue.trySend(it) }
                }
            }
            launch {
                // Re-anchor media time after seeks/re-prepares (needs the player, i.e. the main thread).
                while (true) {
                    if (tap.needsAnchor) tap.anchor(positionMs() + TAP_LEAD_MS)
                    kotlinx.coroutines.delay(250)
                }
            }
            for (chunk in queue) {
                val result = runCatching { withContext(Dispatchers.IO) { provider.transcribe(chunk, language, translate) } }
                result.onSuccess { timeline.add(it); _status.value = Status.Listening }
                    .onFailure { e -> _status.value = Status.Error(e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun stop() {
        tap.ring = null
        job?.cancel()
        job = null
        timeline.clear()
        _status.value = Status.Off
    }

    private companion object {
        /** Processed audio runs ahead of what is heard by roughly the AudioTrack buffer. */
        const val TAP_LEAD_MS = 250L
        /** Seconds of 16 kHz audio the ring holds before the oldest is overwritten. */
        const val RING_SECONDS = 8
    }
}

/**
 * On-device recognition with Android's own recogniser fed from the player's audio (Android 13+ accepts an
 * audio source; on-device recognisers exist from Android 12). No audio leaves the TV. Whether a TV ships an
 * on-device recogniser for the chosen language is up to the manufacturer: [isAvailable] says so.
 */
class OnDeviceSpeechTranscriber(private val context: Context) : TranscriptionProvider {
    override val name = "On-device speech recognition"
    override val remoteHost: String? = null

    override suspend fun transcribe(chunk: AudioChunk, language: String?, translateToEnglish: Boolean): List<CaptionSegment> {
        if (!isAvailable(context)) throw IllegalStateException("This TV has no on-device speech recogniser")
        val text = withContext(Dispatchers.Main) { recognise(chunk, language) } ?: return emptyList()
        return listOf(CaptionSegment(chunk.startMs, chunk.startMs + chunk.durationMs, text))
    }

    private suspend fun recognise(chunk: AudioChunk, language: String?): String? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < 33) { cont.resume(null); return@suspendCancellableCoroutine }
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        val (read, write) = ParcelFileDescriptor.createPipe()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioChunk.SPEECH_RATE)
            .apply { if (!language.isNullOrBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language) }
        fun finish(text: String?) {
            runCatching { recognizer.destroy() }
            runCatching { read.close() }
            if (cont.isActive) cont.resume(text)
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) = finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            override fun onError(error: Int) = finish(null)
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        cont.invokeOnCancellation { runCatching { recognizer.destroy() }; runCatching { read.close() }; runCatching { write.close() } }
        recognizer.startListening(intent)
        // Write the PCM on a background thread, then close so the recogniser sees end of input.
        Thread {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    val bytes = ByteBuffer.allocate(chunk.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                    chunk.samples.forEach { bytes.putShort(it) }
                    out.write(bytes.array())
                }
            }
        }.start()
    }

    companion object {
        fun isAvailable(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 33 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
    }
}

/** Draws the current AI captions over the video (polled from the engine's timeline). */
@androidx.compose.runtime.Composable
fun CaptionOverlay(controller: LivePlayerController, delayMs: Long, modifier: Modifier = Modifier) {
    val status by controller.captions.status.collectAsState()
    var lines by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<String>()) }
    androidx.compose.runtime.LaunchedEffect(controller, delayMs, status) {
        if (status is CaptionEngine.Status.Off) { lines = emptyList(); return@LaunchedEffect }
        while (true) {
            lines = controller.captions.timeline.visibleAt(controller.positionMs, delayMs).flatMap { CaptionTimeline.wrap(it) }.takeLast(3)
            kotlinx.coroutines.delay(200)
        }
    }
    if (lines.isEmpty()) return
    androidx.compose.foundation.layout.Column(modifier, horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        lines.forEach { line ->
            androidx.tv.material3.Text(
                line,
                androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f)).padding(horizontal = 10.dp, vertical = 2.dp),
                color = androidx.compose.ui.graphics.Color.White,
                style = androidx.tv.material3.MaterialTheme.typography.titleLarge,
            )
        }
    }
}
