package com.magstrem.feature.settings

import com.magstrem.core.designsystem.QrCode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ByokConfigState
import com.magstrem.core.data.ByokCredentialStore
import com.magstrem.core.data.CompanionBackend
import com.magstrem.core.data.KeyStatus
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.data.wetrakr.SignInStep
import com.magstrem.core.data.wetrakr.WeTrakrRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.data.wetrakr.DeviceCode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.magstrem.core.model.metaLine

/** What the viewer is typing, and the answers of the last checks. Keys typed are never echoed back from storage. */
data class ApiKeysForm(
    val tmdbKey: String = "",
    val tmdbToken: String = "",
    val omdbKey: String = "",
    val youtubeKey: String = "",
    val youtubeResult: String? = null,
    val openSubtitlesKey: String = "",
    val openSubtitlesResult: String? = null,
    /** Debrid keys being typed, and the last answer, by service. */
    val debridKeys: Map<com.magstrem.core.data.debrid.DebridProvider, String> = emptyMap(),
    val debridResult: Map<com.magstrem.core.data.debrid.DebridProvider, String> = emptyMap(),
    val weTrakrKey: String = "",
    val tmdbResult: String? = null,
    val omdbResult: String? = null,
    val weTrakrResult: String? = null,
    val busy: Boolean = false,
    /** WeTrakr TV sign-in in progress: the code to show. */
    val signIn: DeviceCode? = null,
    val signInMessage: String? = null,
)

@HiltViewModel
class ApiKeysViewModel @Inject constructor(
    private val vault: ByokCredentialStore,
    private val metadata: MetadataRepository,
    private val weTrakr: WeTrakrRepository,
    backend: CompanionBackend,
) : ViewModel() {
    /** Masks and statuses; react the moment a key changes (from this screen or from the phone). */
    val keys: StateFlow<ByokConfigState> = vault.state
    /** Phone provisioning: the companion server runs while this screen is open. */
    private val host = CompanionHost(backend, viewModelScope)
    val phone: StateFlow<CompanionUiState> = host.state
    val queued: StateFlow<Int> = weTrakr.queued.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _form = MutableStateFlow(ApiKeysForm())
    val form: StateFlow<ApiKeysForm> = _form.asStateFlow()
    private var signInJob: Job? = null

    fun edit(change: (ApiKeysForm) -> ApiKeysForm) = _form.update(change)

    /** Typed TMDB key/token: checked with TMDB, saved only if accepted. Nothing typed: checks the saved one. */
    fun testTmdb() = busy {
        val f = _form.value
        val r = metadata.testTmdb(f.tmdbKey.ifBlank { null }, f.tmdbToken.ifBlank { null })
        _form.update { it.copy(tmdbResult = r.message, tmdbKey = if (r.ok) "" else it.tmdbKey, tmdbToken = if (r.ok) "" else it.tmdbToken) }
    }

    fun clearTmdb() = busy { vault.clearTmdb(); _form.update { it.copy(tmdbResult = "TMDB key removed") } }

    fun saveOmdb() = busy {
        val k = _form.value.omdbKey
        if (k.isBlank()) return@busy
        vault.setOmdb(k)
        _form.update { it.copy(omdbKey = "", omdbResult = "OMDb key saved") }
    }

    fun clearOmdb() = busy { vault.setOmdb(""); _form.update { it.copy(omdbResult = "OMDb key removed") } }

    fun saveYoutube() = busy {
        val k = _form.value.youtubeKey
        if (k.isBlank()) return@busy
        vault.setYoutube(k)
        _form.update { it.copy(youtubeKey = "", youtubeResult = "YouTube key saved") }
    }

    fun clearYoutube() = busy { vault.setYoutube(""); _form.update { it.copy(youtubeResult = "YouTube key removed") } }

    fun saveOpenSubtitles() = busy {
        val k = _form.value.openSubtitlesKey
        if (k.isBlank()) return@busy
        vault.setOpenSubtitles(k)
        _form.update { it.copy(openSubtitlesKey = "", openSubtitlesResult = "OpenSubtitles key saved") }
    }

    fun saveDebrid(p: com.magstrem.core.data.debrid.DebridProvider) = busy {
        val k = _form.value.debridKeys[p].orEmpty()
        if (k.isBlank()) return@busy
        vault.setDebrid(p, k)
        _form.update { it.copy(debridKeys = it.debridKeys - p, debridResult = it.debridResult + (p to "${p.label} key saved")) }
    }

    fun clearDebrid(p: com.magstrem.core.data.debrid.DebridProvider) = busy {
        vault.setDebrid(p, "")
        _form.update { it.copy(debridResult = it.debridResult + (p to "${p.label} key removed")) }
    }

    fun clearOpenSubtitles() = busy { vault.setOpenSubtitles(""); _form.update { it.copy(openSubtitlesResult = "OpenSubtitles key removed") } }

    fun testWeTrakr() = busy {
        val r = weTrakr.testAppKey(_form.value.weTrakrKey.ifBlank { null })
        _form.update { it.copy(weTrakrResult = r.message, weTrakrKey = if (r.ok) "" else it.weTrakrKey) }
    }

    /** Device sign-in: shows the code (and its QR) and polls at the interval WeTrakr asks for until it ends. */
    fun signIn() {
        signInJob?.cancel()
        signInJob = viewModelScope.launch {
            val code = runCatching { weTrakr.startSignIn() }.getOrElse { e ->
                _form.update { it.copy(signInMessage = e.message ?: "Could not start the sign-in") }; return@launch
            }
            _form.update { it.copy(signIn = code, signInMessage = null) }
            val until = System.currentTimeMillis() + code.expiresInSec * 1000L
            var interval = code.intervalSec * 1000L
            while (System.currentTimeMillis() < until) {
                delay(interval)
                when (val step = weTrakr.pollSignIn(code)) {
                    SignInStep.Waiting -> Unit
                    SignInStep.SlowDown -> interval += 5_000
                    SignInStep.SignedIn -> { _form.update { it.copy(signIn = null, signInMessage = "Signed in. Scrobbling is on.") }; return@launch }
                    SignInStep.Denied -> { _form.update { it.copy(signIn = null, signInMessage = "The sign-in was refused on WeTrakr.") }; return@launch }
                    SignInStep.Expired -> break
                    is SignInStep.Failed -> { _form.update { it.copy(signIn = null, signInMessage = step.message) }; return@launch }
                }
            }
            _form.update { it.copy(signIn = null, signInMessage = "The code expired. Start the sign-in again.") }
        }
    }

    fun cancelSignIn() { signInJob?.cancel(); _form.update { it.copy(signIn = null) } }
    fun signOut() = busy { weTrakr.signOut(); _form.update { it.copy(weTrakrResult = "Signed out of WeTrakr") } }
    fun clearWeTrakr() = busy { cancelSignIn(); weTrakr.clearAll(); _form.update { it.copy(weTrakrResult = "WeTrakr app key and account removed") } }

    fun newPhoneCode() = host.newCode()

    private fun busy(block: suspend () -> Unit) {
        if (_form.value.busy) return
        viewModelScope.launch {
            _form.update { it.copy(busy = true) }
            try { block() } finally { _form.update { it.copy(busy = false) } }
        }
    }

    override fun onCleared() = host.close()
}

/**
 * Settings → API keys & scrobbling. Left: TMDB, OMDb and WeTrakr, each with its status, a masked preview of what is
 * saved, fields to type a key (checked with the service before it is saved), Test and Clear. Right: a QR code to do
 * the same from a phone (the companion page, paired with a short-lived code), or, during WeTrakr sign-in, the
 * WeTrakr activation code and its QR.
 */
@Composable
fun ApiKeysSettingsScreen(onEnterSecret: (com.magstrem.core.data.integrations.SecretKind) -> Unit = {}, viewModel: ApiKeysViewModel = hiltViewModel()) {
    val keys by viewModel.keys.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val phone by viewModel.phone.collectAsStateWithLifecycle()
    val queued by viewModel.queued.collectAsStateWithLifecycle()
    AmbientBackground {
        Row(Modifier.fillMaxSize().padding(start = 44.dp, end = 36.dp, top = 30.dp, bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            LazyColumn(Modifier.weight(0.58f).fillMaxHeight().focusRestorer(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Text("API keys & scrobbling", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "MagStrem has no keys of its own: posters, cast and ratings come from your free TMDB/OMDb keys, scrobbling from your " +
                            "own WeTrakr app. Keys are checked before they are saved, stored encrypted on this TV, and never shown again in full.",
                        style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                    )
                }
                item {
                    // The one entry screen for keys: from a phone (QR), the clipboard, or typed.
                    com.magstrem.core.designsystem.SettingRow(
                        "Add the TMDB key from your phone", null, { onEnterSecret(com.magstrem.core.data.integrations.SecretKind.TMDB_API_KEY) },
                        subtitle = "Scan a code with your phone and type the key there, or paste it, or type it with the remote. It is checked with TMDB before it is saved.",
                    )
                }
                item {
                    KeyCard("TMDB", "Posters, backdrops, cast, details", keys.tmdbStatus, listOfNotNull(keys.tmdbApiKeyMask?.let { "API key $it" }, keys.tmdbTokenMask?.let { "Token $it" }), keys.tmdbMessage, form.tmdbResult) {
                        TvTextField(form.tmdbKey, { v -> viewModel.edit { it.copy(tmdbKey = v) } }, "API key (v3)", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        TvTextField(form.tmdbToken, { v -> viewModel.edit { it.copy(tmdbToken = v) } }, "Read access token (v4), instead of or as well as the key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton(if (form.tmdbKey.isBlank() && form.tmdbToken.isBlank()) "Test connection" else "Test and save", viewModel::testTmdb, enabled = !form.busy)
                            if (keys.isTmdbConfigured) MagButton("Clear key", viewModel::clearTmdb, enabled = !form.busy)
                        }
                    }
                }
                item {
                    KeyCard("OMDb", "IMDb, Rotten Tomatoes and Metacritic ratings", if (keys.omdbMask != null) KeyStatus.SAVED else KeyStatus.NOT_CONFIGURED, listOfNotNull(keys.omdbMask), null, form.omdbResult) {
                        TvTextField(form.omdbKey, { v -> viewModel.edit { it.copy(omdbKey = v) } }, "OMDb key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton("Save", viewModel::saveOmdb, enabled = !form.busy && form.omdbKey.isNotBlank())
                            if (keys.omdbMask != null) MagButton("Clear key", viewModel::clearOmdb, enabled = !form.busy)
                        }
                    }
                }
                item {
                    KeyCard("YouTube", "Game highlights in Sports (searched with your key; videos open in the YouTube app)", if (keys.youtubeMask != null) KeyStatus.SAVED else KeyStatus.NOT_CONFIGURED, listOfNotNull(keys.youtubeMask), null, form.youtubeResult) {
                        TvTextField(form.youtubeKey, { v -> viewModel.edit { it.copy(youtubeKey = v) } }, "YouTube Data API key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton("Save", viewModel::saveYoutube, enabled = !form.busy && form.youtubeKey.isNotBlank())
                            if (keys.youtubeMask != null) MagButton("Clear key", viewModel::clearYoutube, enabled = !form.busy)
                        }
                    }
                }
                item {
                    KeyCard(
                        "OpenSubtitles", "Find subtitles for films and episodes (your opensubtitles.com API key; without signing in, a free key allows a few downloads a day)",
                        if (keys.openSubtitlesMask != null) KeyStatus.SAVED else KeyStatus.NOT_CONFIGURED, listOfNotNull(keys.openSubtitlesMask), null, form.openSubtitlesResult,
                    ) {
                        TvTextField(form.openSubtitlesKey, { v -> viewModel.edit { it.copy(openSubtitlesKey = v) } }, "OpenSubtitles API key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton("Save", viewModel::saveOpenSubtitles, enabled = !form.busy && form.openSubtitlesKey.isNotBlank())
                            if (keys.openSubtitlesMask != null) MagButton("Clear key", viewModel::clearOpenSubtitles, enabled = !form.busy)
                        }
                    }
                }
                // Debrid services: torrent streams from add-ons play through the viewer's own account (the first key set is used).
                com.magstrem.core.data.debrid.DebridProvider.entries.forEach { p ->
                    item(key = "debrid-${p.name}") {
                        val mask = keys.debridMasks[p]
                        KeyCard(
                            p.label, "Plays add-on torrent streams through your ${p.label} account (asks each time, since it adds them to your list)",
                            if (mask != null) KeyStatus.SAVED else KeyStatus.NOT_CONFIGURED, listOfNotNull(mask), null, form.debridResult[p],
                        ) {
                            TvTextField(form.debridKeys[p].orEmpty(), { v -> viewModel.edit { it.copy(debridKeys = it.debridKeys + (p to v)) } }, "${p.label} API key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MagButton("Save", { viewModel.saveDebrid(p) }, enabled = !form.busy && form.debridKeys[p].orEmpty().isNotBlank())
                                if (mask != null) MagButton("Clear key", { viewModel.clearDebrid(p) }, enabled = !form.busy)
                            }
                        }
                    }
                }
                item {
                    val lines = listOfNotNull(
                        keys.weTrakrAppKeyMask?.let { "App key $it" },
                        if (keys.weTrakrSignedIn) "Account signed in" else if (keys.hasWeTrakrAppKey) "Account not signed in" else null,
                        if (queued > 0) "$queued scrobble${if (queued == 1) "" else "s"} waiting" + if (keys.isWeTrakrConfigured) "" else " (sent once WeTrakr is set up)" else null,
                    )
                    KeyCard("WeTrakr", "Scrobbling films and episodes you watch", keys.weTrakrStatus, lines, keys.weTrakrMessage, form.weTrakrResult ?: form.signInMessage) {
                        TvTextField(form.weTrakrKey, { v -> viewModel.edit { it.copy(weTrakrKey = v) } }, "WeTrakr app key", Modifier.fillMaxWidth(), isPassword = true, onScreenKeyboard = true)
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MagButton(if (form.weTrakrKey.isBlank()) "Test connection" else "Test and save", viewModel::testWeTrakr, enabled = !form.busy && (keys.hasWeTrakrAppKey || form.weTrakrKey.isNotBlank()))
                            if (keys.hasWeTrakrAppKey && !keys.weTrakrSignedIn) MagButton(if (form.signIn == null) "Sign in" else "Cancel sign-in", if (form.signIn == null) viewModel::signIn else viewModel::cancelSignIn)
                            if (keys.weTrakrSignedIn) MagButton("Sign out", viewModel::signOut, enabled = !form.busy)
                            if (keys.hasWeTrakrAppKey) MagButton("Clear", viewModel::clearWeTrakr, enabled = !form.busy)
                        }
                    }
                }
            }
            Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val code = form.signIn
                if (code != null) SignInCard(code) else PhoneCard(phone, viewModel::newPhoneCode)
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Where to get free keys", style = MaterialTheme.typography.titleMedium)
                        Hint("TMDB", "themoviedb.org → sign up → Settings → API → request a key (personal use). Paste the API key or the read access token.")
                        Hint("OMDb", "omdbapi.com/apikey.aspx → free tier, key arrives by e-mail.")
                        Hint("YouTube", "console.cloud.google.com → a project → enable YouTube Data API v3 → Credentials → API key. Each highlights search uses 100 of the free 10,000 daily units.")
                        Hint("WeTrakr", "Register your own app with WeTrakr (see api.wetrakr.com, app keys are issued on request) and copy its app key. Then Sign in here with your WeTrakr account.")
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyCard(title: String, purpose: String, status: KeyStatus, saved: List<String>, statusMessage: String?, result: String?, content: @Composable () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                StatusBadge(status)
                Text(purpose, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.weight(1f))
            }
            if (saved.isNotEmpty()) Text(saved.metaLine(), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            statusMessage?.takeIf { status == KeyStatus.INVALID }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Warning) }
            content()
            result?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) }
        }
    }
}

@Composable
private fun StatusBadge(status: KeyStatus) {
    val color = when (status) {
        KeyStatus.CONNECTED -> MagColors.Ok
        KeyStatus.INVALID -> MagColors.Live
        KeyStatus.SAVED -> MagColors.Warning
        KeyStatus.NOT_CONFIGURED -> MagColors.Mute
    }
    Row(
        Modifier.clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(status.label, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
private fun PhoneCard(s: CompanionUiState, onNewCode: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text("Paste keys from your phone", style = MaterialTheme.typography.titleMedium)
            when {
                s.error != null -> Text(s.error, color = MagColors.Live)
                s.qrUrl == null -> Text("Starting…", color = MagColors.TextSecondary)
                else -> {
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).padding(10.dp)) { QrCode(s.qrUrl, Modifier.size(200.dp)) }
                    Text("Scan, or open ${s.address} and enter ${s.code.chunked(3).joinToString(" ")}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    Text("Then open the API keys tab. Code valid ${s.secondsLeft / 60}:${"%02d".format(s.secondsLeft % 60)}; same network only, encrypted.", style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
                    MagButton("New code", onNewCode, compact = true)
                }
            }
        }
    }
}

@Composable
private fun SignInCard(code: DeviceCode) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text("Sign in to WeTrakr", style = MaterialTheme.typography.titleMedium)
            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).padding(10.dp)) { QrCode(code.qrUrl, Modifier.size(200.dp)) }
            Text("Scan, or open wetrakr.com/activate and enter", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            Text(code.userCode, style = MaterialTheme.typography.displaySmall)
            Text("Waiting for you to allow MagStrem on WeTrakr…", style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
        }
    }
}

@Composable
private fun Hint(name: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 2.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
    }
}
