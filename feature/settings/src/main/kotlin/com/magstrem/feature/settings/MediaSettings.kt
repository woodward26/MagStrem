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
import com.magstrem.core.model.metaLine

enum class MediaServerKind { JELLYFIN, SMB, ADDON }

// ---------- Media sources list ----------

data class MediaSourcesUiState(
    val sources: List<MediaSourceInfo> = emptyList(),
    val pendingDelete: Long? = null,
    /** "sourceId:MOVIE" / "sourceId:SERIES": a source switched off for that tab. */
    val excluded: Set<String> = emptySet(),
    /** What the remote's on-demand button opens: MOVIE, SERIES or LAST. */
    val landing: String = "MOVIE",
    /** Each add-on's movie and series catalogs (row id, name, tab), for the row switches. */
    val catalogs: Map<Long, List<CatalogRowInfo>> = emptyMap(),
    val hiddenRows: Set<String> = emptySet(),
    /** Add-on source ids, preferred first (the sources list shows add-ons in this order). */
    val addonOrder: List<Long> = emptyList(),
    /** Every on-demand source (provider, servers, add-ons), in the viewer's order: Movies and TV Shows list them so. */
    val sourceOrder: List<Long> = emptyList(),
    /** What each add-on offers (links, subtitles), from its manifest; missing while it loads or cannot be read. */
    val abilities: Map<Long, com.magstrem.core.data.media.AddonAbilities> = emptyMap(),
    /** Which links films and episodes play from. */
    val links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
    /** Title pages list only streams that play here. */
    val onlyPlayable: Boolean = true,
) {
    /** Sources in the viewer's order (as Movies and TV Shows list them). */
    val ordered: List<MediaSourceInfo> get() = sourceOrder.mapNotNull { id -> sources.firstOrNull { it.id == id } }

    /** Add-ons only, in the viewer's order. */
    val addons: List<MediaSourceInfo> get() = sources.filter { it.type == com.magstrem.core.model.MediaSourceType.ADDON }

    fun shows(sourceId: Long, type: com.magstrem.core.model.VodContentType) = "$sourceId:${type.name}" !in excluded
}

/** One add-on catalog as a row the viewer can show or hide. */
data class CatalogRowInfo(val rowId: String, val name: String, val tab: String)

/** The choices for the on-demand button, in the order the setting cycles through them. */
internal val VOD_LANDINGS = listOf("MOVIE" to "Movies", "SERIES" to "TV Shows", "LAST" to "The tab used last")

@HiltViewModel
class MediaSourcesViewModel @Inject constructor(
    private val repo: MediaSourceRepository,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
    private val library: com.magstrem.core.data.media.LibraryRepository,
) : ViewModel() {
    private val pending = MutableStateFlow<Long?>(null)
    private val catalogs = MutableStateFlow<Map<Long, List<CatalogRowInfo>>>(emptyMap())
    private val abilities = MutableStateFlow<Map<Long, com.magstrem.core.data.media.AddonAbilities>>(emptyMap())
    val state: StateFlow<MediaSourcesUiState> = combine(
        combine(repo.observe(), pending, settings.vodExcluded, settings.vodLanding) { s, p, ex, landing -> MediaSourcesUiState(s, p, ex, landing) },
        combine(catalogs, abilities, ::Pair), settings.hiddenRows, settings.sourceOrder,
        combine(settings.vodLinks, settings.onlyPlayable, ::Pair),
    ) { base, (cats, abl), hidden, order, (links, onlyPlayable) ->
        // Add-ons listed in the viewer's order of preference, after the servers and shares.
        val (addons, others) = base.sources.partition { it.type == com.magstrem.core.model.MediaSourceType.ADDON }
        val sorted = com.magstrem.core.model.RowLayout.arrange(addons, order.map { it.toString() }) { it.id.toString() }
        val all = com.magstrem.core.model.RowLayout.arrange(base.sources, order.map { it.toString() }) { it.id.toString() }
        base.copy(
            sources = others + sorted, catalogs = cats, hiddenRows = hidden, addonOrder = sorted.map { it.id },
            sourceOrder = all.map { it.id }, abilities = abl, links = links, onlyPlayable = onlyPlayable,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaSourcesUiState())

    init {
        viewModelScope.launch { runCatching { repo.ensureXtreamSources() } }
        // Each add-on's movie and series catalogs, for the row switches (other catalog types are not rows).
        viewModelScope.launch {
            repo.observe().collect { list ->
                catalogs.value = list.filter { it.type == com.magstrem.core.model.MediaSourceType.ADDON }.associate { src ->
                    src.id to runCatching { library.libraries(src.id) }.getOrDefault(emptyList()).mapNotNull { lib ->
                        com.magstrem.core.data.media.CatalogShelf.typeOf(lib.kind)?.let { t ->
                            CatalogRowInfo(com.magstrem.core.data.media.CatalogShelf.idOf(src.id, lib.id), lib.name, if (t == com.magstrem.core.model.VodContentType.SERIES) "TV Shows" else "Movies")
                        }
                    }
                }
                abilities.value = runCatching { repo.addonAbilities() }.getOrDefault(emptyMap())
            }
        }
    }

    /**
     * Moves an add-on earlier (-1) or later (+1) among the add-ons: its streams win ties with other add-ons' streams of
     * the same quality, its section comes first on title pages, and its catalog rows come first on the tabs (until rows
     * are put in order by hand). Providers and servers keep their places in the order of sources.
     */
    fun moveAddon(id: Long, delta: Int) {
        val s = state.value
        val addons = com.magstrem.core.model.RowLayout.move(s.addonOrder.map { it.toString() }, id.toString(), delta).map { it.toLong() }
        // The add-ons' slots in the full order take the add-ons' new order.
        val queue = ArrayDeque(addons)
        val full = s.sourceOrder.map { sid -> if (sid in s.addonOrder) queue.removeFirst() else sid }
        viewModelScope.launch { settings.setSourceOrder(full) }
    }

    /**
     * Moves any source earlier (-1) or later (+1) in the order of sources: Movies and TV Shows list their sources in
     * this order and open on the first, so the provider's categories or an add-on's catalogs come first.
     */
    fun moveSource(id: Long, delta: Int) {
        val ids = state.value.sourceOrder.map { it.toString() }
        viewModelScope.launch { settings.setSourceOrder(com.magstrem.core.model.RowLayout.move(ids, id.toString(), delta).map { it.toLong() }) }
    }

    fun cycleLinks() { viewModelScope.launch { settings.setVodLinks(state.value.links.next()) } }

    fun toggleOnlyPlayable() { viewModelScope.launch { settings.setOnlyPlayable(!state.value.onlyPlayable) } }

    /** Shows or hides one catalog row on its tab; the tab updates at once. */
    fun toggleRow(rowId: String) {
        val hidden = rowId in state.value.hiddenRows
        viewModelScope.launch { settings.setRowHidden(rowId, !hidden) }
    }

    /** A source's titles of one type on or off in that tab (the tab gathers again on its own). */
    fun toggleType(sourceId: Long, type: com.magstrem.core.model.VodContentType) {
        val on = state.value.shows(sourceId, type)
        viewModelScope.launch { settings.setVodSourceEnabled(sourceId, type, !on) }
    }

    fun cycleLanding() {
        val i = VOD_LANDINGS.indexOfFirst { it.first == state.value.landing }
        viewModelScope.launch { settings.setVodLanding(VOD_LANDINGS[(i + 1) % VOD_LANDINGS.size].first) }
    }

    fun delete(id: Long) {
        if (pending.value != id) { pending.value = id; return }
        pending.value = null
        viewModelScope.launch { repo.delete(id); library.forgetCatalogs(id) }
    }
}

@Composable
fun MediaSourcesScreen(
    onAdd: (MediaServerKind) -> Unit,
    onPlex: () -> Unit,
    onMetadata: () -> Unit,
    onEditRows: (com.magstrem.core.model.VodContentType) -> Unit = {},
    viewModel: MediaSourcesViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp)) {
                    Text("Media servers", style = MaterialTheme.typography.displaySmall)
                    Text("Movies and series from your own servers and shares. Logins are stored encrypted on this TV.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            item {
                com.magstrem.core.designsystem.SettingRow(
                    "On-demand button opens", VOD_LANDINGS.firstOrNull { it.first == s.landing }?.second ?: "Movies", onClick = viewModel::cycleLanding,
                    subtitle = "Which tab the remote's on-demand button opens: Movies, TV Shows, or the one you used last (kept when the TV restarts).",
                )
            }
            item {
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MagButton("Rows on Movies", { onEditRows(com.magstrem.core.model.VodContentType.MOVIE) })
                    MagButton("Rows on TV Shows", { onEditRows(com.magstrem.core.model.VodContentType.SERIES) })
                    Text("Order, hide or merge rows", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                }
            }
            items(s.sources, key = { it.id }) { src ->
                val rows = s.catalogs[src.id].orEmpty()
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(src.name, style = MaterialTheme.typography.titleMedium)
                            Text(listOfNotNull(src.type.label, src.address).metaLine(), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                            src.lastError?.let { Text("Last error: $it", style = MaterialTheme.typography.labelMedium, color = MagColors.Live) }
                        }
                        // Which tabs this source's titles appear in.
                        for (type in com.magstrem.core.model.VodContentType.entries) {
                            val label = if (type == com.magstrem.core.model.VodContentType.SERIES) "TV Shows" else "Movies"
                            MagButton("$label: " + if (s.shows(src.id, type)) "on" else "off", { viewModel.toggleType(src.id, type) })
                        }
                        // Add-ons in order of preference: earlier wins ties and is listed first.
                        val place = s.addonOrder.indexOf(src.id)
                        if (place >= 0 && s.addonOrder.size > 1) {
                            Text("Preference ${place + 1} of ${s.addonOrder.size}", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                            MagButton("Earlier", { viewModel.moveAddon(src.id, -1) }, enabled = place > 0, compact = true)
                            MagButton("Later", { viewModel.moveAddon(src.id, 1) }, enabled = place < s.addonOrder.lastIndex, compact = true)
                        }
                        if (src.type != com.magstrem.core.model.MediaSourceType.XTREAM) {
                            MagButton(if (s.pendingDelete == src.id) "Press again to remove" else "Remove", { viewModel.delete(src.id) })
                        } else Text("Managed with its playlist", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                    }
                }
                // An add-on's catalogs: each is its own row on its tab, shown or hidden here.
                if (rows.isNotEmpty()) Column(Modifier.padding(start = 24.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    rows.forEach { r ->
                        com.magstrem.core.designsystem.SwitchRow(r.name, r.rowId !in s.hiddenRows, { viewModel.toggleRow(r.rowId) }, subtitle = "Row on ${r.tab}")
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.tvRowGroup().padding(top = 8.dp)) {
                    MagButton("Add Jellyfin / Emby", { onAdd(MediaServerKind.JELLYFIN) })
                    MagButton("Link Plex", onPlex)
                    MagButton("Add network share (SMB)", { onAdd(MediaServerKind.SMB) })
                    MagButton("Add add-on", { onAdd(MediaServerKind.ADDON) })
                    MagButton("API keys", onMetadata)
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
