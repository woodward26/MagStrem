package com.magstrem.feature.settings

import com.magstrem.core.designsystem.QrCode
import androidx.compose.foundation.background
import com.magstrem.core.designsystem.Spacing
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.PillShape
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.SliderRow
import com.magstrem.core.designsystem.SwitchRow
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.BufferProfile
import java.text.DateFormat
import java.util.Date
import com.magstrem.core.model.metaLine

/** The settings rail: one entry per area, each with its own panel on the right. */
enum class SettingsSection(val title: String, val blurb: String) {
    SOURCES("Playlists & sources", "Your playlists, media servers, sports data, and setup from your phone."),
    ADDONS("Add-ons", "Catalog add-ons add rows to Movies and TV Shows; others find links to play. Choose their order and which links play."),
    GUIDE("EPG & guide", "Where the TV guide comes from, how it looks and how far ahead it reaches."),
    PLAYER("Player & buffering", "How channels start, buffer, fail over and keep playing."),
    AUDIO_VIDEO("Audio, video & codecs", "Refresh rate, picture shape, sound to your receiver, and this TV's decoders."),
    SUBTITLES("Subtitles", "Language, look and AI live captions."),
    INTERFACE("UI & on-screen display", "Banners, the channel list, Home, profiles and your remote."),
    APPEARANCE("Appearance & themes", "Theme, accent colour, how dense Home and the lists are, the info banner and text size."),
    BACKUP("Backup & keys", "Encrypted backup and restore, and your own API keys."),
    ABOUT("About", "This app and its licences."),

    /** Listed in debug builds only. */
    DEVELOPER("Developer options", "Debug builds only: ways to test the app without live data."),
}

private fun SettingsSection.icon(): ImageVector = when (this) {
    SettingsSection.SOURCES -> MagIcons.Channels
    SettingsSection.ADDONS -> MagIcons.OnDemand
    SettingsSection.GUIDE -> MagIcons.Guide
    SettingsSection.PLAYER -> MagIcons.Play
    SettingsSection.AUDIO_VIDEO -> MagIcons.Film
    SettingsSection.SUBTITLES -> MagIcons.News
    SettingsSection.INTERFACE -> MagIcons.Settings
    SettingsSection.APPEARANCE -> MagIcons.Globe
    SettingsSection.BACKUP -> MagIcons.History
    SettingsSection.ABOUT -> MagIcons.Info
    SettingsSection.DEVELOPER -> MagIcons.Settings
}

/**
 * Settings in two panes: the areas on the left (a rail), the selected area's settings on the right. Moving the
 * cursor along the rail shows each area at once; Right goes into it, Left (from the left edge) and Back come back
 * to the rail on the area being shown, and Back on the rail leaves Settings. Each pane keeps its place while you
 * look at other areas.
 */
@Composable
fun SettingsScreen(
    onAddSource: (SourceKind) -> Unit,
    onOpenEpgReview: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenHomeLayout: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenMediaSources: () -> Unit,
    onOpenMetadata: () -> Unit,
    onOpenSports: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenCompanion: () -> Unit,
    onOpenDeviceSetup: () -> Unit = {},
    onOpenGuideLook: () -> Unit = {},
    onOpenRemoteButtons: () -> Unit = {},
    onOpenSpatialPosters: () -> Unit = {},
    onOpenParental: () -> Unit = {},
    onOpenProviderHealth: () -> Unit = {},
    onOpenPerformanceCheck: () -> Unit = {},
    /** Install an add-on (the address entry screen: phone, paste or typed). */
    onAddAddon: () -> Unit = {},
    /** Row order, visibility and merged rows of Movies or TV Shows. */
    onEditRows: (com.magstrem.core.model.VodContentType) -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
    addons: MediaSourcesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val addonState by addons.state.collectAsStateWithLifecycle()
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val sleepLeft by viewModel.sleepMinutesLeft.collectAsStateWithLifecycle()
    val simulateLiveSports by viewModel.simulateLiveSports.collectAsStateWithLifecycle()
    // The developer area exists in debug builds only; a release build never lists it.
    val sections = remember { SettingsSection.entries.filter { it != SettingsSection.DEVELOPER || viewModel.developerOptionsAvailable } }
    var section by rememberSaveable { mutableStateOf(SettingsSection.SOURCES) }
    var paneFocused by remember { mutableStateOf(false) }
    val railFocus = remember { SettingsSection.entries.associateWith { FocusRequester() } }
    // Language lists slide in from the left; null when closed, else "audio" or "subtitles".
    var languagePicker by remember { mutableStateOf<String?>(null) }
    val audioLangRow = remember { FocusRequester() }
    val subtitleLangRow = remember { FocusRequester() }
    LaunchedEffect(section) { if (section == SettingsSection.BACKUP) viewModel.loadBackups() }
    val actions = SettingsActions(
        onAddSource, onOpenEpgReview, onOpenDiagnostics, onOpenProfiles, onOpenHomeLayout, onOpenHidden, onOpenMediaSources,
        onOpenMetadata, onOpenSports, onOpenLicenses, onOpenCaptions, onOpenCompanion, onOpenDeviceSetup, onOpenGuideLook, onOpenRemoteButtons, onOpenSpatialPosters, onOpenParental,
        onAudioLanguage = { languagePicker = "audio" }, onSubtitleLanguage = { languagePicker = "subtitles" },
        providerHealth = onOpenProviderHealth,
        performanceCheck = onOpenPerformanceCheck,
    )

    // Open drop-down lists (ChoiceRow) join these: Back closes the newest one before anything else.
    val backLayers = com.magstrem.core.designsystem.rememberBackLayers()
    androidx.compose.runtime.CompositionLocalProvider(
        com.magstrem.core.designsystem.LocalLargeRows provides true,
        com.magstrem.core.designsystem.LocalBackLayers provides backLayers,
    ) {
    AmbientBackground(
        Modifier.onBackKey {
            // Back closes an open list first; in a pane it returns to the rail; on the rail it leaves Settings
            // (not handled here).
            if (backLayers.dismissTop()) true
            else if (paneFocused && languagePicker == null) runCatching { railFocus.getValue(section).requestFocus() }.isSuccess else false
        },
    ) {
        Row(Modifier.fillMaxSize().padding(start = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) Spacing.SafeHorizontal else 28.dp, end = Spacing.SafeHorizontal, top = 30.dp, bottom = Spacing.SafeVertical), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            // ---- Rail (~28%) ----
            // Scrollable: with more areas than fit (Developer options in debug builds), an item below the edge would
            // otherwise be laid out with no size at the top left corner, and Left would land on it instead of the menu.
            // The scroll goes outside the focus restorer, so coming back from the pane still restores the area shown.
            // A held arrow walks the areas but never leaves the list (into the pane or the app's menu); see HeldKeys.
            Box(Modifier.weight(0.28f).fillMaxHeight().focusProperties { onExit = { if (com.magstrem.core.designsystem.HeldKeys.holdsSideways(requestedFocusDirection)) cancelFocusChange() } }.focusGroup()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).focusRestorer().focusGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(start = 6.dp, bottom = 12.dp)) {
                    Text("Settings", style = MaterialTheme.typography.displaySmall)
                    if (state.refreshing) LoadingSpinner(size = 20.dp)
                }
                sections.forEach { s ->
                    RailItem(
                        s, selected = s == section,
                        onFocus = { section = s },
                        modifier = Modifier.focusRequester(railFocus.getValue(s)),
                    )
                }
            }
            }
            // ---- Detail pane (~72%) ----
            Column(Modifier.weight(0.72f).fillMaxHeight().onFocusChanged { paneFocused = it.hasFocus }) {
                Text(section.title, style = MaterialTheme.typography.displaySmall)
                Text(section.blurb, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                // One list per area, each remembering its scroll and focus while another area is shown. Rows that hand
                // Left at their edge to "the rail" hand it to the settings rail (on the area shown), not the app's.
                androidx.compose.runtime.CompositionLocalProvider(com.magstrem.core.designsystem.LocalRailFocus provides railFocus.getValue(section)) {
                androidx.compose.runtime.key(section) {
                    val themePreview = remember { com.magstrem.core.designsystem.ThemePreviewSession() }
                    // Leaving the area drops any theme being previewed.
                    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { themePreview.cancel() } }
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LazyColumn(
                        // A held Left stays in the pane rather than walking on into the list of areas.
                        modifier = Modifier.weight(1f).fillMaxHeight().focusProperties { onExit = { if (com.magstrem.core.designsystem.HeldKeys.holdsSideways(requestedFocusDirection)) cancelFocusChange() } },
                        contentPadding = PaddingValues(bottom = 30.dp, end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (section) {
                            SettingsSection.SOURCES -> sourcesPane(state, viewModel, actions)
                            SettingsSection.ADDONS -> addonsPane(addonState, addons, onAddAddon, onEditRows)
                            SettingsSection.GUIDE -> guidePane(state, viewModel, actions)
                            SettingsSection.PLAYER -> playerPane(state, viewModel, sleepLeft)
                            SettingsSection.AUDIO_VIDEO -> audioVideoPane(state, viewModel, actions, audioLangRow)
                            SettingsSection.SUBTITLES -> subtitlesPane(state, viewModel, actions, subtitleLangRow)
                            SettingsSection.INTERFACE -> interfacePane(state, viewModel, actions)
                            SettingsSection.APPEARANCE -> appearancePane(state, viewModel, themePreview)
                            SettingsSection.BACKUP -> backupPane(backup, viewModel, actions)
                            SettingsSection.ABOUT -> aboutPane(actions)
                            SettingsSection.DEVELOPER -> developerPane(simulateLiveSports, viewModel::toggleSimulateLiveSports)
                        }
                    }
                    if (section == SettingsSection.APPEARANCE) AppearancePreview(themePreview, Modifier.width(300.dp))
                    }
                }
                }
            }
        }
        val picking = languagePicker
        val current = if (picking == "audio") state.settings.preferredAudioLanguage else state.settings.preferredSubtitleLanguage
        com.magstrem.core.designsystem.GroupsPanel(
            open = picking != null,
            entries = listOf(com.magstrem.core.designsystem.GroupEntry("", if (picking == "audio") "Stream default" else "Off", selected = current == null)) +
                com.magstrem.core.model.PreferredLanguages.all.map { (code, name) -> com.magstrem.core.designsystem.GroupEntry(code, name, selected = code == current) },
            onPick = { e ->
                val code = e.key.ifEmpty { null }
                if (picking == "audio") viewModel.setAudioLanguage(code) else viewModel.setSubtitleLanguage(code)
                languagePicker = null
                runCatching { (if (picking == "audio") audioLangRow else subtitleLangRow).requestFocus() }
            },
            onClose = {
                languagePicker = null
                runCatching { (if (picking == "audio") audioLangRow else subtitleLangRow).requestFocus() }
            },
            title = if (picking == "audio") "Audio language" else "Subtitle language",
        )
    }
    }
}

/** Navigation out of the settings panes (into other screens). */
private class SettingsActions(
    val addSource: (SourceKind) -> Unit,
    val epgReview: () -> Unit,
    val diagnostics: () -> Unit,
    val profiles: () -> Unit,
    val homeLayout: () -> Unit,
    val hidden: () -> Unit,
    val mediaSources: () -> Unit,
    val apiKeys: () -> Unit,
    val sports: () -> Unit,
    val licences: () -> Unit,
    val captions: () -> Unit,
    val companion: () -> Unit,
    val deviceSetup: () -> Unit,
    val guideLook: () -> Unit,
    val remoteButtons: () -> Unit,
    val spatialPosters: () -> Unit,
    val parental: () -> Unit,
    val onAudioLanguage: () -> Unit,
    val onSubtitleLanguage: () -> Unit,
    val providerHealth: () -> Unit = {},
    val performanceCheck: () -> Unit = {},
)

@Composable
private fun RailItem(section: SettingsSection, selected: Boolean, onFocus: () -> Unit, modifier: Modifier) {
    val accent = LocalMagAccent.current.color
    MagFocusSurface(
        onClick = onFocus,
        modifier = modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onFocus() },
        shape = RoundedCornerShape(4.dp), border = null, focusedScale = 1.02f,
        container = if (selected) accent.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(4.dp).height(26.dp).clip(RoundedCornerShape(2.dp)).background(if (selected) accent else androidx.compose.ui.graphics.Color.Transparent))
            Icon(section.icon(), contentDescription = null, modifier = Modifier.size(26.dp))
            Text(section.title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
        }
    }
}

// ---------- Panes ----------

private fun LazyListScope.sourcesPane(state: SettingsUiState, viewModel: SettingsViewModel, a: SettingsActions) {
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    item { SectionTitle("Playlists") }
    if (state.playlists.isEmpty()) item { Text("No playlists yet. Add an M3U address or an Xtream Codes account.", color = MagColors.TextSecondary) }
    items(state.playlists, key = { "p${it.id}" }) { p ->
        val armed = state.pendingDelete == "p:${p.id}"
        // Down from the playlist goes to its own buttons (the search alone would prefer a wider row further down).
        val buttons = remember { FocusRequester() }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingRow(
                modifier = Modifier.focusProperties { down = buttons },
                title = p.name,
                value = "${p.channelCount} ch",
                subtitle = com.magstrem.core.model.Freshness.of(p.lastRefreshedAt, p.autoRefreshHours, System.currentTimeMillis()).let { f ->
                    listOfNotNull(p.type.label(), f.label, "Stale".takeIf { f.stale }, p.lastError?.let { "last refresh failed: $it" }).metaLine()
                },
                onClick = { viewModel.refreshPlaylist(p.id) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.focusRequester(buttons).tvRowGroup().padding(start = 12.dp)) {
                MagButton("Refresh", { viewModel.refreshPlaylist(p.id) })
                MagButton("Auto-refresh: " + com.magstrem.core.model.Freshness.intervalLabel(p.autoRefreshHours), { viewModel.cycleRefreshInterval(p.id, p.autoRefreshHours) })
                MagButton("Backup servers", { viewModel.editBackups(p.id) })
                MagButton(if (armed) "Press again to delete" else "Delete", { viewModel.deletePlaylist(p.id) })
            }
            BackupServersEditor(p.id, viewModel)
        }
    }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.tvRowGroup().padding(top = 6.dp)) {
            MagButton("Add M3U playlist", { a.addSource(SourceKind.M3U) })
            MagButton("Add Xtream Codes", { a.addSource(SourceKind.XTREAM) })
            if (state.playlists.isNotEmpty()) MagButton("Refresh playlists & guide now", viewModel::refreshAll)
        }
    }
    item {
        Text(
            "Stalker (MAC) portals are not supported: they need a device identity this app does not imitate.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute,
        )
    }
    if (state.playlists.isNotEmpty()) item {
        SettingRow("Provider health", null, a.providerHealth, subtitle = "Channels, guide coverage, catch-up and dead channels per playlist; run diagnostics; export a support bundle.")
    }
    item { SectionTitle("More sources", Modifier.padding(top = 14.dp)) }
    item { SettingRow("Media servers", null, a.mediaSources, subtitle = "Jellyfin, Emby, Plex and network shares. Xtream accounts add their movies and series automatically. Add-ons have their own section.") }
    item { SettingRow("Sports data", null, a.sports, subtitle = "football-data.org / TheSportsDB keys, preferred feeds, live score overlay.") }
    item { SettingRow("Phone & web setup", null, a.companion, subtitle = "Add playlists, guides, favourites and profiles from your phone, on your own network (pair with a code or QR).") }
}

private fun LazyListScope.guidePane(state: SettingsUiState, viewModel: SettingsViewModel, a: SettingsActions) {
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    item { SettingRow("Guide appearance", null, a.guideLook, subtitle = "Channel numbers, logos and names, row height, hours on screen, text size, the groups column and more.") }
    item {
        SwitchRow("Channel names in normal case", state.settings.normalCaseNames, { viewModel.toggleNormalCaseNames() },
            subtitle = "For playlists that write every name in capitals: \"SKY SPORTS NEWS HD\" shows as \"Sky Sports News HD\" everywhere in the app. BBC, HD and other initials keep their capitals.")
    }
    item {
        SwitchRow("Reminders switch the channel", state.settings.reminderSwitches, { viewModel.toggleReminderSwitches() },
            subtitle = "When a programme you set a reminder for starts, its channel opens by itself while MagStrem is on screen. A notice counts down first; Back stops it.")
    }
    item { SectionTitle("Guide sources", Modifier.padding(top = 10.dp)) }
    items(state.epgSources, key = { "e${it.id}" }) { s ->
        val armed = state.pendingDelete == "e:${s.id}"
        SettingRow(title = s.name, value = if (armed) "Press again to remove" else null, subtitle = guideSourceLine(s, fmt), onClick = { viewModel.deleteEpgSource(s.id) })
    }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.epgSources.isNotEmpty()) Text("Select a guide source twice to remove it.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MagButton("Add XMLTV source", { a.addSource(SourceKind.EPG) })
                MagButton("Update guide now", viewModel::refreshEpg)
            }
            state.epgStatus?.let { status ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LoadingSpinner(size = 18.dp)
                    Text(status, style = MaterialTheme.typography.bodyLarge, color = MagColors.Sky)
                }
            }
        }
    }
    item {
        SettingRow("Review uncertain guide matches", state.suggestionCount.toString(), a.epgReview,
            subtitle = "Channels whose guide was matched by name with low confidence are not used until you confirm them.")
    }
    item { SectionTitle("Timing", Modifier.padding(top = 10.dp)) }
    item {
        val days = state.settings.epgDaysAhead
        SliderRow("Days of guide to download", "$days", (days - 1) / 13f, { d -> viewModel.cycleEpgDaysBy(d) },
            subtitle = "More days need more storage and a longer update.")
    }
    item {
        val shift = state.settings.epgTimeShiftMinutes
        SliderRow(
            "Guide time correction", "%+d h %02d min".format(shift / 60, kotlin.math.abs(shift % 60)), (shift + 720) / 1440f, viewModel::stepEpgShift,
            subtitle = "For every guide, in 15-minute steps. Applied on the next guide update. Use when programmes appear at the wrong time.",
        )
    }
    item {
        Text(
            "Catch-up is set up automatically for each channel: Xtream Codes accounts use their archive; M3U playlists follow their " +
                "catchup / catchup-source tags (default, append, shift, flussonic, xc), and Xtream-style addresses without tags are recognised.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private fun LazyListScope.playerPane(state: SettingsUiState, viewModel: SettingsViewModel, sleepLeft: Int?) {
    val s = state.settings
    item {
        SettingRow("Buffer profile", s.bufferProfile.label(), viewModel::cycleBufferProfile,
            subtitle = "Ultra-low latency starts and zaps fastest; Balanced suits most connections; High stability holds the most so weak connections stall least. Applies to the next channel opened.")
    }
    item { SwitchRow("Automatic failover", s.autoFailover, { viewModel.toggleAutoFailover() }, subtitle = "If a stream fails, switch to the channel's next version automatically.") }
    item {
        SwitchRow("Check for dead channels", s.deadChannelCheck, { viewModel.toggleDeadChannelCheck() },
            subtitle = "Every few hours, on Wi-Fi or Ethernet and while nothing plays, a few channels are opened for a moment to see whether they answer. A channel is marked offline only after failing twice; playing it clears the mark.")
    }
    if (s.deadChannelCheck) item {
        SwitchRow("Hide dead channels", s.hideDeadChannels, { viewModel.toggleHideDeadChannels() },
            subtitle = "Leaves streams marked offline out of the guide and channel lists. A channel stays while one of its versions works; Favourites are never hidden.")
    }
    item { SwitchRow("Group stream versions", s.groupVariants, { viewModel.toggleGroupVariants() }, subtitle = "Show HD / FHD / 4K / backup copies of a channel as one entry with selectable versions.") }
    item {
        SettingRow("Pause & rewind live TV (timeshift)", s.timeshiftMinutes.let { if (it == 0) "Off" else "$it min" }, viewModel::cycleTimeshift,
            subtitle = "Keeps the last minutes of the channel on this device so you can pause and rewind. Direct MPEG-TS streams; leaves 1 GB free.")
    }
    item {
        SwitchRow("Show Skip intro / credits", s.skipSegments, { viewModel.toggleSkipSegments() },
            subtitle = "Films and episodes: a Skip button during the intro, recap and credits, from TheIntroDB's community timings (asked once per title, by its TMDB or IMDb id; no account).")
    }
    item {
        SettingRow("Ad breaks in recordings", s.adBreaks.label, viewModel::cycleAdBreaks,
            subtitle = "When a recording finishes, this TV looks it over for ad breaks (nothing is sent anywhere). The channel's own ad markers are used when the stream kept them; otherwise breaks are guessed from black frames with silence between ad-length spots, so a guess can be wrong. Skip by itself jumps each break once; Off stops looking.")
    }
    item { SectionTitle("Network", Modifier.padding(top = 10.dp)) }
    item {
        com.magstrem.core.designsystem.ChoiceRow(
            "Private DNS", com.magstrem.core.model.DnsProvider.entries, s.dnsProvider, { it.label }, viewModel::setDns,
            subtitle = "Off unless you pick one. A free public resolver, asked over HTTPS, looks up the addresses of your playlists, guides and streams: it gets round an internet provider that blocks or redirects them through DNS (not one that blocks the server itself). If it cannot be reached, this TV's own DNS answers. Applies at once: press Retry in the player to reconnect.",
            detail = { it.detail },
        )
    }
    item {
        com.magstrem.core.designsystem.ChoiceRow(
            "User agent", com.magstrem.core.model.UserAgentChoice.entries, s.userAgent, { it.label }, viewModel::setUserAgent,
            subtitle = "How MagStrem introduces itself when it loads playlists and guides and opens streams. Some providers only answer certain players: if one refuses, try another here. A user agent your playlist sets, or that you typed when adding it, always wins. Applies to the next request.",
            detail = { it.value ?: com.magstrem.core.common.HttpIdentity.APP_DEFAULT },
        )
    }
    item {
        val result by viewModel.dnsTest.collectAsStateWithLifecycle()
        SettingRow("Test DNS resolution", result ?: "Run", viewModel::testDns, subtitle = "Looks up example.com with the resolver chosen above.")
    }
    item { SectionTitle("Decoding", Modifier.padding(top = 10.dp)) }
    item {
        SwitchRow("Software audio decoder (AC-3, E-AC-3, DTS)", s.softwareAudioDecoder, { viewModel.toggleSoftwareAudio() },
            subtitle = "Plays sound formats this TV cannot decode itself, so a channel or film is never silent. Used only when the TV has no decoder for the format; applies to the next stream opened.")
    }
    item {
        SwitchRow("Tunnelled playback", s.tunneledPlayback, { viewModel.toggleTunneling() },
            subtitle = "Sends picture and sound straight to the TV's decoders, which keep them in sync (fewer dropped frames on some 4K HDR TVs). Used only where the TV supports it; turn off if a channel shows no picture.")
    }
    item {
        Text(
            "Hardware decoders are always tried first; the player's controls let you switch a stubborn stream to the FFmpeg software decoder.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute,
        )
    }
    item { SwitchRow("Keep films on disk while watching", s.vodDiskCache, { viewModel.toggleVodDiskCache() }, subtitle = "Seeking back and resuming are instant. Up to 2 GB of cache, always leaving 1 GB free.") }
    item { SectionTitle("Player for films and series", Modifier.padding(top = 10.dp)) }
    item {
        SettingRow("Player", s.vodEngine.label, viewModel::cycleVodEngine,
            subtitle = "mpv plays more formats in software and has its own picture filters. Live TV always uses the standard player.")
    }
    if (s.vodEngine == com.magstrem.core.model.VodEngine.MPV) {
        item {
            SettingRow("mpv picture", s.mpv.picture.label, viewModel::cycleMpvPicture,
                subtitle = "Enhanced draws on the GPU (all subtitles, debanding, scaling; HDR becomes SDR). Direct keeps HDR but shows no subtitles.")
        }
        if (s.mpv.picture == com.magstrem.core.model.MpvPicture.ENHANCED) {
            item { SwitchRow("Debanding", s.mpv.deband, { viewModel.toggleMpvDeband() }, subtitle = "Smooths colour steps in skies and dark scenes. Costs GPU time.") }
            item { SettingRow("Scaling", s.mpv.scaling.label, viewModel::cycleMpvScaling, subtitle = "High quality sharpens lower-resolution video; Fast suits weaker TVs.") }
            item {
                SettingRow("Upscaler", s.mpv.upscaler.label, viewModel::cycleMpvUpscaler,
                    subtitle = "GPU upscaling for video smaller than the screen. FSR also sharpens, and Anime4K (for animation) also cleans up, video already at screen size. Heavier than Scaling: if playback stutters, turn it off.")
            }
            if (s.mpv.upscaler.sharpened) item {
                SettingRow("Upscaler sharpness", "${s.mpv.sharpness} %", viewModel::cycleMpvSharpness, subtitle = "Applies from the next film or episode.")
            }
        }
    }
    item { SectionTitle("Sleep", Modifier.padding(top = 10.dp)) }
    item {
        SettingRow("Sleep timer", sleepLeft?.let { "$it min left" } ?: "Off", viewModel::cycleSleepTimer,
            subtitle = "Stops what is playing after 15, 30, 45, 60, 90 or 120 minutes, with a minute's warning. A remote button can be given this job too.")
    }
    item {
        SettingRow("Stop when nobody is watching", s.autoStopMinutes.let { if (it == 0) "Never" else "After ${it / 60} h" }, viewModel::cycleAutoStop,
            subtitle = "No button pressed for this long while something plays: MagStrem asks, then stops and steps aside so the TV can go to sleep. An app cannot switch the TV off itself.")
    }
}

private fun LazyListScope.audioVideoPane(state: SettingsUiState, viewModel: SettingsViewModel, a: SettingsActions, audioLangRow: FocusRequester) {
    val s = state.settings
    item {
        SettingRow("Match refresh rate to video", s.frameRateMode.label, viewModel::cycleFrameRateMode,
            subtitle = "Live TV. Plays 25/50/59.94 fps broadcasts at their own rate to avoid judder. \"Always\" may blank the screen for a moment when playback starts.")
    }
    item {
        SettingRow("Match refresh rate: films and episodes", s.frameRateModeVod.label, viewModel::cycleFrameRateModeVod,
            subtitle = "Movies and TV Shows. Plays 23.976/24p films at their own rate.")
    }
    if (s.frameRateMode == com.magstrem.core.model.FrameRateMode.ALWAYS || s.frameRateModeVod == com.magstrem.core.model.FrameRateMode.ALWAYS) {
        item {
            SwitchRow("Only switch between 50 and 60 Hz", s.frameRate5060Only, { viewModel.toggleFrameRate5060() },
                subtitle = "With \"Always\": 25/50 fps moves the TV to 50 Hz, everything else stays on 60 Hz. Fewer black flashes on slow TVs; films are not matched.")
        }
        item {
            SliderRow("Wait before switching", "%.1f s".format(s.frameRateSwitchDelayMs / 1000.0), s.frameRateSwitchDelayMs / 5000f, viewModel::stepFrameRateDelay,
                subtitle = "With \"Always\": the video plays this long first, so zapping through channels does not blank the screen at each one.")
        }
    }
    item { SettingRow("Picture", s.pictureMode.label, viewModel::cyclePictureMode, subtitle = "Fit shows the whole picture; Stretch fills the screen; Zoom fills it by cutting the edges.") }
    item { SettingRow("Audio sync", com.magstrem.core.model.AudioSync.label(s.audioDelayMs), viewModel::resetAudioDelay, subtitle = "Set it while watching (player controls → Audio sync); OK here puts it back in sync.") }
    item {
        SettingRow("Audio language", com.magstrem.core.model.PreferredLanguages.name(s.preferredAudioLanguage) ?: "Stream default", a.onAudioLanguage,
            modifier = Modifier.focusRequester(audioLangRow), subtitle = "Picked automatically when a channel or film has several sound tracks.")
    }
    item {
        SwitchRow("Convert surround sound to stereo", s.stereoDownmix, { viewModel.toggleStereoDownmix() },
            subtitle = "For TV speakers, stereo soundbars and headphones: 5.1 and 7.1 sound is mixed to two channels with the dialogue channel kept at full level. Dolby and DTS are decoded on this box while it is on. Starts with the next channel or title.")
    }
    item { SectionTitle("Sound to your receiver", Modifier.padding(top = 10.dp)) }
    item {
        Text(
            "Dolby (AC3, E-AC3, TrueHD) and DTS sound is passed untouched to a receiver or soundbar that says it can play it. If a format gives silence or crackle, decode it on this TV instead. With Bluetooth headphones everything is decoded.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
        )
    }
    items(com.magstrem.core.model.PassthroughFormat.entries.toList(), key = { "pt-" + it.name }) { f ->
        SettingRow(f.label, if (f in s.passthroughOff) "Decode on this TV" else "Send to receiver", { viewModel.togglePassthrough(f) })
    }
    item { SectionTitle("This TV", Modifier.padding(top = 10.dp)) }
    item { SettingRow("Set up for this TV", null, a.deviceSetup, subtitle = "Reads this TV's memory, display, decoders and storage and suggests buffer, frame-rate and preview settings. Undo brings yours back.") }
    item { SettingRow("Decoder & audio diagnostics", null, a.diagnostics, subtitle = "Hardware decoders, HDR, refresh rates and audio passthrough reported by this TV.") }
}

private fun LazyListScope.subtitlesPane(state: SettingsUiState, viewModel: SettingsViewModel, a: SettingsActions, subtitleLangRow: FocusRequester) {
    val st = state.settings.subtitleStyle
    item {
        SettingRow("Subtitle language", com.magstrem.core.model.PreferredLanguages.name(state.settings.preferredSubtitleLanguage) ?: "Off", a.onSubtitleLanguage,
            modifier = Modifier.focusRequester(subtitleLangRow), subtitle = "Shows subtitles in this language whenever a stream has them. Off: only when you turn them on.")
    }
    item { SettingRow("Text size", st.size.label, viewModel::cycleSubtitleSize) }
    item { SettingRow("Background", st.background.label, viewModel::cycleSubtitleBackground, subtitle = "None, outline/shadow, or a box behind the text.") }
    item { SettingRow("Colour", st.color.label, viewModel::cycleSubtitleColor) }
    item { SliderRow("Height above the bottom", "${st.bottomPaddingPercent} %", st.bottomPaddingPercent / 30f, viewModel::stepSubtitleHeight) }
    item { SettingRow("AI live captions", state.settings.captions.provider.label, a.captions, subtitle = "Generated captions for programmes without subtitles (on this TV, or a service you choose with your consent).") }
}

private fun LazyListScope.interfacePane(state: SettingsUiState, viewModel: SettingsViewModel, a: SettingsActions) {
    val s = state.settings
    item {
        SliderRow("Channel banner on screen", osdTimeoutLabel(s.osdTimeoutSeconds), ((s.osdTimeoutSeconds.takeIf { it > 0 } ?: 10) - 2) / 8f, viewModel::stepOsdTimeout,
            subtitle = "How long the channel and programme banner stays after changing channel.")
    }
    item {
        SliderRow("Channel number entry", "%.2f s".format(s.numericEntryTimeoutMs / 1000.0), (s.numericEntryTimeoutMs - 500) / 4500f, viewModel::stepNumericTimeout,
            subtitle = "How long the TV waits for the next digit before tuning.")
    }
    item { SwitchRow("Show stream details in the info bar", s.showStreamInfo, { viewModel.toggleStreamInfo() }) }
    item {
        SwitchRow("Show interface frame counter", s.showFrameCounter, { viewModel.toggleFrameCounter() },
            subtitle = "For checking smoothness on this TV: counts frames the interface missed on each screen. Leave off for normal use.")
    }
    item {
        SettingRow("OK while watching", s.watchingOk.label, viewModel::cycleWatchingOk,
            subtitle = "With nothing on screen: \"Channel list\" opens the list (Left does too); \"Pause / play\" pauses at once without waking the controls.")
    }
    item {
        SettingRow("Up / Down while watching", s.watchingUpDown.label, viewModel::cycleWatchingUpDown,
            subtitle = "With nothing on screen: switch to the next or previous channel (or the other way round), or open the channel list. CH+ and CH− always switch.")
    }
    item {
        com.magstrem.core.designsystem.ChoiceRow(
            "Left / Right skip", com.magstrem.core.model.SkipSteps.SHORT, s.skip.shortSeconds, com.magstrem.core.model.SkipSteps::label, viewModel::setSkipShort,
            subtitle = "How far one press moves in films, episodes, catch-up and rewound live TV. Hold the button to go further.",
        )
    }
    item {
        com.magstrem.core.designsystem.ChoiceRow(
            "Rewind / Fast forward skip", com.magstrem.core.model.SkipSteps.LONG, s.skip.longSeconds, com.magstrem.core.model.SkipSteps::label, viewModel::setSkipLong,
            subtitle = "The remote's Rewind and Fast forward buttons, and the skips on screen in live TV and catch-up.",
        )
    }
    item {
        SettingRow("OK in the player's channel list", s.channelListOk.label, viewModel::cycleChannelListOk,
            subtitle = "\"Switch and close\" zaps straight back to the picture. \"List stays open\" plays the channel behind the list while you keep browsing; OK again closes it.")
    }
    item { SettingRow("Left on the player's group list", s.groupsLeft.label, viewModel::cycleGroupsLeft, subtitle = "While watching, OK or Left opens the channel list; Left again reaches the groups, and once more does this.") }
    item {
        SettingRow("When the app opens", s.startUp.label, { viewModel.cycleStartUp() },
            subtitle = "Also when you come back after five minutes or more away; a shorter break leaves everything as it was.")
    }
    item {
        SwitchRow("Continue what you left unfinished", s.continueUnfinished, { viewModel.toggleContinueUnfinished() },
            subtitle = "A film or episode you left part-way, or a channel you paused, carries on instead of the choice above.")
    }
    item { SwitchRow("Live previews", s.livePreviews, { viewModel.toggleLivePreviews() }, subtitle = "Plays the featured channel, muted, behind the Home billboard.") }
    item {
        SwitchRow("Trailer sound when expanded", state.trailerAutoUnmute, { viewModel.toggleTrailerAutoUnmute() },
            subtitle = "A trailer opened on a title page plays with sound; anything else playing is turned down, not paused. Off: trailers start muted.")
    }
    item { SwitchRow("Poster depth effect", s.posterDepth, { viewModel.togglePosterDepth() }, subtitle = "Tilts posters beside the focused one. Off keeps scrolling smoothest on slower TVs.") }
    item {
        val supported = androidx.compose.ui.platform.LocalContext.current.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
        SettingRow("Picture-in-picture", if (!supported) "Not on this TV" else if (s.pictureInPicture) "On" else "Off", { if (supported) viewModel.togglePictureInPicture() },
            subtitle = "Pressing Home while something plays keeps it in a small window over other apps.")
    }
    item { SectionTitle("Artwork & catalog enhancements", Modifier.padding(top = 10.dp)) }
    item {
        val sp = s.spatialPosters
        SettingRow("SpatialPosters artwork", if (sp.baseUrl.isBlank()) "Not set up" else if (sp.enabled) "On" else "Off", a.spatialPosters,
            subtitle = "Posters with title logo, ratings and quality badges from your own SpatialPosters server. Falls back to the usual artwork.")
    }
    item { SectionTitle("You", Modifier.padding(top = 10.dp)) }
    item { SettingRow("Profiles", null, a.profiles, subtitle = "Add, rename or remove profiles. Each has its own favourites, history and Home.") }
    item { SettingRow("Home screen layout", null, a.homeLayout, subtitle = "Choose and order the rows on Home for this profile.") }
    item { SettingRow("Parental locks", null, a.parental, subtitle = "Lock channel groups or single channels behind the main profile's PIN.") }
    item { SettingRow("Hidden channels", null, a.hidden, subtitle = "Restore channels you hid from lists.") }
    item { SettingRow("Remote buttons", null, a.remoteButtons, subtitle = "Give your remote's buttons the jobs you want.") }
    item {
        SwitchRow("On the TV's home screen", state.homeScreenRow, { viewModel.toggleHomeScreenRow() },
            subtitle = "Your last channel and unfinished films and episodes in the TV's Play Next row (Google TV, and launchers that show it). Selecting one opens it here. Off removes them.")
    }
    item { SwitchRow("Private viewing", s.privateViewing, { viewModel.togglePrivateViewing() }, subtitle = "While on, nothing is added to Continue watching, recent channels or your servers' history.") }
    item {
        SettingRow("Clear viewing history", null, viewModel::clearHistory,
            subtitle = "Recommendations are computed on this TV from what this profile watched (kept 180 days, never uploaded). Clearing resets them.")
    }
    item {
        SettingRow(
            if (state.pendingDelete == "cw") "Press again to clear Continue watching" else "Clear Continue watching", null, viewModel::clearContinueWatching,
            subtitle = "Forgets where this profile stopped in every unfinished film and episode on this TV. Finished titles stay watched; positions kept on a media server are not changed there.",
        )
    }
    item {
        SettingRow(
            if (state.pendingDelete == "recent") "Press again to clear recent channels" else "Clear recent channels", null, viewModel::clearRecentChannels,
            subtitle = "Empties the recent channels list for this profile. To take off one channel, hold OK on it in the player's recent channels.",
        )
    }
    item {
        val cleared by viewModel.cleared.collectAsStateWithLifecycle()
        cleared?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky, modifier = Modifier.padding(start = 12.dp)) }
    }
}

private fun LazyListScope.backupPane(backup: BackupUi, viewModel: SettingsViewModel, a: SettingsActions) {
    item {
        SettingRow("API keys & scrobbling", null, a.apiKeys,
            subtitle = "Your own TMDB, OMDb and WeTrakr keys, stored encrypted on this TV. Paste them from your phone.")
    }
    item { SectionTitle("Backup & restore", Modifier.padding(top = 10.dp)) }
    item {
        Text(
            "A backup holds your settings, playlists (with their addresses and logins), guide sources, profiles, favourite and hidden channels and your API keys, " +
                "encrypted with a passphrase you choose. Without the passphrase nobody can open it, and it cannot be recovered. Not included: watch history, recordings, WeTrakr sign-in.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
        )
    }
    item { TvTextField(backup.passphrase, viewModel::setPassphrase, "Passphrase (at least 8 characters)", Modifier.fillMaxWidth(), isPassword = true) }
    item {
        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MagButton("Back up now", viewModel::exportBackup, enabled = !backup.busy && backup.passphrase.length >= 8)
        }
    }
    backup.message?.let { msg -> item { Text(msg, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) } }
    item {
        Text(
            if (backup.files.isEmpty()) "No backups on this TV yet." else "Backups on this TV (select one to restore it with the passphrase above):",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 6.dp),
        )
    }
    items(backup.files, key = { "b-" + it.name }) { f ->
        SettingRow(f.name, "%.1f KB".format(f.sizeBytes / 1024.0), { if (backup.passphrase.length >= 8) viewModel.restoreBackup(f.name) },
            subtitle = "Saved ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(f.modifiedAt))}")
    }
    item { TransferSection() }
    if (backup.folder.isNotEmpty()) item {
        Text(
            "Folder: ${backup.folder}. Copy files from here to a USB stick, or put a backup from another TV here to restore it. " +
                "Cloud sync (WebDAV, Google Drive) is not built in: MagStrem stays fully usable without any account.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute,
        )
    }
}

/**
 * Transfer to another TV on the same network, no cloud: this TV offers its set-up for 5 minutes under a one-time
 * code (shown here only); the other TV types this TV's address and the code. Playlists travel with their logins,
 * encrypted under the code; API keys never travel.
 */
@Composable
private fun TransferSection(viewModel: SettingsViewModel = hiltViewModel()) {
    val t by viewModel.transferUi.collectAsStateWithLifecycle()
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Transfer to another TV")
        Text(
            "Moves playlists (with their logins), guide addresses, profiles, favourites and settings to another TV on the same network. " +
                "Nothing goes through the internet, and API keys are not included.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
        )
        if (t.offerCode == null) {
            MagButton("Send from this TV", viewModel::startSending, enabled = !t.busy)
        } else {
            com.magstrem.core.designsystem.GlassPanel {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("On the other TV, choose Receive and enter:", style = MaterialTheme.typography.bodyLarge)
                    Text("Address  ${t.offerAddress}", style = MaterialTheme.typography.titleLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                    Text("Code  ${t.offerCode}", style = MaterialTheme.typography.titleLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                    Text("The offer ends after 5 minutes or 3 downloads.", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute)
                    MagButton("Stop", viewModel::stopSending)
                }
            }
        }
        TvTextField(t.address, viewModel::setTransferAddress, "Receive from: the other TV's address (e.g. 192.168.1.20:8766)", Modifier.fillMaxWidth())
        TvTextField(t.code, viewModel::setTransferCode, "Code shown on the other TV", Modifier.fillMaxWidth())
        MagButton("Receive", viewModel::receiveTransfer, enabled = !t.busy && t.address.isNotBlank() && t.code.isNotBlank())
        t.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) }
    }
}

private fun LazyListScope.aboutPane(a: SettingsActions) {
    item {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
        SettingRow("MagStrem AI", version, {}, subtitle = "Free software. No account, no built-in API keys, no tracking.")
    }
    item { UpdateRow() }
    item { SettingRow("Performance check", null, a.performanceCheck, subtitle = "How fast this TV reads a large playlist and guide. Made-up data, nothing sent.") }
    item { SettingRow("Open-source licences", "GPL-3.0", a.licences, subtitle = "MagStrem AI is free software under the GNU GPL v3; it includes FFmpeg (LGPL) and dav1d (BSD).") }
}

/**
 * Updates: what the background check found (it runs once, well after launch), and a re-check. A newer version can be
 * downloaded and installed from here (the file is checked first, then Android's installer takes over and the app
 * closes); its page stays as a QR code for installing from a phone instead.
 */
@Composable
private fun UpdateRow(viewModel: SettingsViewModel = hiltViewModel()) {
    val status by viewModel.updateStatus.collectAsStateWithLifecycle()
    val install by viewModel.updateInstall.collectAsStateWithLifecycle()
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val installed = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    val (value, subtitle) = when (val st = status) {
        null -> "Not checked" to "Checks the project's public release feed for a newer version."
        com.magstrem.core.data.UpdateStatus.Checking -> "Checking…" to null
        is com.magstrem.core.data.UpdateStatus.Current -> "Up to date" to "Version ${st.version} is the latest."
        is com.magstrem.core.data.UpdateStatus.Unknown -> "Unknown" to st.reason
        is com.magstrem.core.data.UpdateStatus.Available -> "Update available: v${st.version}" to
            if (st.installable) "Install it from here, or scan the code to get it on your phone." else "Scan the code with your phone to download it, then install it on this TV."
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingRow("Updates", value, { viewModel.checkForUpdates(installed) }, subtitle = subtitle)
        (status as? com.magstrem.core.data.UpdateStatus.Available)?.let { st ->
            if (st.installable) UpdateInstallPanel(
                st.version, install,
                start = { viewModel.installUpdate(st) },
                allow = { runCatching { ctx.startActivity(viewModel.updatePermissionIntent()) } },
            )
            Row(Modifier.padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                QrCode(st.pageUrl, Modifier.size(160.dp))
                Text(st.pageUrl, style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 2)
            }
        }
        SwitchRow(
            "Install updates automatically", ui.settings.autoUpdate, { viewModel.toggleAutoUpdate() },
            subtitle = "Downloads a new version by itself and offers it on Home. Where Android lets MagStrem update itself " +
                "without asking, it installs while the app is closed and nothing is recording.",
        )
    }
}

/** One step at a time: the button to start, then what is happening, then (if needed) Android's permission page. */
@Composable
private fun UpdateInstallPanel(version: String, install: com.magstrem.core.data.UpdateInstall, start: () -> Unit, allow: () -> Unit) {
    Column(Modifier.padding(start = 16.dp).testTag("update-install"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (install) {
            is com.magstrem.core.data.UpdateInstall.Downloading -> {
                Text("Downloading v${install.version}… ${install.percent}%", style = MaterialTheme.typography.titleMedium)
                UpdateProgress(install.percent / 100f)
            }
            is com.magstrem.core.data.UpdateInstall.Verifying -> Text("Checking the download…", style = MaterialTheme.typography.titleMedium)
            is com.magstrem.core.data.UpdateInstall.Installing -> {
                Text("Installing v${install.version}. Android may ask you to confirm; MagStrem closes while it updates.", style = MaterialTheme.typography.titleMedium)
                // Android's screen left without an answer (Home pressed on it): ask again.
                MagButton("Ask Android again", start)
            }
            is com.magstrem.core.data.UpdateInstall.NeedsPermission -> {
                Text(
                    "Android asks once that MagStrem be allowed to install apps. Turn it on, then press Back: the update installs.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                MagButton("Allow installs from MagStrem", allow)
            }
            is com.magstrem.core.data.UpdateInstall.Ready -> {
                Text("v${install.version} is downloaded and checked. Installing closes MagStrem; open it again afterwards.", style = MaterialTheme.typography.bodyLarge)
                MagButton("Install v${install.version} now", start)
            }
            is com.magstrem.core.data.UpdateInstall.Failed -> {
                Text(install.reason, style = MaterialTheme.typography.bodyLarge, color = MagColors.Warning)
                MagButton("Try again", start)
            }
            com.magstrem.core.data.UpdateInstall.Idle -> MagButton("Download and install v$version", start)
        }
    }
}

@Composable
private fun UpdateProgress(fraction: Float) {
    Box(Modifier.width(360.dp).height(6.dp).background(MagColors.overlay(0.16f), PillShape)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(MagColors.Accent, PillShape))
    }
}

private fun LazyListScope.developerPane(simulateLiveSports: Boolean, toggle: () -> Unit) {
    item {
        SettingRow(
            "Simulate Live Sports Data", if (simulateLiveSports) "On" else "Off", toggle,
            subtitle = "Fan View offers a made-up baseball game on every channel, with a new pitch every 5 seconds: no network, no sports source needed. Change channel to apply.",
        )
    }
}

private fun com.magstrem.core.model.PlaylistSourceType.label() = when (this) {
    com.magstrem.core.model.PlaylistSourceType.XTREAM -> "Xtream Codes"
    else -> "M3U"
}

private fun BufferProfile.label() = when (this) {
    BufferProfile.LOW_LATENCY -> "Ultra-low latency (live)"
    BufferProfile.BALANCED -> "Balanced"
    BufferProfile.STABLE -> "High stability"
}

/**
 * One guide source's status: when it last worked (or why it failed), how many programmes it holds, and for a
 * playlist's own guide how many of its channels are linked to guide data, so an empty guide explains itself.
 */
internal fun guideSourceLine(s: com.magstrem.core.model.EpgSource, fmt: java.text.DateFormat): String {
    val parts = mutableListOf<String>()
    if (s.lastError != null) parts += "Last update failed: ${s.lastError}"
    s.lastRefreshedAt?.let { parts += "updated ${fmt.format(Date(it))}" } ?: if (s.lastError == null) parts += "not downloaded yet" else Unit
    s.programmes?.let { parts += "%,d programmes".format(it) }
    if (s.matchedChannels != null && s.playlistChannels != null && s.playlistChannels!! > 0) parts += "%,d of %,d channels matched".format(s.matchedChannels, s.playlistChannels)
    return (listOf(s.url) + parts).metaLine()
}

/**
 * A playlist's backup server addresses, under its buttons while open: other addresses of the same provider, tried
 * when the main one cannot be loaded, and for playback when a channel fails on every retry.
 */
@Composable
private fun BackupServersEditor(playlistId: Long, viewModel: SettingsViewModel) {
    val editor by viewModel.backupEditor.collectAsStateWithLifecycle()
    val e = editor?.takeIf { it.playlistId == playlistId } ?: return
    Column(Modifier.padding(start = 12.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvTextField(
            e.text, viewModel::setBackupText, "Backup servers", Modifier.fillMaxWidth(),
            placeholder = "http://backup.example:8080, other.example", secretInput = true,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done, onImeAction = { viewModel.saveBackups() },
        )
        Text(
            "Up to five, separated by commas. A server alone (address and port) uses this playlist's login and path; a whole " +
                "address is used as typed. The main address is tried first; channels keep its addresses.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
        )
        e.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.tvRowGroup()) {
            MagButton("Save", { viewModel.saveBackups() })
            MagButton("Close", viewModel::closeBackups)
        }
    }
}
