package com.magstrem.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagMotion
import com.magstrem.core.designsystem.Spacing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.magstrem.core.model.RemoteAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.toRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.data.ReminderRepository
import com.magstrem.core.data.work.ReminderWorker
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagStremTheme
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.Reminder
import com.magstrem.feature.epg.AssignGuideRoute
import com.magstrem.feature.epg.GuideRoute
import com.magstrem.feature.epg.RecordingsRoute
import com.magstrem.feature.epg.epgScreens
import com.magstrem.feature.home.HomeRoute
import com.magstrem.feature.home.homeScreen
import com.magstrem.feature.livetv.LiveTvRoute
import com.magstrem.feature.livetv.PlayerRoute
import com.magstrem.feature.livetv.liveTvScreens
import com.magstrem.feature.profiles.ManageProfilesRoute
import com.magstrem.feature.profiles.ProfilePickerRoute
import com.magstrem.feature.profiles.profileScreens
import com.magstrem.feature.search.SearchRoute
import com.magstrem.feature.library.MoviesRoute
import com.magstrem.feature.library.TvShowsRoute
import com.magstrem.feature.library.route
import com.magstrem.feature.library.vodLandingKind
import com.magstrem.feature.sports.FixtureRoute
import com.magstrem.feature.sports.LeagueTableRoute
import com.magstrem.feature.sports.SportsRoute
import com.magstrem.feature.sports.SportsSettingsRoute
import com.magstrem.feature.sports.sportsScreens
import com.magstrem.core.data.sports.ScoreAlertMonitor
import com.magstrem.core.data.work.MatchReminderWorker
import com.magstrem.core.model.ScoreAlert
import androidx.compose.material.icons.filled.Star
import com.magstrem.feature.library.libraryScreen
import com.magstrem.feature.details.DetailsRoute
import com.magstrem.feature.details.personScreen
import com.magstrem.feature.details.discoveryScreens
import com.magstrem.feature.details.detailsScreen
import com.magstrem.feature.vod.VodPlayerRoute
import com.magstrem.feature.vod.vodPlayerScreen
import com.magstrem.feature.settings.AddServerRoute
import com.magstrem.feature.settings.MediaSourcesRoute
import com.magstrem.feature.settings.MetadataKeysRoute
import com.magstrem.feature.settings.PlexLinkRoute
import androidx.compose.material.icons.filled.PlayArrow
import com.magstrem.feature.search.searchScreen
import com.magstrem.feature.settings.AddSourceRoute
import com.magstrem.feature.settings.DiagnosticsRoute
import com.magstrem.feature.settings.EpgReviewRoute
import com.magstrem.feature.settings.HiddenChannelsRoute
import com.magstrem.feature.settings.HomeLayoutRoute
import com.magstrem.feature.settings.SettingsRoute
import com.magstrem.feature.settings.SourceKind
import com.magstrem.feature.settings.settingsScreens
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import androidx.navigation.compose.composable
import javax.inject.Inject

/** A channel to open, identified stably (database ids change when a playlist refreshes). */
data class ChannelLink(val playlistId: Long, val remoteId: String)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var crashRecorder: com.magstrem.core.data.CrashRecorder
    @Inject lateinit var profiles: ProfileRepository
    @Inject lateinit var channels: ChannelRepository
    @Inject lateinit var reminders: ReminderRepository
    @Inject lateinit var scoreAlerts: ScoreAlertMonitor
    @Inject lateinit var recordingScheduler: com.magstrem.core.data.recording.RecordingScheduler
    @Inject lateinit var playlists: com.magstrem.core.data.PlaylistRepository
    @Inject lateinit var remoteCommands: com.magstrem.core.data.RemoteCommands
    @Inject lateinit var handoff: com.magstrem.core.player.PlayerHandoff
    @Inject lateinit var spatialPosters: com.magstrem.core.data.artwork.SpatialPosters
    @Inject lateinit var sleepTimer: com.magstrem.core.data.SleepTimerState
    @Inject lateinit var watchNext: com.magstrem.core.data.homescreen.WatchNextPublisher
    @Inject @com.magstrem.core.common.ApplicationScope lateinit var appScope: kotlinx.coroutines.CoroutineScope
    @Inject lateinit var updates: com.magstrem.core.data.UpdateChecker
    @Inject lateinit var appUpdater: com.magstrem.core.data.AppUpdater
    @Inject lateinit var companion: com.magstrem.feature.settings.CompanionHost
    @Inject lateinit var phonePicks: com.magstrem.core.data.PhonePicks

    private val pendingLink = MutableStateFlow<ChannelLink?>(null)
    private val pendingFixture = MutableStateFlow<String?>(null)
    /** A film or episode to resume, from the TV's Play Next row (an encoded media key). */
    private val pendingMedia = MutableStateFlow<String?>(null)
    internal val pip = com.magstrem.core.player.PipHost()
    @Volatile internal var pipWanted = false

    /**
     * Home while video plays: shrink into a picture-in-picture window when the viewer turned that on and the
     * TV offers it. The activity is only paused there, so the stream keeps going; closing the window stops the
     * activity and the player screens release the stream as usual.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!pipAllowed()) return
        runCatching { enterPictureInPictureMode(pipParams(true)) }
    }

    private fun pipAllowed() = pipWanted && pip.eligible && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** The video fills the screen, so the window shrinks from the whole screen; Android 12+ enters on its own. */
    private fun pipParams(autoEnter: Boolean): android.app.PictureInPictureParams =
        android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational(16, 9))
            .setSourceRectHint(android.graphics.Rect(0, 0, window.decorView.width, window.decorView.height))
            .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(autoEnter) }
            .build()

    /** Keeps Android 12+'s automatic entry in step with the setting and whether video is playing. */
    private fun updatePipParams() {
        if (android.os.Build.VERSION.SDK_INT < 31 || !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { setPictureInPictureParams(pipParams(pipAllowed())) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip.active = isInPictureInPictureMode
    }

    // Score polling only while the app is visible.
    override fun onStart() {
        super.onStart()
        scoreAlerts.start()
        // The phone remote listens only while the app is in front.
        companion.onForeground(true)
        // In the foreground Android always allows the recording service: start anything the alarm could not.
        lifecycleScope.launch { runCatching { recordingScheduler.sync() } }
        // A TV app can stay open for days: the release feed is asked again after half a day.
        appScope.launch { runCatching { updates.checkIfStale(installedVersion()) } }
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's "install unknown apps" page with installs now allowed: carry on with the update.
        if (appUpdater.state.value is com.magstrem.core.data.UpdateInstall.NeedsPermission && appUpdater.canInstall()) {
            appScope.launch { appUpdater.install() }
        }
    }

    override fun onStop() {
        scoreAlerts.stop()
        if (!isChangingConfigurations) companion.onForeground(false)
        super.onStop()
        if (!isChangingConfigurations) appScope.launch { installQuietlyWhenIdle() }
    }

    private fun installedVersion() = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()

    /**
     * "Install updates automatically": a downloaded, checked update goes in while the app is closed, but only when
     * nothing is recording, the viewer has not come back, and Android said it installs without asking (otherwise it
     * waits on Home for the viewer). Installing ends the app's process.
     */
    private suspend fun installQuietlyWhenIdle() {
        if (appUpdater.state.value !is com.magstrem.core.data.UpdateInstall.Ready || !settings.current().autoUpdate) return
        kotlinx.coroutines.delay(QUIET_INSTALL_AFTER_MS) // the players have let go of their streams by then
        val away = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
        if (!away || appUpdater.state.value !is com.magstrem.core.data.UpdateInstall.Ready) return
        if (appUpdater.recordingNow() || !appUpdater.installsWithoutAsking()) return
        appUpdater.install(quietly = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Previews and full screen share one picture (SharedVideoLayer): handing a player over never changes its surface.
        handoff.sharedSurface = true
        if (savedInstanceState == null) consumeLink(intent)
        addOnNewIntentListener { consumeLink(it) }
        watchNext.start() // the TV's Play Next row follows the active profile from here on
        lifecycleScope.launch { settings.settings.collect { pipWanted = it.pictureInPicture; updatePipParams() } }
        lifecycleScope.launch { androidx.compose.runtime.snapshotFlow { pip.eligible }.collect { updatePipParams() } }
        // Android's own "install this update?" screen can only be opened from the app in front.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                appUpdater.confirmation.collect { confirm ->
                    if (confirm != null) { runCatching { startActivity(confirm) }; appUpdater.confirmationShown() }
                }
            }
        }
        // "Install updates automatically": a newer release is downloaded and checked by itself, then offered on Home.
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(updates.status, settings.settings.map { it.autoUpdate }.distinctUntilChanged()) { st, auto -> st.takeIf { auto } }
                .collect { st -> if (st is com.magstrem.core.data.UpdateStatus.Available && st.installable) appUpdater.start(st, thenInstall = false) }
        }
        setContent {
            val hideScores by remember { settings.settings.map { it.hideScores } }.collectAsState(initial = false)
            val skipSteps by remember { settings.settings.map { it.skip }.distinctUntilChanged() }.collectAsState(initial = com.magstrem.core.model.SkipSteps())
            // After a crash during playback: offered once on Home, never tuned by itself.
            val resumeOffer = remember { if (savedInstanceState == null) crashRecorder.takeResumeOffer() else null }
            // Posters on screen are asked again when the poster-server choices change.
            val posterArt by remember { spatialPosters.config.map { it.hashCode() } }.collectAsState(initial = 0)
            // Appearance is collected once, here, and handed down: screens never read settings keys for how they look.
            val appearance by remember { settings.settings.map { it.appearance }.distinctUntilChanged() }
                .collectAsState(initial = com.magstrem.core.model.AppearanceSettings.Default)
            // "Follow the TV" for extra contrast: Android's high-contrast text accessibility switch.
            val systemContrast = remember {
                runCatching { android.provider.Settings.Secure.getInt(contentResolver, "high_text_contrast_enabled", 0) == 1 }.getOrDefault(false)
            }
            // Resolved here, in composition, so a new appearance recomposes this scope and the effect runs again
            // (a value read only inside the effect would not).
            val fontScale = appearance.fontScale
            val tokens = remember(appearance, systemContrast) { com.magstrem.core.designsystem.ThemeManager.resolve(appearance, systemContrast) }
            androidx.compose.runtime.SideEffect {
                if (com.magstrem.core.designsystem.ActiveTheme.tokens != tokens) com.magstrem.core.designsystem.ActiveTheme.tokens = tokens
                if (com.magstrem.core.designsystem.TypeScale.scale != fontScale) com.magstrem.core.designsystem.TypeScale.scale = fontScale
                if (com.magstrem.core.designsystem.ScreenEdges.fullWidth != appearance.fullWidth) com.magstrem.core.designsystem.ScreenEdges.fullWidth = appearance.fullWidth
            }
            // Screen density: the whole interface is drawn at this share of its designed size, so more fits on the TV.
            val baseDensity = androidx.compose.ui.platform.LocalDensity.current
            val scale = appearance.screenDensity.scale
            val density = remember(baseDensity, scale) { androidx.compose.ui.unit.Density(baseDensity.density * scale, baseDensity.fontScale) }
            MagStremTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides density,
                    com.magstrem.core.designsystem.LocalAppearance provides appearance,
                    com.magstrem.core.designsystem.LocalChannelRowDensity provides appearance.channelRows,
                    com.magstrem.core.designsystem.LocalHomeRowDensity provides appearance.homeRows,
                    com.magstrem.core.player.LocalPipHost provides pip,
                    com.magstrem.core.designsystem.LocalHideScores provides hideScores,
                    com.magstrem.core.designsystem.LocalSkipSteps provides skipSteps,
                    com.magstrem.core.designsystem.LocalPosterArtRevision provides posterArt,
                ) {
                    MagStremApp(settings, profiles, channels, reminders, scoreAlerts, playlists, pendingLink, pendingFixture, pendingMedia, firstLaunch = savedInstanceState == null, remoteCommands = remoteCommands, sleep = sleepTimer, stepAside = { moveTaskToBack(true) }, resumeOffer = resumeOffer, appScope = appScope, updater = appUpdater, phonePicks = phonePicks)
                }
            }
        }
    }

    private fun consumeLink(intent: Intent?) {
        val pid = intent?.getLongExtra(ReminderWorker.EXTRA_PLAYLIST_ID, -1) ?: -1
        val rid = intent?.getStringExtra(ReminderWorker.EXTRA_REMOTE_ID)
        if (pid >= 0 && rid != null) pendingLink.value = ChannelLink(pid, rid)
        intent?.getStringExtra(MatchReminderWorker.EXTRA_FIXTURE_ID)?.let { pendingFixture.value = it }
        // Only a well-formed media key is taken (this activity is exported; the key only opens a title in the player).
        intent?.getStringExtra(com.magstrem.core.data.homescreen.WatchNextPublisher.EXTRA_MEDIA_KEY)
            ?.takeIf { it.length <= 512 && MediaKey.decode(it) != null }?.let { pendingMedia.value = it }
    }
}

/** How long the app waits in the background before installing an update by itself. */
private const val QUIET_INSTALL_AFTER_MS = 10_000L

/** How long in the background counts as "away" for the start-up choice; tests shorten it. */
internal object StartUpTiming {
    @Volatile var awayAfterMs: Long = com.magstrem.core.model.StartUpPlan.AWAY_MS
}

/** A corner ticker's share of the screen's width. */
private const val TICKER_CORNER_WIDTH = 0.42f

private val railItems = listOf(
    RailItem("Home", MagIcons.Home, HomeRoute) { it?.hasRoute<HomeRoute>() == true },
    RailItem(com.magstrem.core.model.StartUpPlan.GUIDE_SECTION, MagIcons.Guide, GuideRoute()) { it?.hasRoute<GuideRoute>() == true },
    RailItem("Catch-up", MagIcons.History, com.magstrem.feature.epg.CatchupGuideRoute()) { it?.hasRoute<com.magstrem.feature.epg.CatchupGuideRoute>() == true },
    RailItem("Sports", MagIcons.Sports, SportsRoute) { it?.hasRoute<SportsRoute>() == true },
    RailItem("Movies", MagIcons.Film, MoviesRoute) { it?.hasRoute<MoviesRoute>() == true },
    RailItem("TV Shows", MagIcons.TvShows, TvShowsRoute) { it?.hasRoute<TvShowsRoute>() == true },
    RailItem("Recordings", MagIcons.Recordings, RecordingsRoute) { it?.hasRoute<RecordingsRoute>() == true },
    RailItem("Search", MagIcons.Search, SearchRoute()) { it?.hasRoute<SearchRoute>() == true },
    RailItem("Sources & settings", MagIcons.Settings, SettingsRoute) { it?.hasRoute<SettingsRoute>() == true },
)

@Composable
private fun MagStremApp(
    settings: SettingsRepository,
    profiles: ProfileRepository,
    channels: ChannelRepository,
    reminders: ReminderRepository,
    scoreAlerts: ScoreAlertMonitor,
    playlists: com.magstrem.core.data.PlaylistRepository,
    pendingLink: MutableStateFlow<ChannelLink?>,
    pendingFixture: MutableStateFlow<String?>,
    pendingMedia: MutableStateFlow<String?>,
    firstLaunch: Boolean,
    remoteCommands: com.magstrem.core.data.RemoteCommands,
    sleep: com.magstrem.core.data.SleepTimerState,
    /** Leaves the screen to the TV's launcher (everything playing stops with the app going to the background). */
    stepAside: () -> Unit,
    resumeOffer: Pair<Long, String>? = null,
    /** Outlives the screen: what is saved as the app goes to the background must not be cut short. */
    appScope: kotlinx.coroutines.CoroutineScope = rememberCoroutineScope(),
    /** Installs a downloaded update (offered on Home). */
    updater: com.magstrem.core.data.AppUpdater? = null,
    /** What a paired phone chose to watch (Phone & web setup, with the phone kept connected). */
    phonePicks: com.magstrem.core.data.PhonePicks? = null,
) {
    var crashResume by remember { mutableStateOf(resumeOffer) }
    var scoreAlert by remember { mutableStateOf<ScoreAlert?>(null) }
    // In a picture-in-picture window only the video shows: no banners.
    val inPip = com.magstrem.core.player.inPictureInPicture()
    val nav = rememberNavController()
    // A second OK while the screen is still changing is not acted on (see DoublePressGuard).
    val okGuard = remember { DoublePressGuard() }
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    // Movies / TV Shows: which tab the remote's on-demand button opens, and the tab used last (kept across restarts).
    val vodLanding by remember { settings.vodLanding }.collectAsState(initial = "MOVIE")
    val vodLast by remember { settings.vodLastTab }.collectAsState(initial = "MOVIE")
    val onVodTab = when {
        destination?.hasRoute<MoviesRoute>() == true -> "MOVIE"
        destination?.hasRoute<TvShowsRoute>() == true -> "SERIES"
        else -> null
    }
    LaunchedEffect(onVodTab) { onVodTab?.let { settings.setVodLastTab(it) } }
    // Screens visited, for the crash log (route names only, never their arguments).
    LaunchedEffect(destination) { destination?.route?.substringBefore('/')?.substringBefore('?')?.substringAfterLast('.')?.let { com.magstrem.core.common.Breadcrumbs.add("screen $it") } }
    val fullScreen = destination?.hasRoute<PlayerRoute>() == true || destination?.hasRoute<ProfilePickerRoute>() == true ||
        destination?.hasRoute<com.magstrem.feature.settings.OnboardingRoute>() == true ||
        destination?.hasRoute<com.magstrem.feature.livetv.MultiViewRoute>() == true ||
        destination?.hasRoute<VodPlayerRoute>() == true || destination?.hasRoute<com.magstrem.feature.livetv.CatchupRoute>() == true ||
        inPip // the guide's preview in a corner window: no rail or ticker around it
    val scope = rememberCoroutineScope()
    var alert by remember { mutableStateOf<Reminder?>(null) }
    val contentRequester = remember { FocusRequester() }
    var railFocused by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    // The viewer picked a screen in the rail and has not pressed anything since: focus should land in it.
    var wantContent by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // During a screen change both screens exist; focus must not be sent into the one that is leaving.
    val visibleEntries by nav.visibleEntries.collectAsState()
    val settled = visibleEntries.size <= 1
    val railRequester = remember { FocusRequester() }
    val atHome = destination?.hasRoute<HomeRoute>() == true
    // Score ticker along the bottom of the TV screens; gone (with a fade) as soon as anything goes full screen.
    val ticker: TickerViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val tickerEnabled by ticker.enabled.collectAsState()
    val allTickerItems by ticker.items.collectAsState()
    // Spoiler-free: headlines often carry results ("Chiefs beat Broncos"), so only games stay, without scores.
    val hideScores = com.magstrem.core.designsystem.LocalHideScores.current
    val tickerItems = if (hideScores) allTickerItems.filterIsInstance<com.magstrem.core.model.TickerItem.Score>() else allTickerItems
    val tickerScreen = atHome || destination?.hasRoute<GuideRoute>() == true || destination?.hasRoute<LiveTvRoute>() == true || destination?.hasRoute<SportsRoute>() == true
    val tickerLook by ticker.look.collectAsState()
    // Over a live channel played full screen too, when the viewer asked for it (not films, series, catch-up, multi-view
    // or the guide's corner window). It steps aside while the player's own controls, lists or banner are up.
    val playerOverlay = remember { com.magstrem.core.designsystem.PlayerOverlayState() }
    // The app's one video picture: screens claim it with StageVideo, the layer beneath them draws it.
    val videoStage = remember { com.magstrem.core.player.VideoStage() }
    val tickerOverChannel = tickerLook.overChannels && destination?.hasRoute<PlayerRoute>() == true && !inPip
    val tickerWanted = tickerEnabled && ((tickerScreen && !fullScreen) || tickerOverChannel)
    LaunchedEffect(tickerWanted) { ticker.setActive(tickerWanted) }
    val showTicker = tickerWanted && tickerItems.isNotEmpty() && !(tickerOverChannel && playerOverlay.covering)
    // The screens keep clear of the ticker (over a channel the picture runs under it).
    val tickerRoom = if (showTicker && !fullScreen) com.magstrem.core.designsystem.tickerReserve(tickerLook.position) else 0.dp
    val tickerOnTop = tickerLook.position == com.magstrem.core.model.TickerPosition.TOP
    val topLevelScreen = railItems.any { it.matches(destination) }

    // Profile limits: Live TV can be off for a profile, and a locked first profile owns Settings.
    val activeProfile by profiles.activeProfile.collectAsState(initial = null)
    val allProfiles by profiles.profiles.collectAsState(initial = emptyList())
    val liveTvOff = activeProfile?.liveTvOff == true
    val main = allProfiles.firstOrNull()
    val settingsLocked = main != null && main.locked && activeProfile != null && activeProfile?.id != main.id
    // Settings opened with the main PIN stay open for this profile until it changes.
    var settingsUnlockedFor by rememberSaveable { mutableStateOf<Long?>(null) }
    var settingsPinError by remember { mutableStateOf<String?>(null) }
    val route = destination?.route.orEmpty()
    val inSettings = route.startsWith("com.magstrem.feature.settings.") || destination?.hasRoute<com.magstrem.feature.profiles.ManageProfilesRoute>() == true ||
        destination?.hasRoute<com.magstrem.feature.sports.SportsSettingsRoute>() == true
    val askSettingsPin = inSettings && settingsLocked && settingsUnlockedFor != activeProfile?.id
    val liveRoute = destination?.hasRoute<GuideRoute>() == true || destination?.hasRoute<LiveTvRoute>() == true ||
        destination?.hasRoute<PlayerRoute>() == true || destination?.hasRoute<com.magstrem.feature.livetv.MultiViewRoute>() == true ||
        destination?.hasRoute<SportsRoute>() == true || destination?.hasRoute<com.magstrem.feature.livetv.CatchupRoute>() == true ||
        destination?.hasRoute<com.magstrem.feature.epg.CatchupGuideRoute>() == true
    var notice by remember { mutableStateOf<String?>(null) }
    // A locked profile (for example the one in use when the app last closed) opens only through the picker.
    val unlocked by profiles.unlockedThisSession.collectAsState()
    val onPicker = destination?.hasRoute<ProfilePickerRoute>() == true
    LaunchedEffect(activeProfile?.id, activeProfile?.locked, unlocked, onPicker, destination) {
        val p = activeProfile ?: return@LaunchedEffect
        if (destination != null && p.locked && p.id !in unlocked && !onPicker) nav.navigate(ProfilePickerRoute) { launchSingleTop = true }
    }
    LaunchedEffect(liveRoute, liveTvOff) {
        if (liveRoute && liveTvOff) {
            notice = "Live TV is off for ${activeProfile?.name ?: "this profile"}."
            nav.popBackStack()
        }
    }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(4_000); notice = null } }
    val visibleRail = if (liveTvOff) railItems.filter { it.route != GuideRoute() && it.route != LiveTvRoute() && it.route != SportsRoute && it.route != com.magstrem.feature.epg.CatchupGuideRoute() } else railItems

    fun openLink(link: ChannelLink) = scope.launch(kotlinx.coroutines.Dispatchers.Main) {
        val channel = channels.channelByRemoteId(link.playlistId, link.remoteId) ?: return@launch
        nav.navigate(PlayerRoute(channel.id)) { launchSingleTop = true }
    }

    // "When the app opens" (and coming back after a while away): Home, the last channel, or where the viewer left off.
    fun applyStart(action: com.magstrem.core.model.StartAction) {
        when (action) {
            com.magstrem.core.model.StartAction.Stay -> Unit
            com.magstrem.core.model.StartAction.Home -> nav.navigateTopLevel(HomeRoute)
            // Over Home, so Back from the channel lands there (never on whatever was open before the break).
            is com.magstrem.core.model.StartAction.Live -> nav.navigate(PlayerRoute(action.channelId)) { popUpTo(nav.graph.findStartDestination().id) }
            is com.magstrem.core.model.StartAction.Title -> nav.navigate(VodPlayerRoute(action.key)) { launchSingleTop = true }
            is com.magstrem.core.model.StartAction.Section -> railItems.firstOrNull { it.label == action.name }?.let { nav.navigateTopLevel(it.route) }
        }
    }
    // The side-menu section the viewer was last in (for "Where you left off"; the players record their own place).
    var lastSection by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(destination) { railItems.firstOrNull { it.matches(destination) }?.let { lastSection = it.label } }
    val lastSectionNow by androidx.compose.runtime.rememberUpdatedState(lastSection)

    // Launch flow: profile picker when several profiles exist, otherwise the start-up choice.
    var launchHandled by rememberSaveable { mutableStateOf(!firstLaunch) }
    LaunchedEffect(Unit) {
        if (launchHandled) return@LaunchedEffect
        launchHandled = true
        if (pendingLink.value != null || pendingMedia.value != null) return@LaunchedEffect
        // A TV with no playlist whose owner has not finished or skipped setup starts in the setup wizard.
        val playlistCount = runCatching { playlists.observe().first().size }.getOrDefault(1)
        if (com.magstrem.feature.settings.OnboardingGate.shouldStart(playlistCount, settings.onboardingDone.first())) {
            // The reads above can resume on a database thread; navigation must happen on the main thread.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { nav.navigate(com.magstrem.feature.settings.OnboardingRoute) }
            return@LaunchedEffect
        }
        if (profiles.needsPicker()) {
            nav.navigate(ProfilePickerRoute)
            return@LaunchedEffect
        }
        val s = settings.current()
        val action = com.magstrem.core.model.StartUpPlan.decide(s.startUp, s.continueUnfinished, settings.leftPlace(), s.lastChannelId, cold = true)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { applyStart(action) }
    }
    // Back after a while in the background: the start-up choice again (a short break leaves everything as it was).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        var stoppedAt = 0L
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    stoppedAt = android.os.SystemClock.elapsedRealtime()
                    val e = nav.currentBackStackEntry
                    val d = e?.destination
                    val place: com.magstrem.core.model.LeftPlace? = when {
                        d == null || d.hasRoute<PlayerRoute>() -> null // the live player records itself, paused or not
                        d.hasRoute<ProfilePickerRoute>() || d.hasRoute<com.magstrem.feature.settings.OnboardingRoute>() -> null
                        d.hasRoute<VodPlayerRoute>() -> runCatching { com.magstrem.core.model.LeftPlace.Title(e.toRoute<VodPlayerRoute>().key) }.getOrNull()
                        else -> lastSectionNow?.let { com.magstrem.core.model.LeftPlace.Section(it) }
                    }
                    if (place != null) appScope.launch { runCatching { settings.setLeftPlace(place) } }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> if (stoppedAt > 0L) {
                    val away = android.os.SystemClock.elapsedRealtime() - stoppedAt
                    stoppedAt = 0L
                    if (launchHandled && away >= StartUpTiming.awayAfterMs) scope.launch {
                        val s = settings.current()
                        val action = com.magstrem.core.model.StartUpPlan.decide(
                            s.startUp, s.continueUnfinished, settings.leftPlace(), s.lastChannelId, cold = false,
                            awayMs = away, awayThresholdMs = StartUpTiming.awayAfterMs,
                        )
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { applyStart(action) }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        pendingLink.collect { link -> if (link != null) { pendingLink.value = null; openLink(link) } }
    }
    // With "Reminders switch the channel": seconds left before the alert's channel opens by itself (null: only told).
    var switchIn by remember { mutableStateOf<Int?>(null) }
    val inPipNow by androidx.compose.runtime.rememberUpdatedState(inPip)
    val livePlayerNow by androidx.compose.runtime.rememberUpdatedState(destination?.hasRoute<PlayerRoute>() == true)
    LaunchedEffect(Unit) {
        reminders.alerts.collect { r ->
            if (!settings.current().reminderSwitches) { switchIn = null; alert = r; return@collect }
            scope.launch {
                kotlinx.coroutines.delay(com.magstrem.core.model.ReminderSwitch.waitMs(System.currentTimeMillis(), r.startMillis))
                // Away from the app (or shrunk into a corner) nothing starts by itself; the notification stays.
                fun onScreen() = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && !inPipNow
                val channel = channels.channelByRemoteId(r.playlistId, r.remoteId)
                if (!onScreen() || channel == null) return@launch
                if (livePlayerNow && com.magstrem.core.common.Breadcrumbs.playing?.first == channel.id) return@launch // already watching it
                alert = r
                for (left in (com.magstrem.core.model.ReminderSwitch.NOTICE_MS / 1_000).toInt() downTo 1) {
                    switchIn = left
                    kotlinx.coroutines.delay(1_000)
                    if (alert != r) return@launch // Back, or OK already opened it
                }
                alert = null
                if (onScreen()) openLink(ChannelLink(r.playlistId, r.remoteId))
            }
        }
    }
    // No goal or full-time banners in spoiler-free mode.
    LaunchedEffect(Unit) { scoreAlerts.alerts.collect { if (!settings.current().hideScores) scoreAlert = it } }
    LaunchedEffect(scoreAlert) { if (scoreAlert != null) { kotlinx.coroutines.delay(12_000); scoreAlert = null } }
    LaunchedEffect(Unit) { pendingFixture.collect { id -> if (id != null) { pendingFixture.value = null; nav.navigate(FixtureRoute(id)) } } }
    // A title from the TV's Play Next row resumes where it stopped (a locked profile still asks for its PIN first).
    LaunchedEffect(Unit) { pendingMedia.collect { key -> if (key != null) { pendingMedia.value = null; nav.navigate(VodPlayerRoute(key)) { launchSingleTop = true } } } }
    LaunchedEffect(alert) { if (alert != null) { kotlinx.coroutines.delay(20_000); alert = null } }

    // The viewer's own remote buttons (Settings → Remote buttons).
    val remoteMap by remember { settings.settings.map { it.remoteButtons }.distinctUntilChanged() }.collectAsStateWithLifecycle(emptyMap())
    val capturing by remoteCommands.capturing.collectAsStateWithLifecycle()
    val showFrameCounter by remember { settings.settings.map { it.showFrameCounter }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    val livePlayer = destination?.hasRoute<PlayerRoute>() == true
    val anyPlayer = livePlayer || destination?.hasRoute<VodPlayerRoute>() == true
    // A downloaded update, offered on Home only (never over a player): OK installs it, Back leaves it for later.
    val updateInstall by (updater?.state ?: remember { MutableStateFlow(com.magstrem.core.data.UpdateInstall.Idle) }).collectAsStateWithLifecycle()
    var updateLater by rememberSaveable { mutableStateOf<String?>(null) }
    var updateAsked by rememberSaveable { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val updatePrompt = UpdatePrompt.shown(updateInstall, later = updateLater, asked = updateAsked)
        ?.takeIf { destination?.hasRoute<HomeRoute>() == true && !inPip }
    // Sleep timer and "nobody is watching": asked once a second; they only ever act while a player is on screen.
    val watching = anyPlayer || destination?.hasRoute<com.magstrem.feature.livetv.CatchupRoute>() == true ||
        destination?.hasRoute<com.magstrem.feature.livetv.MultiViewRoute>() == true // (mpv plays inside the on-demand player's route)
    val autoStopMinutes by remember { settings.settings.map { it.autoStopMinutes }.distinctUntilChanged() }.collectAsStateWithLifecycle(0)
    val watchingNow by androidx.compose.runtime.rememberUpdatedState(watching)
    val autoStopNow by androidx.compose.runtime.rememberUpdatedState(autoStopMinutes)
    var sleepStatus by remember { mutableStateOf(com.magstrem.core.playback.SleepStatus()) }
    var sleepNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val s = sleep.status(watchingNow, autoStopNow)
            if (s.fire != null) {
                // Out of the player first (so picture-in-picture is not offered), then out of the way.
                nav.navigateTopLevel(HomeRoute)
                kotlinx.coroutines.delay(300)
                stepAside()
            }
            sleepStatus = s
            kotlinx.coroutines.delay(1_000)
        }
    }
    LaunchedEffect(sleepNote) { if (sleepNote != null) { kotlinx.coroutines.delay(3_000); sleepNote = null } }
    // Chosen on the phone: opened here, wherever the viewer is, with a short note saying where it came from.
    if (phonePicks != null) LaunchedEffect(phonePicks) {
        phonePicks.picks.collect { p ->
            // A player on screen gives way (it reads its channel or title once, when it opens).
            val top = nav.currentBackStackEntry?.destination
            if (top?.hasRoute<PlayerRoute>() == true || top?.hasRoute<VodPlayerRoute>() == true) nav.popBackStack()
            when (p) {
                is com.magstrem.core.data.PhonePick.Channel -> nav.navigate(PlayerRoute(p.channelId))
                is com.magstrem.core.data.PhonePick.Title -> nav.navigate(if (p.play) VodPlayerRoute(p.key.encode()) else DetailsRoute(p.key.encode()))
            }
            sleepNote = "From your phone: ${p.label}"
        }
    }
    val remoteScope = rememberCoroutineScope()
    fun runRemote(action: com.magstrem.core.model.RemoteAction) {
        when {
            action == RemoteAction.NOTHING -> Unit
            action == RemoteAction.SLEEP_TIMER -> sleepNote = sleep.cycle()?.let { "Sleep timer: $it minutes" } ?: "Sleep timer off"
            // In a player, its own actions (and Back to the last channel) are carried out by the player.
            anyPlayer && (action.inPlayer || action == RemoteAction.LAST_CHANNEL) -> remoteCommands.send(action)
            // The live player opens the guide itself: back to the guide it came from, never a fresh top-level guide
            // that would drop the player from the back stack (Back from that guide would then land on Home).
            livePlayer && action == RemoteAction.GUIDE -> remoteCommands.send(action)
            action.inPlayer -> Unit // nothing playing: nothing to pause, record or switch
            action == RemoteAction.LAST_CHANNEL -> remoteScope.launch { settings.current().lastChannelId?.let { id -> nav.navigate(PlayerRoute(id)) { launchSingleTop = true } } }
            else -> {
                val route: Any? = when (action) {
                    RemoteAction.GUIDE -> GuideRoute().takeUnless { liveTvOff }
                    RemoteAction.HOME -> HomeRoute
                    RemoteAction.SPORTS -> SportsRoute.takeUnless { liveTvOff }
                    RemoteAction.ON_DEMAND -> vodLandingKind(vodLanding, vodLast).route()
                    RemoteAction.RECORDINGS -> RecordingsRoute
                    RemoteAction.SEARCH -> SearchRoute()
                    RemoteAction.SETTINGS -> SettingsRoute // still behind the main profile's PIN when that is set
                    else -> null
                }
                route?.let { nav.navigateTopLevel(it); wantContent = true }
            }
        }
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            // First of all: note whether this is a held key repeating, for the focus rules further in (HeldKeys).
            com.magstrem.core.designsystem.HeldKeys.track(e)
            val code = e.key.nativeKeyCode
            if (okGuard.swallow(code, e.type == KeyEventType.KeyDown, e.nativeKeyEvent.repeatCount, nav.visibleEntries.value.size > 1)) return@onPreviewKeyEvent true
            // A remapped button does its new job everywhere, its normal one nowhere (both press and release).
            // The remote's search / mic key, outside the players (they use it for voice commands): Search, listening.
            if (!capturing && !inPip && !anyPlayer && (code == KeyEvent.KEYCODE_SEARCH || code == KeyEvent.KEYCODE_VOICE_ASSIST) && remoteMap[code] == null) {
                if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { nav.navigateTopLevel(SearchRoute(voice = true)); wantContent = true }
                return@onPreviewKeyEvent true
            }
            if (!capturing && !inPip) remoteMap[code]?.let { action ->
                if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) runRemote(action)
                return@onPreviewKeyEvent true
            }
            // While a banner is shown, OK opens it and Back dismisses it; other keys pass through.
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            // Any button counts as someone watching; the one that answers "about to stop" does nothing else.
            if (e.nativeKeyEvent.repeatCount == 0 && sleep.keyPressed(watching, autoStopMinutes)) {
                sleepStatus = com.magstrem.core.playback.SleepStatus()
                sleepNote = "Still watching: carrying on"
                return@onPreviewKeyEvent true
            }
            wantContent = false
            scoreAlert?.let { sa ->
                when (e.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { scoreAlert = null; nav.navigate(FixtureRoute(sa.fixtureId)); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_BACK -> { scoreAlert = null; return@onPreviewKeyEvent true }
                }
            }
            crashResume?.let { offer ->
                when (e.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { crashResume = null; nav.navigate(PlayerRoute(offer.first)); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_BACK -> { crashResume = null; return@onPreviewKeyEvent true }
                }
            }
            if (alert == null) updatePrompt?.let { u ->
                val ok = e.key.nativeKeyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.key.nativeKeyCode == KeyEvent.KEYCODE_ENTER
                if (!ok && e.key.nativeKeyCode != KeyEvent.KEYCODE_BACK) return@let
                when (u) {
                    is com.magstrem.core.data.UpdateInstall.Ready ->
                        if (ok) { updateAsked = u.version; appScope.launch { updater?.install() } } else updateLater = u.version
                    is com.magstrem.core.data.UpdateInstall.NeedsPermission ->
                        if (ok) { updateAsked = u.version; updater?.let { runCatching { context.startActivity(it.permissionIntent()) } } } else updateLater = u.version
                    is com.magstrem.core.data.UpdateInstall.Failed -> {
                        if (!ok) updateLater = updateAsked
                        updateAsked = null
                        updater?.reset() // back to the checked file, offered again unless left for later
                    }
                    else -> if (!ok) { updateLater = updateAsked; updateAsked = null }
                }
                return@onPreviewKeyEvent true
            }
            val a = alert ?: return@onPreviewKeyEvent false
            when (e.key.nativeKeyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { alert = null; openLink(ChannelLink(a.playlistId, a.remoteId)); true }
                KeyEvent.KEYCODE_BACK -> { alert = null; true }
                else -> false
            }
        },
    ) {
        // Beneath every screen, so their controls and panels draw over the picture.
        com.magstrem.core.player.SharedVideoLayer(videoStage, MagMotion.glide())
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = if (fullScreen) 0.dp else ContentStart, top = if (tickerOnTop) tickerRoom else 0.dp, bottom = if (tickerOnTop) 0.dp else tickerRoom)
                .onFocusChanged { contentFocused = it.hasFocus }
                .focusRequester(contentRequester)
                .focusRestorer()
                .focusGroup(),
        ) {
            // Rows at the left edge hand Left to the rail directly (see TvFocus.kt); there is no rail in full screen.
            androidx.compose.runtime.CompositionLocalProvider(
                com.magstrem.core.designsystem.LocalRailFocus provides railRequester.takeIf { !fullScreen },
                com.magstrem.core.designsystem.LocalScreenBleed provides if (fullScreen) 0.dp else ContentStart,
                com.magstrem.core.designsystem.LocalPlayerOverlay provides playerOverlay,
                com.magstrem.core.player.LocalVideoStage provides videoStage,
            ) {
            NavHost(
                navController = nav, startDestination = HomeRoute,
                // Screens arrive with a short fade and a slight settle; the one leaving gets out of the way faster.
                enterTransition = { fadeIn(MagMotion.standard()) + androidx.compose.animation.scaleIn(MagMotion.standard(), initialScale = 0.985f) },
                exitTransition = { fadeOut(MagMotion.quick()) },
                popEnterTransition = { fadeIn(MagMotion.standard()) },
                popExitTransition = { fadeOut(MagMotion.quick()) + androidx.compose.animation.scaleOut(MagMotion.quick(), targetScale = 0.985f) },
            ) {
                homeScreen(
                    onPlay = { nav.navigate(PlayerRoute(it)) },
                    // The guide is the one place for live channels: a category from Home opens it on that group.
                    onOpenCategory = { p, c -> nav.navigate(GuideRoute(p, c)) },
                    onAddPlaylist = { nav.navigate(com.magstrem.feature.settings.OnboardingRoute) },
                    onSwitchProfile = { nav.navigate(ProfilePickerRoute) },
                    onSearch = { nav.navigateTopLevel(SearchRoute()) },
                    onGuide = { nav.navigateTopLevel(GuideRoute()) },
                    onPlayReminder = { openLink(ChannelLink(it.playlistId, it.remoteId)) },
                    onResume = { nav.navigate(VodPlayerRoute(it.key.encode())) },
                    onOpenMedia = { nav.navigate(DetailsRoute(it.key.encode())) },
                    onOpenFixture = { nav.navigate(FixtureRoute(it)) },
                    onMultiView = { nav.navigate(com.magstrem.feature.livetv.MultiViewRoute(it)) },
                    onDeviceSetup = { nav.navigate(com.magstrem.feature.settings.DeviceSetupRoute) },
                )
                libraryScreen(
                    onOpen = { nav.navigate(DetailsRoute(it.key.encode())) },
                    onAddSource = { nav.navigate(MediaSourcesRoute) },
                    onPlay = { nav.navigate(VodPlayerRoute(it.key.encode())) },
                    onAddTmdbKey = { nav.navigate(com.magstrem.feature.settings.ApiKeyEntryRoute(com.magstrem.core.data.integrations.SecretKind.TMDB_API_KEY.name)) },
                )
                detailsScreen(
                    onPlay = { item, fromStart -> nav.navigate(VodPlayerRoute(item.key.encode(), fromStart)) },
                    onOpen = { nav.navigate(DetailsRoute(it.key.encode())) },
                    onSearch = { nav.navigate(SearchRoute(it)) },
                    onPlaySource = { item, source -> nav.navigate(VodPlayerRoute(item.key.encode(), source = source)) },
                    onPerson = { c -> c.tmdbPersonId?.let { nav.navigate(com.magstrem.feature.details.PersonRoute(it, c.name)) } },
                    onStudio = { id, name -> nav.navigate(com.magstrem.feature.details.StudioRoute(id, name)) },
                    onGenre = { id, name -> nav.navigate(com.magstrem.feature.details.GenreRoute(id, name)) },
                )
                personScreen(onOpen = { nav.navigate(DetailsRoute(it.key.encode())) }, onSearch = { nav.navigate(SearchRoute(it)) })
                discoveryScreens(onOpen = { nav.navigate(DetailsRoute(it.key.encode())) }, onSearch = { nav.navigate(SearchRoute(it)) })
                vodPlayerScreen(
                    onExit = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
                    onSwitch = { route -> nav.navigate(route) { popUpTo<VodPlayerRoute> { inclusive = true } } },
                    // MultiView replaces the film player (frees its decoder and connection); the film carries on in window 1.
                    onMultiView = { key, at ->
                        nav.navigate(com.magstrem.feature.livetv.MultiViewRoute(title = key, titleAtMs = at)) { popUpTo<VodPlayerRoute> { inclusive = true } }
                    },
                )
                sportsScreens(
                    onOpenFixture = { nav.navigate(FixtureRoute(it)) },
                    onOpenTable = { id, name -> nav.navigate(LeagueTableRoute(id, name)) },
                    onPlayChannel = { nav.navigate(PlayerRoute(it)) },
                    onOpenSettings = { nav.navigate(SportsSettingsRoute) },
                    onPlayMedia = { key -> nav.navigate(VodPlayerRoute(key)) },
                )
                liveTvScreens(
                    onVoiceNavigate = { d ->
                        nav.navigateTopLevel(
                            when (d) {
                                com.magstrem.core.model.VoiceDestination.SETTINGS -> SettingsRoute
                                com.magstrem.core.model.VoiceDestination.MOVIES -> MoviesRoute
                                com.magstrem.core.model.VoiceDestination.TV_SHOWS -> TvShowsRoute
                                com.magstrem.core.model.VoiceDestination.SEARCH -> SearchRoute(voice = true)
                                com.magstrem.core.model.VoiceDestination.GUIDE -> GuideRoute()
                                com.magstrem.core.model.VoiceDestination.HOME -> HomeRoute
                            },
                        )
                    },
                    onVoiceSearch = { q -> nav.navigateTopLevel(SearchRoute(query = q)) },
                    onPlay = { nav.navigate(PlayerRoute(it)) },
                    onAddPlaylist = { nav.navigate(com.magstrem.feature.settings.OnboardingRoute) },
                    onExitPlayer = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
                    onOpenGuide = { nav.navigate(GuideRoute()) { launchSingleTop = true } },
                    onAssignGuide = { nav.navigate(AssignGuideRoute(it)) },
                    // MultiView replaces the full-screen player (frees its decoder and connection).
                    onMultiView = { id -> nav.navigate(com.magstrem.feature.livetv.MultiViewRoute(id)) { popUpTo<PlayerRoute> { inclusive = true } } },
                    onExitMultiView = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
                    onMultiViewMany = { ids ->
                        nav.navigate(com.magstrem.feature.livetv.MultiViewRoute(ids.first(), ids.drop(1).joinToString(","))) { popUpTo<PlayerRoute> { inclusive = true } }
                    },
                    // Back from full screen into the guide, or the sports hub, keeps the picture running in its window.
                    keepsPlayingOnExit = { nav.previousBackStackEntry?.destination?.let { it.hasRoute<GuideRoute>() || it.hasRoute<SportsRoute>() } == true },
                    backIsGuide = { nav.previousBackStackEntry?.destination?.hasRoute<GuideRoute>() == true },
                    // Catch-up has its own player: archive-aware seeking on the programme's clock, Watch live.
                    onPlayCatchup = { key -> nav.navigate(com.magstrem.feature.livetv.CatchupRoute(key)) },
                    onExitCatchup = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
                    onWatchLive = { id ->
                        // Started from that channel's player ("Start over"): go back to it rather than stacking another.
                        val under = nav.previousBackStackEntry
                        if (under?.destination?.hasRoute<PlayerRoute>() == true && under.toRoute<PlayerRoute>().channelId == id) nav.popBackStack()
                        else nav.navigate(PlayerRoute(id)) { popUpTo<com.magstrem.feature.livetv.CatchupRoute> { inclusive = true } }
                    },
                )
                epgScreens(
                    onPlay = { nav.navigate(PlayerRoute(it)) },
                    onPlayRecording = { nav.navigate(VodPlayerRoute(MediaKey.recording(it).encode(), fromStart = false)) },
                    onBack = { nav.popBackStack() },
                    onAssignGuide = { nav.navigate(AssignGuideRoute(it)) },
                    onCustomize = { nav.navigate(com.magstrem.feature.settings.GuideLookRoute) },
                    onPlayCatchup = { key -> nav.navigate(com.magstrem.feature.livetv.CatchupRoute(key)) },
                    onCatchupGuide = { id -> nav.navigate(com.magstrem.feature.epg.CatchupGuideRoute(id)) },
                    onPlayCustomChannel = { id -> nav.navigate(VodPlayerRoute(MediaKey.customChannel(id).encode())) },
                    onCustomTv = { nav.navigate(com.magstrem.feature.epg.CustomTvRoute) },
                )
                searchScreen(
                    onPlay = { nav.navigate(PlayerRoute(it)) },
                    onOpenMedia = { nav.navigate(DetailsRoute(it.key.encode())) },
                    onPlayCatchup = { key -> nav.navigate(com.magstrem.feature.livetv.CatchupRoute(key)) },
                )
                profileScreens(
                    onPicked = { if (!nav.popBackStack()) nav.navigate(HomeRoute) },
                    onManage = { nav.navigate(ManageProfilesRoute) },
                )
                composable<com.magstrem.feature.settings.OnboardingRoute> {
                    com.magstrem.feature.settings.OnboardingScreen(
                        onFinished = {
                            nav.navigate(HomeRoute) { popUpTo(com.magstrem.feature.settings.OnboardingRoute) { inclusive = true }; launchSingleTop = true }
                        },
                        // Add-ons and keys use the same entry screens as Settings; saving or Back returns to the list.
                        onEnterSecret = { kind -> nav.navigate(com.magstrem.feature.settings.ApiKeyEntryRoute(kind.name)) },
                        onOpenKeys = { nav.navigate(MetadataKeysRoute) },
                    )
                }
                settingsScreens(
                    onOpenProviderHealth = { nav.navigate(com.magstrem.feature.settings.ProviderHealthRoute) },
                    onOpenPerformanceCheck = { nav.navigate(com.magstrem.feature.settings.PerformanceCheckRoute) },
                    onAddSource = { nav.navigate(AddSourceRoute(it.name)) },
                    onOpenEpgReview = { nav.navigate(EpgReviewRoute) },
                    onOpenDiagnostics = { nav.navigate(DiagnosticsRoute) },
                    onOpenProfiles = { nav.navigate(ManageProfilesRoute) },
                    onOpenHomeLayout = { nav.navigate(HomeLayoutRoute) },
                    onOpenHidden = { nav.navigate(HiddenChannelsRoute) },
                    onOpenMediaSources = { nav.navigate(MediaSourcesRoute) },
                    // Add-ons go through the one key/address entry screen (phone QR, paste or typed).
                    onAddServer = { k ->
                        if (k == com.magstrem.feature.settings.MediaServerKind.ADDON) nav.navigate(com.magstrem.feature.settings.ApiKeyEntryRoute(com.magstrem.core.data.integrations.SecretKind.STREMIO_MANIFEST_URL.name))
                        else nav.navigate(AddServerRoute(k.name))
                    },
                    onEnterSecret = { kind -> nav.navigate(com.magstrem.feature.settings.ApiKeyEntryRoute(kind.name)) },
                    onEditRows = { type -> nav.navigate(com.magstrem.feature.settings.RowEditorRoute(type.name)) },
                    onPlexLink = { nav.navigate(PlexLinkRoute) },
                    onMetadataKeys = { nav.navigate(MetadataKeysRoute) },
                    onOpenSpatialPosters = { nav.navigate(com.magstrem.feature.settings.SpatialPostersRoute) },
                    onOpenParental = { nav.navigate(com.magstrem.feature.settings.ParentalLocksRoute) },
                    onOpenSports = { nav.navigate(SportsSettingsRoute) },
                    onOpenLicenses = { nav.navigate(com.magstrem.feature.settings.LicensesRoute) },
                    onOpenCaptions = { nav.navigate(com.magstrem.feature.settings.CaptionSettingsRoute) },
                    onOpenCompanion = { nav.navigate(com.magstrem.feature.settings.CompanionRoute) },
                    onBack = { nav.popBackStack() },
                    onOpenDeviceSetup = { nav.navigate(com.magstrem.feature.settings.DeviceSetupRoute) },
                    onOpenGuideLook = { nav.navigate(com.magstrem.feature.settings.GuideLookRoute) },
                    onOpenRemoteButtons = { nav.navigate(com.magstrem.feature.settings.RemoteButtonsRoute) },
                )
            }
            }
        }
        if (!fullScreen) {
            SideRail(
                items = visibleRail,
                destination = destination,
                onSelect = { item ->
                    nav.navigateTopLevel(item.route)
                    wantContent = true
                },
                onFocusChange = { railFocused = it },
                modifier = Modifier.focusRequester(railRequester),
                // Shown only while it has the remote: choosing a section hands the whole width to that screen.
                shown = railFocused,
                screen = contentRequester,
                // Closes MagStrem: players stop and release their streams as the screen goes.
                onExit = { (context as? android.app.Activity)?.finish() },
            )
            // The guide and Live TV fill the top of the screen with what is on; the pills would sit on top of it.
            // The catch-up guide's day list runs up to the top right corner.
            val fullBleed = destination?.hasRoute<GuideRoute>() == true || destination?.hasRoute<LiveTvRoute>() == true ||
                destination?.hasRoute<com.magstrem.feature.epg.CatchupGuideRoute>() == true
            if (topLevelScreen && !fullBleed) StatusPills(playlists, Modifier.align(Alignment.TopEnd).padding(top = 15.dp, end = 22.dp))
        }
        // Back on Home moves to the rail first; Back in the rail on Home leaves the app (default handling).
        BackHandler(enabled = atHome && !railFocused) { runCatching { railRequester.requestFocus() } }
        // Focus must never be lost, and choosing a screen in the rail must land in it. One rule covers both, driven
        // by frames rather than timers so it behaves the same on a slow box and in tests:
        //  - nothing focused (content was replaced under the focused item, a list reloaded, a panel closed): take
        //    the screen's entry point as soon as it has one; if it is still loading after a moment, hold the rail.
        //  - rail focused after choosing a screen: step right into it once the screen change has finished and
        //    something there can take focus. Stepping right never disturbs focus when nothing is there yet,
        //    unlike asking an empty screen for focus, which takes it off the rail and leaves it nowhere.
        LaunchedEffect(wantContent, contentFocused, railFocused, settled, entry, fullScreen, askSettingsPin) {
            if (askSettingsPin) return@LaunchedEffect // the PIN pad holds focus
            if (contentFocused) { if (settled) wantContent = false; return@LaunchedEffect }
            if (railFocused && !wantContent) return@LaunchedEffect
            // Timed in real time, not frames: a source can take seconds to answer however fast the screen draws.
            val start = android.os.SystemClock.uptimeMillis()
            while (android.os.SystemClock.uptimeMillis() - start < 8_000) {
                androidx.compose.runtime.withFrameNanos { }
                if (contentFocused) return@LaunchedEffect
                if (railFocused) {
                    if (settled && focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Right)) {
                        runCatching { contentRequester.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }
                        return@LaunchedEffect
                    }
                } else {
                    if (runCatching { contentRequester.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) return@LaunchedEffect
                    // Still loading: give the remote something to hold, and keep waiting to step in.
                    if (android.os.SystemClock.uptimeMillis() - start > 1_500 && !fullScreen) { wantContent = true; runCatching { railRequester.requestFocus() } }
                }
            }
            wantContent = false
        }

        // Across the bottom or the top, or a shorter box in a bottom corner inside the TV's title-safe area.
        val tickerPlace = when (tickerLook.position) {
            com.magstrem.core.model.TickerPosition.BOTTOM -> Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            com.magstrem.core.model.TickerPosition.TOP -> Modifier.align(Alignment.TopCenter).fillMaxWidth()
            com.magstrem.core.model.TickerPosition.BOTTOM_LEFT -> Modifier.align(Alignment.BottomStart).padding(start = Spacing.SafeHorizontal, bottom = com.magstrem.core.designsystem.TickerCornerInset).fillMaxWidth(TICKER_CORNER_WIDTH)
            com.magstrem.core.model.TickerPosition.BOTTOM_RIGHT -> Modifier.align(Alignment.BottomEnd).padding(end = Spacing.SafeHorizontal, bottom = com.magstrem.core.designsystem.TickerCornerInset).fillMaxWidth(TICKER_CORNER_WIDTH)
        }
        AnimatedVisibility(
            showTicker, modifier = tickerPlace,
            enter = fadeIn(MagMotion.standard()) + androidx.compose.animation.slideInVertically(MagMotion.spring()) { if (tickerOnTop) -it else it },
            exit = fadeOut(MagMotion.standard()),
        ) {
            com.magstrem.core.designsystem.ScoreTicker(tickerItems, label = if (hideScores) "Games" else "Latest scores", look = tickerLook)
        }

        if (showFrameCounter && !inPip) com.magstrem.core.designsystem.FrameCounterOverlay(resetKey = route, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))

        val sleepWarning = sleepStatus.warning
        AnimatedVisibility((sleepWarning != null || sleepNote != null) && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter).padding(32.dp)) {
            GlassPanel(Modifier.width(620.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (sleepWarning != null) {
                        Text(
                            if (sleepWarning == com.magstrem.core.playback.StopReason.SLEEP_TIMER) "Sleep timer" else "Still watching?",
                            style = MaterialTheme.typography.labelLarge, color = MagColors.Warning,
                        )
                        Text("Stopping in ${sleepStatus.secondsLeft} s", style = MaterialTheme.typography.titleLarge)
                        Text("Press any button to keep watching", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                    } else Text(sleepNote.orEmpty(), style = MaterialTheme.typography.titleMedium)
                }
            }
        }

        AnimatedVisibility(scoreAlert != null && alert == null && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd).padding(32.dp)) {
            val sa = scoreAlert ?: return@AnimatedVisibility
            GlassPanel(Modifier.width(520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Your team", style = MaterialTheme.typography.labelLarge, color = MagColors.Warning)
                    Text(sa.message, style = MaterialTheme.typography.titleLarge)
                    Text("Press OK for the match. Back to dismiss", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                }
            }
        }

        AnimatedVisibility(crashResume != null && alert == null && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd).padding(32.dp)) {
            val offer = crashResume ?: return@AnimatedVisibility
            GlassPanel(Modifier.width(520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("MagStrem closed unexpectedly", style = MaterialTheme.typography.labelLarge, color = MagColors.Warning)
                    Text("Resume last playback?", style = MaterialTheme.typography.titleLarge)
                    if (offer.second.isNotBlank()) Text(offer.second, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    Text("Press OK to watch. Back to dismiss", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                }
            }
        }
        AnimatedVisibility(updatePrompt != null && alert == null && scoreAlert == null && crashResume == null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd).padding(32.dp)) {
            val u = updatePrompt ?: return@AnimatedVisibility
            UpdatePrompt.Panel(u)
        }
        AnimatedVisibility(alert != null && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd).padding(32.dp)) {
            val a = alert ?: return@AnimatedVisibility
            GlassPanel(Modifier.width(520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Starting soon", style = MaterialTheme.typography.labelLarge, color = MagColors.Warning)
                    Text(a.title, style = MaterialTheme.typography.titleLarge)
                    Text(a.channelName, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    val left = switchIn
                    Text(
                        if (left == null) "Press OK to watch. Back to dismiss" else "Opens in $left s. OK to watch now, Back to stay here",
                        style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary,
                    )
                }
            }
        }
        if (askSettingsPin) {
            SettingsPinPad(
                main.name, settingsPinError,
                onSubmit = { pin ->
                    scope.launch {
                        val r = profiles.checkPin(main.id, pin)
                        settingsPinError = r.error
                        if (r.error == null) settingsUnlockedFor = activeProfile?.id
                    }
                },
                onCancel = { settingsPinError = null; nav.popBackStack() },
            )
        }
        notice?.let { n ->
            GlassPanel(Modifier.align(Alignment.TopCenter).padding(top = 32.dp).width(560.dp)) { Text(n, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

/** The main profile's PIN, asked when another profile opens Settings. Back leaves Settings. */
@Composable
private fun SettingsPinPad(mainName: String, error: String?, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    com.magstrem.core.designsystem.PinPad(
        "Settings are locked", "Enter $mainName's PIN with the arrow keys (or number keys).",
        onSubmit = onSubmit, onCancel = onCancel, error = error,
    )
}

private fun NavHostController.navigateTopLevel(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}
