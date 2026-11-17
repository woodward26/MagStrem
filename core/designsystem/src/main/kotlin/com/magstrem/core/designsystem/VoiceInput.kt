package com.magstrem.core.designsystem

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Voice input through the TV's own speech recogniser (RecognizerIntent). The recogniser app records and transcribes;
 * this app never touches audio, so it needs no microphone permission, and only the returned text is used. The text
 * is never logged or stored by this app.
 */
object VoiceInput {
    /** Whether this TV has a speech recogniser. Without one every voice entry point stays hidden. */
    fun isAvailable(context: Context): Boolean = runCatching {
        context.packageManager.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0).isNotEmpty()
    }.getOrDefault(false)

    fun intent(prompt: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        // Partial results would rewrite the search field mid-sentence on slow TVs.
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10_000L)

    /** The top transcript of a recogniser result, or null when cancelled, unheard or empty. */
    fun transcript(resultCode: Int, data: Intent?): String? =
        if (resultCode != Activity.RESULT_OK) null
        else data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Starts the recogniser with [prompt]; [onResult] gets the transcript, or null when nothing was understood.
 * Returns null when the TV has no recogniser, so callers show no voice button at all.
 */
@Composable
fun rememberVoiceLauncher(prompt: String, onResult: (String?) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val available = remember { VoiceInput.isAvailable(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> onResult(VoiceInput.transcript(r.resultCode, r.data)) }
    if (!available) return null
    return remember(launcher, prompt) { { runCatching { launcher.launch(VoiceInput.intent(prompt)) }.onFailure { onResult(null) } } }
}
