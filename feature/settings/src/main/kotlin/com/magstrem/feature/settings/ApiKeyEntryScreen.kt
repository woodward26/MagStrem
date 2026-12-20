package com.magstrem.feature.settings

import com.magstrem.core.designsystem.QrCode
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.magstrem.core.designsystem.requestWhenReady
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.integrations.IntegrationSecrets
import com.magstrem.core.data.integrations.LanAddress
import com.magstrem.core.data.integrations.PairingServer
import com.magstrem.core.data.integrations.SecretKind
import com.magstrem.core.data.integrations.SecretSanitizer
import com.magstrem.core.data.integrations.ValidationResult
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.tvRowGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data class ApiKeyEntryRoute(val kind: String)

/** QR (phone) is the default: no on-screen keyboard needed. Paste and Manual are always there too. */
enum class EntryMode(val label: String) { QR("Phone"), PASTE("Paste"), MANUAL("Type it") }

/** The reveal toggle shows the typed value for this long, then masks it again. */
const val REVEAL_MS = 10_000L

/** "1 character", "32 characters". */
fun characters(n: Int): String = if (n == 1) "1 character" else "$n characters"

/** Whether a revealed value is still shown at [now]. */
fun revealed(untilMs: Long, now: Long): Boolean = now < untilMs

data class KeyEntryState(
    val kind: SecretKind,
    val mode: EntryMode = EntryMode.QR,
    /** A value is already saved: shown masked with Edit / Remove until the viewer chooses Edit. */
    val saved: Boolean = false,
    val editing: Boolean = false,
    val pairingUrl: String? = null,
    val pairingProblem: String? = null,
    val clipboard: String? = null,
    val value: String = "",
    val revealUntil: Long = 0L,
    val busy: Boolean = false,
    val result: ValidationResult? = null,
    val confirmRemove: Boolean = false,
    val showHelp: Boolean = false,
) {
    /** Add-ons are many: the screen always adds one more rather than showing "saved". */
    val showSaved: Boolean get() = saved && !editing && kind != SecretKind.STREMIO_MANIFEST_URL
}

@HiltViewModel
class ApiKeyEntryViewModel @Inject constructor(
    saved: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val integrations: IntegrationSecrets,
) : ViewModel() {
    private val kind = runCatching { SecretKind.valueOf(saved.get<String>("kind").orEmpty()) }.getOrDefault(SecretKind.TMDB_API_KEY)
    private val _state = MutableStateFlow(KeyEntryState(kind))
    val state: StateFlow<KeyEntryState> = _state.asStateFlow()
    private var server: PairingServer? = null

    init { viewModelScope.launch { val s = runCatching { integrations.isSaved(kind) }.getOrDefault(false); _state.update { it.copy(saved = s) } } }

    fun setMode(m: EntryMode) { _state.update { it.copy(mode = m, result = null) } }

    /** Called while the QR tab is on screen; one server per screen, bound to the TV's LAN address only. */
    fun startPairing() {
        if (server?.isRunning == true) return
        val address = LanAddress.resolve(context)
        if (address == null) { _state.update { it.copy(pairingUrl = null, pairingProblem = "Pairing is not available: this TV has no local network address. Use Paste or Type it.") }; return }
        val s = runCatching {
            PairingServer(address, kind.label, kind.isUrl, check = ::checkFromPhone, onFinished = { reason ->
                _state.update { st ->
                    st.copy(
                        pairingUrl = null,
                        pairingProblem = when (reason) {
                            PairingServer.Finish.SAVED -> null
                            PairingServer.Finish.TIMED_OUT -> "The phone code expired. Choose Phone again for a new one."
                            PairingServer.Finish.TOO_MANY_FAILURES -> "Three tries did not work. Choose Phone again for a new code, or use Paste or Type it."
                            PairingServer.Finish.STOPPED -> st.pairingProblem
                        },
                    )
                }
            }).start()
        }.getOrElse { _state.update { it.copy(pairingProblem = "Pairing is not available on this network. Use Paste or Type it.") }; return }
        server = s
        _state.update { it.copy(pairingUrl = s.url, pairingProblem = null) }
    }

    fun stopPairing() { server?.stop(); server = null }

    /** Runs on the pairing server's thread: validate, then save; returns the reason (never the value) on failure. */
    private fun checkFromPhone(value: String): String? {
        val r = runBlocking { integrations.validateAndSave(kind, value) }
        _state.update { it.copy(result = r, saved = it.saved || r is ValidationResult.Valid, editing = if (r is ValidationResult.Valid) false else it.editing) }
        return when (r) {
            is ValidationResult.Valid -> null
            is ValidationResult.Invalid -> r.reason
            is ValidationResult.Unreachable -> "The TV could not check it right now: ${r.message}"
        }
    }

    fun clipboard(text: String?) = _state.update { it.copy(clipboard = text?.takeIf { t -> t.isNotBlank() }) }

    fun pasteAndCheck() { _state.value.clipboard?.let { submit(it) } }

    fun type(v: String) = _state.update { it.copy(value = v.take(SecretSanitizer.MAX_URL), result = null) }

    /**
     * Text typed from a keyboard or a phone app, or the Paste key, with the cursor anywhere on the screen: it goes into
     * Type it (the screen switches there), building on the value as it is now, so a burst of characters all count.
     */
    fun typed(edit: com.magstrem.core.designsystem.TypedEdit, clipboard: () -> String?) {
        if (_state.value.showSaved) return
        _state.update {
            val next = com.magstrem.core.designsystem.TypedInput.apply(it.value, edit, clipboard, SecretSanitizer.MAX_URL)
            it.copy(mode = EntryMode.MANUAL, value = next, result = null)
        }
    }

    fun reveal() = _state.update { it.copy(revealUntil = System.currentTimeMillis() + REVEAL_MS) }
    fun hide() = _state.update { it.copy(revealUntil = 0L) }

    fun submit(raw: String = _state.value.value) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, result = null) }
        viewModelScope.launch {
            val r = integrations.validateAndSave(kind, raw)
            _state.update {
                when (r) {
                    is ValidationResult.Valid -> it.copy(busy = false, result = r, saved = true, editing = false, value = "", revealUntil = 0L)
                    // Wrong value: the field is cleared and the reason shown.
                    is ValidationResult.Invalid -> it.copy(busy = false, result = r, value = "")
                    // Could not ask: the value stays for Retry.
                    is ValidationResult.Unreachable -> it.copy(busy = false, result = r)
                }
            }
        }
    }

    fun edit() = _state.update { it.copy(editing = true, value = "", result = null) }

    fun remove() {
        if (!_state.value.confirmRemove) { _state.update { it.copy(confirmRemove = true) }; return }
        viewModelScope.launch { integrations.remove(kind); _state.update { it.copy(saved = false, confirmRemove = false, result = null) } }
    }

    fun toggleHelp() = _state.update { it.copy(showHelp = !it.showHelp) }

    override fun onCleared() { stopPairing() }
}

/** Short status line for a result: Valid in green, Invalid in red, Unreachable in amber with Retry. */
fun resultText(r: ValidationResult): String = when (r) {
    is ValidationResult.Valid -> "Saved. ${r.summary}"
    is ValidationResult.Invalid -> r.reason
    is ValidationResult.Unreachable -> "Could not check right now: ${r.message}"
}

@Composable
fun ApiKeyEntryScreen(onSaved: () -> Unit, onCancelled: () -> Unit, viewModel: ApiKeyEntryViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The pairing server lives only while the Phone tab is shown; it stops on any other tab and when the screen goes.
    val pairing = s.mode == EntryMode.QR && !s.showSaved
    DisposableEffect(pairing) {
        if (pairing) viewModel.startPairing()
        onDispose { viewModel.stopPairing() }
    }
    // The Paste tab reads the clipboard as it opens, again whenever something new is copied to it while the tab is
    // shown (a phone app sending text to the TV's clipboard), on coming back to the app, and on Check again.
    val readClipboard = { viewModel.clipboard(com.magstrem.core.designsystem.TypedInput.clipboard(context)) }
    LaunchedEffect(s.mode) { if (s.mode == EntryMode.PASTE) readClipboard() }
    val pasteTab = s.mode == EntryMode.PASTE && !s.showSaved
    DisposableEffect(pasteTab) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener { readClipboard() }
        if (pasteTab) runCatching { cm?.addPrimaryClipChangedListener(listener) }
        onDispose { runCatching { cm?.removePrimaryClipChangedListener(listener) } }
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(pasteTab) {
        if (pasteTab) readClipboard()
        onPauseOrDispose { }
    }
    LaunchedEffect(s.revealUntil) { if (s.revealUntil > 0) { delay((s.revealUntil - System.currentTimeMillis()).coerceAtLeast(0)); viewModel.hide() } }
    // The screen takes the remote itself as it arrives: the line that opened it goes away with the old screen, and
    // focus left with nowhere to be was picked up by the side menu on a TV (the menu slid open on OK). Again when the
    // saved-key buttons replace the entry choices, or the other way round, since the focused one goes with them.
    val first = remember { FocusRequester() }
    LaunchedEffect(s.showSaved) { first.requestWhenReady() }
    val w = Modifier.width(760.dp)
    AmbientBackground {
        Column(
            Modifier.fillMaxSize()
                // Typed text and Paste from a keyboard or a phone app, wherever the cursor is: into Type it.
                .onPreviewKeyEvent { e ->
                    if (s.showSaved) return@onPreviewKeyEvent false
                    val edit = com.magstrem.core.designsystem.TypedInput.of(e) ?: return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) viewModel.typed(edit) { com.magstrem.core.designsystem.TypedInput.clipboard(context) }
                    true
                }
                .verticalScroll(rememberScrollState()).padding(horizontal = 72.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add ${s.kind.label}", style = MaterialTheme.typography.displaySmall)
            Text(s.kind.hint, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = w)
            if (s.showSaved) {
                Text("••••••••••  saved", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MagButton("Edit", viewModel::edit, Modifier.focusRequester(first))
                    MagButton(if (s.confirmRemove) "Press again to remove" else "Remove", viewModel::remove)
                    MagButton("Done", onSaved)
                }
            } else {
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    EntryMode.entries.forEach { m -> MagChip(m.label, s.mode == m, onClick = { viewModel.setMode(m) }, modifier = if (s.mode == m) Modifier.focusRequester(first) else Modifier) }
                }
                when (s.mode) {
                    EntryMode.QR -> {
                        val url = s.pairingUrl
                        if (url != null) Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                            QrCode(url, Modifier.size(240.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Scan with your phone's camera", style = MaterialTheme.typography.titleMedium)
                                Text("Your phone must be on the same Wi-Fi as this TV. Type or paste the ${s.kind.label.lowercase()} there and press Send.", color = MagColors.TextSecondary, modifier = Modifier.width(420.dp))
                                Text(url, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
                                Text("The code works once and expires in 5 minutes.", style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
                            }
                        } else Text(s.pairingProblem ?: "Starting…", color = MagColors.TextSecondary, modifier = w)
                    }
                    EntryMode.PASTE -> {
                        val clip = s.clipboard
                        if (clip == null) {
                            Text(
                                "The TV's clipboard is empty. Copy it on your phone, send it to the TV's clipboard with a phone app, then choose " +
                                    "Check again. Text that a phone app types on the TV goes straight into Type it.",
                                color = MagColors.TextSecondary, modifier = w,
                            )
                            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MagButton("Check again", readClipboard)
                                MagButton("Type it instead", { viewModel.setMode(EntryMode.MANUAL) })
                            }
                        } else Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MagButton("Paste and check", viewModel::pasteAndCheck, enabled = !s.busy)
                            MagButton("Check again", readClipboard)
                            Text("${characters(clip.length)} on the clipboard", color = MagColors.Mute)
                        }
                    }
                    EntryMode.MANUAL -> {
                        val shown = revealed(s.revealUntil, System.currentTimeMillis())
                        TvTextField(
                            s.value, viewModel::type, s.kind.label, w, isPassword = !shown,
                            keyboardType = if (SecretSanitizer.isUrlKeyboard(s.kind)) KeyboardType.Uri else KeyboardType.Text,
                            imeAction = ImeAction.Done, onImeAction = { viewModel.submit() }, secretInput = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MagButton("Save", { viewModel.submit() }, enabled = s.value.isNotBlank() && !s.busy)
                            MagButton(if (shown) "Hide" else "Show for 10 s", { if (shown) viewModel.hide() else viewModel.reveal() })
                            if (s.kind.isUrl) Text("${s.value.length} / ${SecretSanitizer.MAX_URL}", color = MagColors.Mute)
                            else if (s.value.isNotEmpty()) Text(characters(s.value.length), color = MagColors.Mute)
                        }
                    }
                }
                if (s.busy) LoadingSpinner(size = 28.dp)
                s.result?.let { r ->
                    Text(resultText(r), color = when (r) { is ValidationResult.Valid -> MagColors.Success; is ValidationResult.Invalid -> MagColors.Live; is ValidationResult.Unreachable -> MagColors.Amber }, modifier = w)
                    if (r is ValidationResult.Unreachable && s.mode != EntryMode.QR) MagButton("Retry", { viewModel.submit(if (s.mode == EntryMode.PASTE) s.clipboard.orEmpty() else s.value) })
                }
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MagButton(if (s.result is ValidationResult.Valid) "Done" else "Cancel", if (s.result is ValidationResult.Valid) onSaved else onCancelled)
                    MagButton("Where do I get this?", viewModel::toggleHelp)
                }
            }
            if (s.showHelp) Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                QrCode(s.kind.providerHelpUrl, Modifier.size(140.dp))
                Column {
                    Tag("Open on your phone")
                    Text(s.kind.providerHelpUrl, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
