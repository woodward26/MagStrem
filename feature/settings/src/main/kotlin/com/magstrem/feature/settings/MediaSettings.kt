package com.magstrem.feature.settings

import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.magstrem.core.common.Redaction
import com.magstrem.core.data.media.MediaSourceRepository
import com.magstrem.core.data.media.MetadataKeys
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.MediaSourceInfo
import com.magstrem.core.model.PlexLinkCode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class MediaServerKind { JELLYFIN, SMB, ADDON }

// ---------- Media sources list ----------

data class MediaSourcesUiState(val sources: List<MediaSourceInfo> = emptyList(), val pendingDelete: Long? = null)

@HiltViewModel
class MediaSourcesViewModel @Inject constructor(private val repo: MediaSourceRepository) : ViewModel() {
    private val pending = MutableStateFlow<Long?>(null)
    val state: StateFlow<MediaSourcesUiState> = combine(repo.observe(), pending) { s, p -> MediaSourcesUiState(s, p) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaSourcesUiState())

    init { viewModelScope.launch { runCatching { repo.ensureXtreamSources() } } }

    fun delete(id: Long) {
        if (pending.value != id) { pending.value = id; return }
        pending.value = null
        viewModelScope.launch { repo.delete(id) }
    }
}

@Composable
fun MediaSourcesScreen(onAdd: (MediaServerKind) -> Unit, onPlex: () -> Unit, onMetadata: () -> Unit, viewModel: MediaSourcesViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Media servers", style = MaterialTheme.typography.displaySmall)
                    Text("Movies and series from your own servers and shares. Logins are stored encrypted on this TV.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            items(s.sources, key = { it.id }) { src ->
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(src.name, style = MaterialTheme.typography.titleMedium)
                            Text(listOfNotNull(src.type.label, src.address).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                            src.lastError?.let { Text("Last error: $it", style = MaterialTheme.typography.labelMedium, color = MagColors.Live) }
                        }
                        if (src.type != com.magstrem.core.model.MediaSourceType.XTREAM) {
                            MagButton(if (s.pendingDelete == src.id) "Press again to remove" else "Remove", { viewModel.delete(src.id) })
                        } else Text("Managed with its playlist", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.tvRowGroup().padding(top = 8.dp)) {
                    MagButton("Add Jellyfin / Emby", { onAdd(MediaServerKind.JELLYFIN) })
                    MagButton("Link Plex", onPlex)
                    MagButton("Add network share (SMB)", { onAdd(MediaServerKind.SMB) })
                    MagButton("Add add-on", { onAdd(MediaServerKind.ADDON) })
                    MagButton("Metadata keys", onMetadata)
                }
            }
        }
    }
}

// ---------- Add Jellyfin/Emby or SMB ----------

data class AddServerState(
    val kind: MediaServerKind,
    val name: String = "",
    val url: String = "",
    val user: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
    /** Add-ons: reviewed manifest, shown before installing. */
    val preview: com.magstrem.core.model.AddonPreview? = null,
)

@HiltViewModel
class AddServerViewModel @Inject constructor(savedState: SavedStateHandle, private val repo: MediaSourceRepository) : ViewModel() {
    private val _state = MutableStateFlow(AddServerState(runCatching { MediaServerKind.valueOf(savedState.get<String>("kind").orEmpty()) }.getOrDefault(MediaServerKind.JELLYFIN)))
    val state: StateFlow<AddServerState> = _state.asStateFlow()

    fun update(f: AddServerState.() -> AddServerState) = _state.update { it.f().copy(error = null, preview = if (it.f().url != it.url) null else it.preview) }

    /** Step 1 for add-ons: fetch and validate the manifest, then show what it provides. */
    private fun preview(url: String) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { repo.previewAddon(url) }
                .onSuccess { p -> _state.update { it.copy(busy = false, preview = p) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = Redaction.text(e.message ?: "Could not read the add-on")) } }
        }
    }

    fun submit() {
        val s = _state.value
        if (s.busy) return
        val problem = when {
            s.url.isBlank() -> "Enter the address"
            s.kind == MediaServerKind.JELLYFIN && s.user.isBlank() -> "Enter your user name"
            s.kind == MediaServerKind.SMB && !s.url.trim().let { it.startsWith("smb://") || it.startsWith("\\\\") } -> "Use smb://host/share (optionally /folder)"
            s.kind == MediaServerKind.ADDON && s.preview == null -> { preview(s.url); return }
            else -> null
        }
        if (problem != null) { _state.update { it.copy(error = problem) }; return }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                when (s.kind) {
                    MediaServerKind.JELLYFIN -> repo.addJellyfin(s.name, s.url, s.user, s.password)
                    MediaServerKind.SMB -> repo.addSmb(s.name, s.url, s.user.ifBlank { null }, s.password.ifBlank { null })
                    MediaServerKind.ADDON -> repo.addAddon(s.preview!!.manifestUrl)
                }
            }.onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = Redaction.text(e.message ?: "Could not connect")) } }
        }
    }
}

@Composable
fun AddServerScreen(onDone: () -> Unit, viewModel: AddServerViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onDone() }
    val jf = s.kind == MediaServerKind.JELLYFIN
    val addon = s.kind == MediaServerKind.ADDON
    AmbientBackground {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (jf) "Add Jellyfin or Emby" else if (addon) "Add an add-on" else "Add network share", style = MaterialTheme.typography.displaySmall)
            Text(
                when {
                    jf -> "The server type is detected automatically. Your password is sent once to sign in; only the resulting access token is stored (encrypted)."
                    addon -> "Paste the address of an add-on that uses the Stremio add-on protocol (https://…/manifest.json or stremio://…). Add-ons only describe catalogues, video links and subtitles; they cannot run code on this TV. MagStrem provides no add-ons or content: only add sources you are entitled to use."
                    else -> "SMB 2/3 shares on a NAS or computer. Leave the user empty for guest access. Video files are listed by folder."
                },
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
            val w = Modifier.width(720.dp)
            if (!addon) TvTextField(s.name, { v -> viewModel.update { copy(name = v) } }, "Name (optional)", w)
            TvTextField(
                s.url, { v -> viewModel.update { copy(url = v) } }, if (jf) "Server address" else if (addon) "Add-on address" else "Share address", w,
                placeholder = if (jf) "http://192.168.1.10:8096" else if (addon) "https://example.org/manifest.json" else "smb://nas.local/media", keyboardType = KeyboardType.Uri,
                imeAction = if (addon) ImeAction.Done else ImeAction.Next, onImeAction = { if (addon) viewModel.submit() },
            )
            if (!addon) {
                TvTextField(s.user, { v -> viewModel.update { copy(user = v) } }, if (jf) "User name" else "User (optional)", w)
                TvTextField(s.password, { v -> viewModel.update { copy(password = v) } }, "Password", w, isPassword = true, imeAction = ImeAction.Done, onImeAction = viewModel::submit)
            }
            s.preview?.let { p ->
                GlassPanel(w) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${p.name} ${p.version}", style = MaterialTheme.typography.titleLarge)
                        p.description?.let { Text(it, color = MagColors.TextSecondary) }
                        p.permissions.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        if (p.adult) Text("This add-on declares adult content.", color = MagColors.Warning)
                    }
                }
            }
            s.error?.let { Text(it, color = MagColors.Live, style = MaterialTheme.typography.bodyLarge) }
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                MagButton(if (addon) (if (s.preview == null) "Check add-on" else "Install") else "Connect", viewModel::submit, enabled = !s.busy)
                MagButton("Cancel", onDone, enabled = !s.busy)
                if (s.busy) LoadingSpinner(size = 28.dp)
            }
        }
    }
}

// ---------- Plex PIN link ----------

data class PlexLinkState(val code: PlexLinkCode? = null, val error: String? = null, val done: Boolean = false, val expired: Boolean = false)

@HiltViewModel
class PlexLinkViewModel @Inject constructor(private val repo: MediaSourceRepository) : ViewModel() {
    private val _state = MutableStateFlow(PlexLinkState())
    val state: StateFlow<PlexLinkState> = _state.asStateFlow()

    init { start() }

    fun start() {
        _state.value = PlexLinkState()
        viewModelScope.launch {
            val pin = runCatching { repo.startPlexLink() }.getOrElse { e -> _state.update { it.copy(error = "Could not reach plex.tv (${e.message})") }; return@launch }
            _state.update { it.copy(code = pin) }
            // Poll every 3 s until linked or the code expires.
            while (System.currentTimeMillis() < pin.expiresAt) {
                delay(3_000)
                val id = runCatching { repo.completePlexLink(pin) }.getOrElse { e -> _state.update { it.copy(error = e.message) }; return@launch }
                if (id != null) { _state.update { it.copy(done = true) }; return@launch }
            }
            _state.update { it.copy(expired = true) }
        }
    }
}

@Composable
fun PlexLinkScreen(onDone: () -> Unit, viewModel: PlexLinkViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onDone() }
    AmbientBackground {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Link your Plex account", style = MaterialTheme.typography.displaySmall)
            Text("On your phone or computer, open  plex.tv/link  and enter this code:", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
            when {
                s.error != null -> { Text(s.error!!, color = MagColors.Live); MagButton("Try again", viewModel::start) }
                s.expired -> { Text("The code expired.", color = MagColors.Warning); MagButton("Get a new code", viewModel::start) }
                s.code == null -> LoadingSpinner()
                else -> {
                    GlassPanel(padding = PaddingValues(horizontal = 48.dp, vertical = 20.dp)) {
                        Text(s.code!!.code, style = MaterialTheme.typography.displaySmall.copy(fontSize = MaterialTheme.typography.displaySmall.fontSize * 1.6f), color = LocalMagAccent.current.color)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        LoadingSpinner(size = 22.dp); Text("Waiting for you to enter the code…", color = MagColors.TextSecondary)
                    }
                }
            }
            MagButton("Cancel", onDone)
        }
    }
}

// ---------- Metadata keys ----------

data class MetadataKeysUi(val keys: MetadataKeys = MetadataKeys(false, false), val tmdb: String = "", val omdb: String = "", val saved: Boolean = false)

@HiltViewModel
class MetadataKeysViewModel @Inject constructor(private val repo: MetadataRepository) : ViewModel() {
    private val form = MutableStateFlow(MetadataKeysUi())
    val state: StateFlow<MetadataKeysUi> = combine(repo.keys, form) { k, f -> f.copy(keys = k) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MetadataKeysUi())

    init { viewModelScope.launch { repo.refreshKeyState() } }

    fun setTmdb(v: String) = form.update { it.copy(tmdb = v, saved = false) }
    fun setOmdb(v: String) = form.update { it.copy(omdb = v, saved = false) }

    /** Empty fields keep the existing key; use Clear to remove one. */
    fun save() = viewModelScope.launch {
        val f = form.value
        repo.setKeys(f.tmdb.ifBlank { null }, f.omdb.ifBlank { null })
        form.value = MetadataKeysUi(saved = true)
    }

    fun clear(tmdb: Boolean) = viewModelScope.launch { if (tmdb) repo.setKeys("", null) else repo.setKeys(null, "") }
}

@Composable
fun MetadataKeysScreen(viewModel: MetadataKeysViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Metadata", style = MaterialTheme.typography.displaySmall)
            Text(
                "MagStrem does not ship API keys. With your own free keys it adds posters, cast, similar titles and ratings. " +
                    "TMDB (themoviedb.org → Settings → API) gives details and TMDB user scores; OMDb (omdbapi.com) gives IMDb, Rotten Tomatoes and Metacritic scores. " +
                    "Ratings a source does not publish are never shown.",
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.width(980.dp),
            )
            val w = Modifier.width(720.dp)
            Row(Modifier.tvRowGroup(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.tmdb, viewModel::setTmdb, "TMDB API key or read access token" + if (s.keys.hasTmdb) " (saved)" else "", w, isPassword = true)
                if (s.keys.hasTmdb) MagButton("Clear", { viewModel.clear(tmdb = true) })
            }
            Row(Modifier.tvRowGroup(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.omdb, viewModel::setOmdb, "OMDb API key" + if (s.keys.hasOmdb) " (saved)" else "", w, isPassword = true, imeAction = ImeAction.Done, onImeAction = { viewModel.save() })
                if (s.keys.hasOmdb) MagButton("Clear", { viewModel.clear(tmdb = false) })
            }
            s.keys.lastError?.let { Text("Last metadata error: $it", color = MagColors.Live) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MagButton("Save", { viewModel.save() })
                if (s.saved) Text("Saved", color = MagColors.Success)
            }
        }
    }
}
