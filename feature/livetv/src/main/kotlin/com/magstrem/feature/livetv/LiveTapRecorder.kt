package com.magstrem.feature.livetv

import com.magstrem.core.data.recording.RecordingRepository
import com.magstrem.core.data.recording.TapSession
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.playback.TapResult
import com.magstrem.core.player.LivePlayerController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Record in the live player: the file is written from the bytes the player already reads (its [StreamTap]), so no
 * second connection is opened to the provider. It ends at the programme's end (or after an hour without a guide),
 * when the viewer stops it, changes channel, or the player closes. Runs in [scope] (the app's), so handing the
 * player back to the guide preview keeps it recording.
 */
class LiveTapRecorder internal constructor(
    private val recordings: RecordingRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Active(val id: Long, val title: String, val startedAt: Long, val endsAt: Long)

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active.asStateFlow()

    /** Told how a recording ended (for a notice over the player). */
    @Volatile var onEnded: ((String) -> Unit)? = null

    private val lock = Mutex()
    private var session: TapSession? = null
    private var controller: LivePlayerController? = null
    private var timer: Job? = null

    /**
     * Starts recording what [c] plays. Returns the notice to show, or null when this stream cannot be recorded from
     * the player (HLS, DASH, DRM, an archive): the caller then falls back to a recording with its own connection.
     */
    suspend fun start(c: LivePlayerController, channel: Channel, programme: EpgProgramme?): String? = lock.withLock {
        if (session != null) return "Already recording"
        if (!c.tapCapable) return null
        val s = when (val begin = recordings.beginTap(channel, programme, FALLBACK_MINUTES) { scope.launch { stop() } }) {
            is RecordingRepository.TapStart.Rejected -> return begin.reason
            is RecordingRepository.TapStart.Started -> begin.session
        }
        c.onTapEnded = { result -> scope.launch { finish(s, result) } }
        if (!c.startTapRecording(s.sink)) {
            val result = withContext(io) { s.sink.close("The stream could not be recorded from the player") }
            recordings.finishTap(s, result)
            return "This stream cannot be recorded right now"
        }
        session = s
        controller = c
        _active.value = Active(s.id, s.title, s.startedAt, s.endsAt)
        timer = scope.launch {
            while (true) {
                val left = s.endsAt - clock()
                if (left <= 0) break
                delay(minOf(PROGRESS_MS, left))
                recordings.tapProgress(s)
            }
            stop()
        }
        "Recording \"${s.title}\" from this stream: no second connection is opened. Changing channel or leaving the player ends it."
    }

    /** Ends the recording now, keeping what was written. */
    suspend fun stop() {
        val (s, c) = lock.withLock { (session ?: return) to controller }
        val result = withContext(io) { c?.stopTapRecording() } ?: return // already ended by the player
        finish(s, result)
    }

    private suspend fun finish(s: TapSession, result: TapResult) {
        val own = lock.withLock {
            if (session !== s) return@withLock false
            session = null
            controller = null
            _active.value = null
            true
        }
        withContext(NonCancellable) { recordings.finishTap(s, result) }
        if (own) timer?.takeIf { it !== kotlin.coroutines.coroutineContext[Job] }?.cancel()
        onEnded?.invoke(
            when {
                result.bytes == 0L -> "The recording of \"${s.title}\" received no data"
                !result.complete -> "Recording of \"${s.title}\" stopped early: ${com.magstrem.core.model.RecordingFailure.explain(result.error)?.trimEnd('.') ?: result.error}. What was recorded is kept."
                else -> "Recording of \"${s.title}\" saved"
            },
        )
    }

    private companion object {
        const val FALLBACK_MINUTES = 60
        const val PROGRESS_MS = 5_000L
    }
}
