package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.onboarding.Detection
import com.magstrem.core.data.onboarding.PlaylistKind
import com.magstrem.core.data.onboarding.PlaylistProbe
import com.magstrem.core.data.onboarding.ProbeResult
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.net.URI
import javax.inject.Inject

@Serializable data object OnboardingRoute

/** When the setup wizard opens on its own: a TV with no playlist whose owner has not finished or skipped it. */
object OnboardingGate {
    fun shouldStart(playlistCount: Int, wizardDone: Boolean): Boolean = playlistCount == 0 && !wizardDone
}

enum class OnboardingStep(val title: String) {
    WELCOME("Welcome"), TYPE("Your playlist"), DETAILS("Details"), TEST("Connection"), EPG("TV guide"), REVIEW("Review"), DONE("Importing");

    /** "Step 2 of 6" (Welcome and the last screen are not counted). */
    val number: Int get() = ordinal
}

/** The two playlist types this app imports. MAC portals are recognised only to explain why they are not supported. */
enum class WizardType(val label: String) { XTREAM("Xtream Codes"), M3U("M3U link") }

enum class WizardField { URL, USERNAME, PASSWORD, EPG }

/** Inline checks, run when a field loses the cursor and again before moving on. Each message names the actual problem. */
object WizardValidation {
    fun check(type: WizardType, field: WizardField, url: String, username: String, password: String, epgUrl: String): String? = when (field) {
        WizardField.URL -> urlProblem(url, bareHostOk = type == WizardType.XTREAM)
        WizardField.USERNAME -> if (type == WizardType.XTREAM && username.isBlank()) "Enter the username your provider gave you" else null
        WizardField.PASSWORD -> if (type == WizardType.XTREAM && password.isEmpty()) "Enter the password your provider gave you" else null
        WizardField.EPG -> if (epgUrl.isBlank()) null else urlProblem(epgUrl, bareHostOk = false)
    }

    fun all(type: WizardType, url: String, username: String, password: String): Map<WizardField, String> =
        listOf(WizardField.URL, WizardField.USERNAME, WizardField.PASSWORD).mapNotNull { f -> check(type, f, url, username, password, "")?.let { f to it } }.toMap()

    private fun urlProblem(raw: String, bareHostOk: Boolean): String? {
        val v = raw.trim()
        if (v.isEmpty()) return "Enter the address"
        if (!bareHostOk && "://" !in v) return "Start the address with http:// or https://"
        val uri = runCatching { URI(if ("://" in v) v else "http://$v") }.getOrNull() ?: return "That is not a web address"
        if (uri.scheme != "http" && uri.scheme != "https") return "Only http:// or https:// addresses work (this one starts with ${uri.scheme}://)"
        if (uri.host.isNullOrBlank()) return "The address has no server name"
        return null
    }
}

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val type: WizardType? = null,
    /** "I'm not sure": the pasted address, what was found, and whether it is still looking. */
    val detectInput: String = "",
    val detectNote: String? = null,
    val detecting: Boolean = false,
    /** Shown when the viewer picked, or detection found, a MAC portal. */
    val portalNote: Boolean = false,
    val name: String = "",
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val epgUrl: String = "",
    val errors: Map<WizardField, String> = emptyMap(),
    val testing: Boolean = false,
    val test: ProbeResult? = null,
    val epgTesting: Boolean = false,
    val epgTest: ProbeResult? = null,
    val committing: Boolean = false,
    val commitError: String? = null,
    val playlistId: Long? = null,
    /** The imported playlist as stored (channel count, last error), followed live on the last screen. */
    val playlist: Playlist? = null,
    /** What is set up so far, for the start screen's list: playlists, add-ons, a TMDB key. */
    val playlistCount: Int = 0,
    val firstPlaylist: Playlist? = null,
    val addonCount: Int = 0,
    val tmdbSaved: Boolean = false,
) {
    /** Anything added at all: the start screen then offers Start watching instead of Skip. */
    val anythingAdded: Boolean get() = playlistCount > 0 || addonCount > 0 || tmdbSaved
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val probe: PlaylistProbe,
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val scheduler: RefreshScheduler,
    private val settings: SettingsRepository,
    private val mediaSources: com.magstrem.core.data.media.MediaSourceRepository,
    private val secrets: com.magstrem.core.data.integrations.IntegrationSecrets,
) : ViewModel() {
    // Only the step, the type and the saved playlist survive process death: never the password or a URL with a login in it.
    private val _state = MutableStateFlow(
        OnboardingState(
            step = saved.get<String>(KEY_STEP)?.let { runCatching { OnboardingStep.valueOf(it) }.getOrNull() } ?: OnboardingStep.WELCOME,
            type = saved.get<String>(KEY_TYPE)?.let { runCatching { WizardType.valueOf(it) }.getOrNull() },
            playlistId = saved.get<Long>(KEY_PLAYLIST),
        ).let { s ->
            // Back after a restart with the fields gone: start the details again rather than test nothing.
            if (s.playlistId == null && s.step > OnboardingStep.DETAILS) s.copy(step = OnboardingStep.DETAILS) else s
        },
    )
    val state: StateFlow<OnboardingState> = _state.asStateFlow()
    private val followed = MutableStateFlow(_state.value.playlistId)

    init {
        @OptIn(ExperimentalCoroutinesApi::class)
        viewModelScope.launch {
            followed.flatMapLatest { id -> if (id == null) emptyFlow() else playlists.observe().map { list -> list.firstOrNull { it.id == id } } }
                .collect { p -> _state.update { it.copy(playlist = p) } }
        }
        viewModelScope.launch { playlists.observe().collect { l -> _state.update { it.copy(playlistCount = l.size, firstPlaylist = l.firstOrNull()) } } }
        viewModelScope.launch {
            mediaSources.observe().collect { l -> _state.update { it.copy(addonCount = l.count { s -> s.type == com.magstrem.core.model.MediaSourceType.ADDON }) } }
        }
        refreshKeys()
    }

    /** Coming back from the key screen: is a TMDB key saved now? */
    fun refreshKeys() {
        viewModelScope.launch {
            val saved = runCatching { secrets.isSaved(com.magstrem.core.data.integrations.SecretKind.TMDB_API_KEY) }.getOrDefault(false)
            _state.update { it.copy(tmdbSaved = saved) }
        }
    }

    /** The start screen again (after a playlist was added, to add add-ons or keys too). */
    fun toStart() = go(OnboardingStep.WELCOME)

    /** Start watching from the start screen: the wizard does not come back on its own. */
    fun finish(onDone: () -> Unit) = viewModelScope.launch { settings.setOnboardingDone(); onDone() }

    private fun go(step: OnboardingStep) {
        saved[KEY_STEP] = step.name
        _state.update { it.copy(step = step) }
    }

    fun start() = go(OnboardingStep.TYPE)

    /** Skip: nothing is added and the wizard does not come back on its own (Home still offers it). */
    fun skip(onDone: () -> Unit) = viewModelScope.launch { settings.setOnboardingDone(); onDone() }

    /** [note]: what Work it out found, shown on the details screen; a type chosen by hand clears the old note. */
    fun choose(type: WizardType, note: String? = null) {
        saved[KEY_TYPE] = type.name
        _state.update { it.copy(type = type, portalNote = false, detectNote = note, errors = emptyMap(), test = null) }
        go(OnboardingStep.DETAILS)
    }

    fun choosePortal() = _state.update { it.copy(portalNote = true) }

    fun update(change: OnboardingState.() -> OnboardingState) = _state.update { it.change() }

    /** "I'm not sure": looks at the pasted address (and its first bytes) and fills in what it can. */
    fun detect() {
        val input = _state.value.detectInput
        if (input.isBlank()) { _state.update { it.copy(detectNote = "Paste or type the address first, then choose Work it out.") }; return }
        _state.update { it.copy(detecting = true, detectNote = null, portalNote = false) }
        viewModelScope.launch {
            when (val d = probe.detect(input)) {
                is Detection.Found -> when (d.kind) {
                    PlaylistKind.PORTAL -> _state.update { it.copy(detecting = false, portalNote = true, detectNote = d.reason) }
                    PlaylistKind.XTREAM -> {
                        val login = d.login
                        _state.update {
                            it.copy(
                                detecting = false,
                                url = login?.server ?: input.trim().substringBefore("/player_api.php"),
                                username = login?.username ?: it.username, password = login?.password ?: it.password,
                            )
                        }
                        choose(WizardType.XTREAM, d.reason)
                    }
                    PlaylistKind.M3U -> { _state.update { it.copy(detecting = false, url = input.trim()) }; choose(WizardType.M3U, d.reason) }
                }
                is Detection.Unknown -> _state.update { it.copy(detecting = false, detectNote = d.reason + " Choose Xtream Codes or M3U link above.") }
            }
        }
    }

    /** A field lost the cursor: show its problem now, or clear it. */
    fun blur(field: WizardField) {
        val s = _state.value
        val type = s.type ?: return
        val value = when (field) { WizardField.URL -> s.url; WizardField.USERNAME -> s.username; WizardField.PASSWORD -> s.password; WizardField.EPG -> s.epgUrl }
        // Passing an empty field on the way down is not a mistake yet: Test connection says what is missing. (An error
        // appearing under each field passed pushed the page about while the cursor moved.)
        if (value.isEmpty()) { _state.update { it.copy(errors = it.errors - field) }; return }
        val problem = WizardValidation.check(type, field, s.url, s.username, s.password, s.epgUrl)
        _state.update { it.copy(errors = if (problem == null) it.errors - field else it.errors + (field to problem)) }
    }

    /** Details → Connection: checks every field, then tests the playlist for real. */
    fun test() {
        val s = _state.value
        val type = s.type ?: return
        val errors = WizardValidation.all(type, s.url, s.username, s.password)
        if (errors.isNotEmpty()) { _state.update { it.copy(errors = errors) }; return }
        _state.update { it.copy(errors = emptyMap(), testing = true, test = null) }
        go(OnboardingStep.TEST)
        viewModelScope.launch {
            val r = when (type) {
                WizardType.XTREAM -> probe.xtream(s.url, s.username, s.password)
                WizardType.M3U -> probe.m3u(s.url.trim())
            }
            _state.update { it.copy(testing = false, test = r) }
        }
    }

    fun toEpg() = go(OnboardingStep.EPG)

    fun testEpg() {
        val s = _state.value
        WizardValidation.check(WizardType.M3U, WizardField.EPG, "", "", "", s.epgUrl)?.let { p -> _state.update { it.copy(errors = it.errors + (WizardField.EPG to p)) }; return }
        _state.update { it.copy(epgTesting = true, epgTest = null, errors = it.errors - WizardField.EPG) }
        viewModelScope.launch {
            val r = probe.epg(s.epgUrl.trim())
            _state.update { it.copy(epgTesting = false, epgTest = r) }
        }
    }

    /** "Add a guide later": no guide address; Review next. */
    fun skipEpg() { _state.update { it.copy(epgUrl = "", epgTest = null) }; go(OnboardingStep.REVIEW) }

    fun toReview() = go(OnboardingStep.REVIEW)

    fun back() {
        val s = _state.value
        go(
            when (s.step) {
                OnboardingStep.TYPE -> OnboardingStep.WELCOME
                OnboardingStep.DETAILS -> OnboardingStep.TYPE
                OnboardingStep.TEST -> OnboardingStep.DETAILS
                OnboardingStep.EPG -> OnboardingStep.TEST
                OnboardingStep.REVIEW -> OnboardingStep.EPG
                else -> s.step
            },
        )
    }

    /**
     * Saves the playlist (and guide), then imports it in the background (WorkManager, so it carries on if the app is
     * closed). The playlist is kept even when the import fails, so Retry never means typing it all again.
     */
    fun commit() {
        val s = _state.value
        val type = s.type ?: return
        if (s.committing || s.playlistId != null) return
        _state.update { it.copy(committing = true, commitError = null) }
        viewModelScope.launch {
            runCatching {
                val name = s.name.ifBlank { defaultName(type, s.url) }
                val id = when (type) {
                    WizardType.XTREAM -> playlists.addXtream(name, s.url, s.username, s.password)
                    WizardType.M3U -> playlists.addM3u(name, s.url.trim(), s.epgUrl.trim().ifBlank { null }, null)
                }
                // Xtream brings its own guide; an extra address given here is added beside it.
                if (type == WizardType.XTREAM && s.epgUrl.isNotBlank()) epg.addSource("$name extra guide", s.epgUrl.trim())
                id
            }.onSuccess { id ->
                saved[KEY_PLAYLIST] = id
                followed.value = id
                settings.setOnboardingDone()
                scheduler.refreshNow(id)
                _state.update { it.copy(committing = false, playlistId = id) }
                go(OnboardingStep.DONE)
            }.onFailure { e ->
                _state.update { it.copy(committing = false, commitError = Redaction.text(com.magstrem.core.data.onboarding.PlaylistDetector.describe(e))) }
            }
        }
    }

    /** The import failed: try it again with what was saved. */
    fun retryImport() { _state.value.playlistId?.let(scheduler::refreshNow) }

    private fun defaultName(type: WizardType, url: String): String =
        runCatching { URI(if ("://" in url) url.trim() else "http://${url.trim()}").host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }
            ?: if (type == WizardType.XTREAM) "Xtream" else "Playlist"

    private companion object {
        const val KEY_STEP = "step"
        const val KEY_TYPE = "type"
        const val KEY_PLAYLIST = "playlist"
    }
}

/** Import progress as the last screen says it, from the stored playlist. */
fun importStatus(p: Playlist?): String = when {
    p == null -> "Saving…"
    p.lastError != null && p.channelCount == 0 -> "Import failed: ${p.lastError}"
    p.lastRefreshedAt == null -> "Importing channels… you can start watching as soon as they appear."
    else -> "Imported ${p.channelCount} channels." + (p.lastError?.let { " Last refresh had a problem: $it" } ?: "")
}

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    /** The one entry screen for an add-on address or a key (phone QR, paste or typed); it comes back here. */
    onEnterSecret: (com.magstrem.core.data.integrations.SecretKind) -> Unit = {},
    /** Every API key (OMDb, scrobbling…), as in Settings. */
    onOpenKeys: () -> Unit = {},
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = s.step != OnboardingStep.WELCOME && s.step != OnboardingStep.DONE) { viewModel.back() }
    // Back from the key or add-on screen: show what is saved now.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { viewModel.refreshKeys() }
    val first = remember { FocusRequester() }
    // The start list: back from an add-on or key screen, the cursor returns to the line it left from.
    val hubRows = remember { List(4) { FocusRequester() } }
    var hubRow by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(s.step) { (if (s.step == OnboardingStep.WELCOME) hubRows[hubRow] else first).requestWhenReady() }
    val w = Modifier.width(760.dp)
    // Read from across the room, like Settings: big rows, the focused row explains itself in full.
    androidx.compose.runtime.CompositionLocalProvider(com.magstrem.core.designsystem.LocalLargeRows provides true) {
    AmbientBackground {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 72.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (s.step != OnboardingStep.WELCOME && s.step != OnboardingStep.DONE) Tag("Step ${s.step.number} of 5 · ${s.step.title}")
            when (s.step) {
                OnboardingStep.WELCOME -> {
                    Text("Welcome to MagStrem AI", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "MagStrem plays what you already have; it comes with no channels or content. Add any of these now, in any " +
                            "order, and come back to this list after each one. Everything can be changed later in Settings.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = w,
                    )
                    // One list, top to bottom: Down always goes to the next line.
                    Column(w, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingRow(
                            "IPTV playlist",
                            s.firstPlaylist?.let { p -> if (s.playlistCount > 1) "${s.playlistCount} added" else "Added: ${p.name}" } ?: "Not yet",
                            { hubRow = 0; viewModel.start() }, Modifier.focusRequester(hubRows[0]),
                            subtitle = "An Xtream Codes login or an M3U link from your provider, with its TV guide. You do not need to know which; the next step can work it out.",
                        )
                        SettingRow(
                            "Stremio add-ons", if (s.addonCount == 0) "None yet" else "${s.addonCount} installed",
                            { hubRow = 1; onEnterSecret(com.magstrem.core.data.integrations.SecretKind.STREMIO_MANIFEST_URL) }, Modifier.focusRequester(hubRows[1]),
                            subtitle = "Catalogs that add rows to Movies and TV Shows, or links to play. Paste the add-on's address, type it, or send it from your phone. Add one at a time.",
                        )
                        SettingRow(
                            "TMDB API key", if (s.tmdbSaved) "Saved" else "Not set",
                            { hubRow = 2; onEnterSecret(com.magstrem.core.data.integrations.SecretKind.TMDB_API_KEY) }, Modifier.focusRequester(hubRows[2]),
                            subtitle = "Your own free key: posters, ratings, cast and trending titles for films and shows. Stored encrypted on this TV.",
                        )
                        SettingRow("More API keys", null, { hubRow = 3; onOpenKeys() }, Modifier.focusRequester(hubRows[3]), subtitle = "OMDb ratings, scrobbling and the other services you can connect with your own keys.")
                    }
                    Row(Modifier.tvRowGroup(atScreenEdge = false).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (s.anythingAdded) MagButton("Start watching", { viewModel.finish(onFinished) })
                        else MagButton("Skip for now", { viewModel.skip(onFinished) })
                    }
                }
                OnboardingStep.TYPE -> {
                    Text("What did your provider give you?", style = MaterialTheme.typography.displaySmall)
                    Column(w, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingRow("Xtream Codes", null, { viewModel.choose(WizardType.XTREAM) }, Modifier.focusRequester(first), subtitle = "A server address with a username and password.")
                        SettingRow("M3U link", null, { viewModel.choose(WizardType.M3U) }, subtitle = "One web address, often ending in .m3u or .m3u8.")
                        SettingRow("MAC portal (Stalker)", null, viewModel::choosePortal, subtitle = "A portal address tied to a device's MAC address.")
                    }
                    if (s.portalNote) Text(
                        "MAC portals are not supported: they tie the account to one device's MAC address, which this app does not imitate. " +
                            "Most providers also offer an M3U link or an Xtream Codes login for the same account; ask them for one.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.Amber, modifier = w,
                    )
                    Text("I'm not sure", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    TvTextField(s.detectInput, { v -> viewModel.update { copy(detectInput = v) } }, "Paste any address your provider sent", Modifier.width(720.dp), placeholder = "http://…", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, onImeAction = viewModel::detect, onScreenKeyboard = true)
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        MagButton("Work it out", viewModel::detect, enabled = !s.detecting)
                        if (s.detecting) LoadingSpinner(size = 28.dp)
                    }
                    s.detectNote?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = w) }
                }
                OnboardingStep.DETAILS -> {
                    val xtream = s.type == WizardType.XTREAM
                    Text(if (xtream) "Your Xtream Codes login" else "Your M3U link", style = MaterialTheme.typography.displaySmall)
                    s.detectNote?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.Sky) }
                    Field(s, WizardField.URL, viewModel, first) {
                        TvTextField(s.url, { v -> viewModel.update { copy(url = v, errors = errors - WizardField.URL) } }, if (xtream) "Server address" else "Playlist address", it,
                            placeholder = if (xtream) "http://provider.example:8080" else "https://provider.example/playlist.m3u", keyboardType = KeyboardType.Uri, onScreenKeyboard = true)
                    }
                    if (xtream) {
                        Field(s, WizardField.USERNAME, viewModel) { TvTextField(s.username, { v -> viewModel.update { copy(username = v, errors = errors - WizardField.USERNAME) } }, "Username", it, onScreenKeyboard = true) }
                        Field(s, WizardField.PASSWORD, viewModel) {
                            TvTextField(s.password, { v -> viewModel.update { copy(password = v, errors = errors - WizardField.PASSWORD) } }, "Password", it, isPassword = true, imeAction = ImeAction.Done, onImeAction = viewModel::test, onScreenKeyboard = true)
                        }
                    }
                    TvTextField(s.name, { v -> viewModel.update { copy(name = v) } }, "Name (optional)", Modifier.width(720.dp), placeholder = "My TV", onScreenKeyboard = true)
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        MagButton("Test connection", viewModel::test)
                        MagButton("Back", viewModel::back)
                    }
                    Text("Logins are stored encrypted on this TV and are never sent anywhere but your provider.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                }
                OnboardingStep.TEST -> {
                    Text("Testing the connection", style = MaterialTheme.typography.displaySmall)
                    when (val t = s.test) {
                        null -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { LoadingSpinner(size = 28.dp); Text("Contacting your provider…") }
                        is ProbeResult.Ok -> Text("✓ " + t.summary, style = MaterialTheme.typography.titleMedium, color = MagColors.Success)
                        is ProbeResult.Failed -> Text("✗ " + t.message, style = MaterialTheme.typography.titleMedium, color = MagColors.Live, modifier = w)
                    }
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (s.test is ProbeResult.Ok) MagButton("Next", viewModel::toEpg, modifier = Modifier.focusRequester(first))
                        if (s.test is ProbeResult.Failed) MagButton("Try again", viewModel::test, modifier = Modifier.focusRequester(first))
                        MagButton("Change details", viewModel::back)
                    }
                }
                OnboardingStep.EPG -> {
                    Text("TV guide", style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (s.type == WizardType.XTREAM) "Your Xtream provider's own guide is added automatically. You can add a second guide address here if you have one."
                        else "If your provider gave you a guide (XMLTV) address, add it here. Many M3U playlists name their guide themselves; then you can skip this.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = w,
                    )
                    Field(s, WizardField.EPG, viewModel, first) {
                        TvTextField(s.epgUrl, { v -> viewModel.update { copy(epgUrl = v, epgTest = null, errors = errors - WizardField.EPG) } }, "Guide address (optional)", it, placeholder = "https://provider.example/guide.xml.gz", keyboardType = KeyboardType.Uri, onScreenKeyboard = true)
                    }
                    when (val t = s.epgTest) {
                        is ProbeResult.Ok -> Text("✓ " + t.summary, color = MagColors.Success)
                        is ProbeResult.Failed -> Text("✗ " + t.message, color = MagColors.Live, modifier = w)
                        null -> if (s.epgTesting) LoadingSpinner(size = 28.dp)
                    }
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (s.epgUrl.isNotBlank() && s.epgTest !is ProbeResult.Ok) MagButton("Test guide", viewModel::testEpg, enabled = !s.epgTesting)
                        if (s.epgUrl.isNotBlank() && s.epgTest is ProbeResult.Ok) MagButton("Next", viewModel::toReview)
                        MagButton(if (s.type == WizardType.XTREAM && s.epgUrl.isBlank()) "Next" else "Add a guide later", viewModel::skipEpg)
                    }
                }
                OnboardingStep.REVIEW -> {
                    Text("Ready to add", style = MaterialTheme.typography.displaySmall)
                    Column(w, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingRow("Name", s.name.ifBlank { "(from the address)" }, {}, Modifier.focusRequester(first))
                        SettingRow("Type", s.type?.label, {})
                        SettingRow("Connection", (s.test as? ProbeResult.Ok)?.summary, {}, subtitle = "Channels are counted while they import.")
                        SettingRow(
                            "TV guide",
                            when {
                                s.epgUrl.isNotBlank() -> if (s.type == WizardType.XTREAM) "Provider's guide + one more" else "Your guide address"
                                s.type == WizardType.XTREAM -> "Provider's guide"
                                else -> "From the playlist, if it names one"
                            },
                            {},
                        )
                    }
                    s.commitError?.let { Text(it, color = MagColors.Live, style = MaterialTheme.typography.bodyLarge, modifier = w) }
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        MagButton("Add playlist", viewModel::commit, enabled = !s.committing)
                        MagButton("Back", viewModel::back, enabled = !s.committing)
                        if (s.committing) LoadingSpinner(size = 28.dp)
                    }
                }
                OnboardingStep.DONE -> {
                    val p = s.playlist
                    val failed = p?.lastError != null && p.channelCount == 0
                    Text(if (failed) "Saved, but the import failed" else "Playlist added", style = MaterialTheme.typography.displaySmall)
                    Text(importStatus(p), style = MaterialTheme.typography.bodyLarge, color = if (failed) MagColors.Live else MagColors.TextSecondary, modifier = w)
                    if (p != null && p.lastRefreshedAt == null && !failed) LoadingSpinner(size = 28.dp)
                    Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (failed) MagButton("Retry import", viewModel::retryImport, modifier = Modifier.focusRequester(first))
                        MagButton(if (failed) "Continue anyway" else "Start watching", onFinished, modifier = if (failed) Modifier else Modifier.focusRequester(first))
                        // Add-ons and keys next, from the start screen's list (the playlist shows there as added).
                        MagButton("Add add-ons or API keys", viewModel::toStart)
                    }
                    Text("The playlist stays saved either way; Settings → Playlists & sources can refresh or edit it.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = w)
                }
            }
        }
    }
    }
}

/** A text field with its inline error under it; the check runs when the cursor leaves the field. */
@Composable
private fun Field(s: OnboardingState, field: WizardField, viewModel: OnboardingViewModel, focus: FocusRequester? = null, content: @Composable (Modifier) -> Unit) {
    val had = remember { booleanArrayOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        content(
            Modifier.width(720.dp).let { if (focus != null) it.focusRequester(focus) else it }
                .onFocusChanged { f -> if (f.hasFocus) had[0] = true else if (had[0]) viewModel.blur(field) },
        )
        s.errors[field]?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Live) }
    }
}
