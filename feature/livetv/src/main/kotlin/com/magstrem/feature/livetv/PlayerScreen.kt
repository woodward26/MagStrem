package com.magstrem.feature.livetv

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.shortTitle
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.MagIconButton
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.StatComparison
import com.magstrem.core.designsystem.StatusPill
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.abbr
import com.magstrem.core.designsystem.scoreBug
import androidx.compose.ui.layout.onSizeChanged
import com.magstrem.core.designsystem.statusText
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.CompositionLocalProvider
import com.magstrem.core.designsystem.LocalBackLayers
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.rememberBackLayers
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagMotion
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.TrackOption
import java.text.DateFormat
import java.util.Date
import com.magstrem.core.model.metaLine

private enum class Panel { NONE, AUDIO, SUBTITLES, VERSIONS, SOURCES, STATS, GAMES, SYNC, SUBSYNC, CHANNELS }


/**
 * Full-screen live player.
 *
 * Remote mapping while just watching (hold Back: leave and stop the stream; a press keeps it in the guide's window):
 * Up/Down or CH+/CH− zap (with a short banner), digits tune directly,
 * OK and Left open the channel list over the picture, Right and Info show the controls, Guide opens the guide,
 * Menu opens audio tracks, Play/Pause toggles. Back closes whatever is open first; only then does it leave.
 */
@Composable
fun PlayerScreen(
    onExit: () -> Unit,
    onOpenGuide: () -> Unit,
    onMultiView: (Long) -> Unit = {},
    /** Several live games at once (from the channel list's Live games); falls back to the first channel. */
    onMultiViewMany: (List<Long>) -> Unit = { ids -> ids.firstOrNull()?.let(onMultiView) },
    /** True when Back returns to a screen that can keep the picture playing (the guide). */
    keepsPlayingOnExit: () -> Boolean = { false },
    /** True when Back returns to the guide itself (the guide key then goes back to it rather than opening another). */
    backIsGuide: () -> Boolean = keepsPlayingOnExit,
    /** Plays a catch-up item (encoded media key) in the on-demand player: "Start over". */
    onPlayCatchup: (String) -> Unit = {},
    /** A spoken "open movies", "go to settings"… (the guide is opened here, like its key). */
    onVoiceNavigate: (com.magstrem.core.model.VoiceDestination) -> Unit = {},
    /** A spoken search, or anything that matched no command: search for what was said. */
    onVoiceSearch: (String) -> Unit = {},
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val captionStatus by remember(controller) { controller?.captions?.status ?: kotlinx.coroutines.flow.MutableStateFlow(com.magstrem.core.player.CaptionEngine.Status.Off) }.collectAsStateWithLifecycle()
    val captionsOn = captionStatus !is com.magstrem.core.player.CaptionEngine.Status.Off
    val handedBack by viewModel.handedBack.collectAsStateWithLifecycle()
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scoreboard by viewModel.scoreboard.collectAsStateWithLifecycle()
    // Fan View: the game's stats beside a smaller picture. Only open/close and the game change recompose this screen;
    // the stats themselves are read inside the panels.
    val fanGame by viewModel.fanViewGame.collectAsStateWithLifecycle()
    val fanOpen by viewModel.fanViewOpen.collectAsStateWithLifecycle()
    val fanSplit by viewModel.fanViewSplit.collectAsStateWithLifecycle()
    val fanSideFocus = remember { FocusRequester() }
    val fanPlayersFocus = remember { FocusRequester() }
    // Written by the panels' focus callbacks, read only by the key handler and the ring around the picture.
    val fanPanelFocused = remember { mutableStateOf(false) }
    val videoFocused = remember { mutableStateOf(false) }
    val scoresVisible by viewModel.scoresVisible.collectAsStateWithLifecycle()
    val sportsReady by viewModel.sportsReady.collectAsStateWithLifecycle()
    val liveGames by viewModel.liveGames.collectAsStateWithLifecycle()
    val recentChannels by viewModel.recentChannels.collectAsStateWithLifecycle()
    val recentNow by viewModel.recentNow.collectAsStateWithLifecycle()
    val thisGame by viewModel.thisGame.collectAsStateWithLifecycle()
    val groupRows by viewModel.groupRows.collectAsStateWithLifecycle()
    val browsePage by viewModel.browsePage.collectAsStateWithLifecycle()
    val browseNow by viewModel.browseNow.collectAsStateWithLifecycle()
    val okPauses by viewModel.okPauses.collectAsStateWithLifecycle()
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    val upDown by viewModel.upDown.collectAsStateWithLifecycle()
    val listFocusNow by viewModel.listFocusNow.collectAsStateWithLifecycle()
    val listPrefs by viewModel.listPrefs.collectAsStateWithLifecycle()
    val liveBoard by viewModel.liveBoard.collectAsStateWithLifecycle()
    val multiViewSlots by viewModel.multiViewSlots.collectAsStateWithLifecycle()
    var listToken by remember { mutableStateOf(0) }
    var sideTab by remember { mutableStateOf(SideTab.LIVE) }
    var sideTabsFocused by remember { mutableStateOf(false) }
    val timeshiftState by viewModel.timeshiftState.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val timeshiftOn by viewModel.timeshiftOn.collectAsStateWithLifecycle()

    var hudVisible by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    var bannerUntil by remember { mutableLongStateOf(0L) }
    var bannerVisible by remember { mutableStateOf(false) }
    // The channel banner would lie across the panels: opening Fan View puts it away.
    LaunchedEffect(fanOpen) { if (fanOpen) bannerVisible = false }
    val rootFocus = remember { FocusRequester() }
    val hudFocus = remember { FocusRequester() }
    // Zone 1 of the controls: play/pause in the middle of the picture (zone 2 is the row of pills at the bottom).
    val centerFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }

    // Zap banner: show channel info briefly after every tune.
    LaunchedEffect(ui.tuneCount) {
        if (ui.tuneCount == 0) return@LaunchedEffect
        bannerVisible = true
        // 0 = the banner stays until Back or Info (Settings → Appearance & themes → Info banner).
        val timeout = viewModel.osdTimeoutMs.value
        if (timeout > 0) {
            kotlinx.coroutines.delay(timeout)
            bannerVisible = false
        }
    }
    val appearance = com.magstrem.core.designsystem.LocalAppearance.current
    val osdShade = OsdLook.shade(appearance.osdBackdrop)
    val osdAtBottom = appearance.osdPosition == com.magstrem.core.model.OsdPosition.BOTTOM
    var hudPx by remember { mutableStateOf(0) }
    // A banner that stays: Back puts it away (and only it, the player stays).
    val osdTimeout by viewModel.osdTimeoutMs.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = bannerVisible && !hudVisible && panel == Panel.NONE && osdTimeout == 0L) { bannerVisible = false }
    // The channel list over the picture, opened on the channel playing.
    val openChannelList = {
        viewModel.openChannelList()
        listToken++
        hudVisible = false
        panel = Panel.CHANNELS
    }
    // Auto-hide HUD after inactivity (not while a panel is open).
    LaunchedEffect(hudVisible, lastInteraction, panel) {
        if (hudVisible && panel == Panel.NONE) {
            kotlinx.coroutines.delay(7_000)
            hudVisible = false
        }
    }
    // Focus must land on what is shown; panels and the control row are lazy lists composed a frame later,
    // so a single request can miss them and leave the remote talking to nothing.
    LaunchedEffect(hudVisible, panel) {
        // The channel list places the cursor itself (on the channel playing).
        if (panel == Panel.CHANNELS) return@LaunchedEffect
        val ok = when {
            panel != Panel.NONE -> panelFocus.requestWhenReady()
            hudVisible -> centerFocus.requestWhenReady() || hudFocus.requestWhenReady()
            else -> rootFocus.requestWhenReady()
        }
        if (!ok) rootFocus.requestWhenReady()
    }

    // The guide this player was opened from is still underneath: go back to it (the picture keeps playing in its
    // preview) instead of stacking another guide, so Back from that guide never skips past it to Home.
    val openGuide = {
        if (backIsGuide()) { viewModel.handBack(); onExit() } else onOpenGuide()
    }

    var swallowOkUp by remember { mutableStateOf(false) }
    // Remote buttons the viewer set up in Settings → Remote buttons.
    LaunchedEffect(Unit) {
        viewModel.remoteActions.collect { a ->
            when (a) {
                com.magstrem.core.model.RemoteAction.CHANNEL_UP -> viewModel.channelUp()
                com.magstrem.core.model.RemoteAction.CHANNEL_DOWN -> viewModel.channelDown()
                com.magstrem.core.model.RemoteAction.LAST_CHANNEL -> viewModel.previousChannel()
                com.magstrem.core.model.RemoteAction.PLAY_PAUSE -> viewModel.togglePause()
                com.magstrem.core.model.RemoteAction.INFO -> {
                    panel = Panel.NONE
                    // Info puts away a banner that stays; otherwise it shows or hides the controls.
                    if (bannerVisible && !hudVisible && viewModel.osdTimeoutMs.value == 0L) bannerVisible = false else hudVisible = !hudVisible
                }
                com.magstrem.core.model.RemoteAction.AUDIO_TRACK -> { hudVisible = true; panel = Panel.AUDIO }
                com.magstrem.core.model.RemoteAction.SUBTITLES -> { hudVisible = true; panel = Panel.SUBTITLES }
                com.magstrem.core.model.RemoteAction.LIVE_GAMES -> if (panel == Panel.GAMES) panel = Panel.NONE else {
                    if (sportsReady) viewModel.loadLiveGames()
                    sideTab = if (sportsReady) SideTab.LIVE else SideTab.RECENT
                    hudVisible = false
                    panel = Panel.GAMES
                }
                com.magstrem.core.model.RemoteAction.GUIDE -> openGuide()
                com.magstrem.core.model.RemoteAction.PICTURE_MODE -> viewModel.cyclePictureMode()
                com.magstrem.core.model.RemoteAction.RECORD -> viewModel.recordCurrent()
                com.magstrem.core.model.RemoteAction.FAVOURITE -> viewModel.toggleFavorite()
                com.magstrem.core.model.RemoteAction.MULTIVIEW -> ui.channel?.let { onMultiView(it.id) }
                com.magstrem.core.model.RemoteAction.FAN_VIEW -> viewModel.toggleFanView()
                com.magstrem.core.model.RemoteAction.TIMESHIFT -> viewModel.toggleTimeshift()
                else -> Unit
            }
        }
    }

    // Back peels one layer at a time: an overlay's own popup (versions, quick actions), typed digits, the open
    // panel, the controls; only on the clean picture does it leave the player. Handled on the key path so it
    // never races navigation's own back handling (see BackKey.kt).
    var lastInfoAt by remember { mutableLongStateOf(0L) }
    val backLayers = rememberBackLayers()
    // Voice commands (hold Info, or the remote's search / mic key). Several channels fitting "play …" are offered here.
    var voicePick by remember { mutableStateOf<List<com.magstrem.core.model.VoiceChannel>>(emptyList()) }
    val voice = com.magstrem.core.designsystem.rememberVoiceLauncher("Say a command, a channel or a search") { said ->
        when (val intent = com.magstrem.core.model.VoiceIntentResolver.resolve(said, viewModel.voiceChannels())) {
            is com.magstrem.core.model.VoiceIntent.PlayerAction ->
                if (intent.action == com.magstrem.core.model.PlayerActionType.STOP) onExit() else viewModel.voiceAction(intent.action)
            is com.magstrem.core.model.VoiceIntent.Navigate ->
                if (intent.destination == com.magstrem.core.model.VoiceDestination.GUIDE) openGuide() else onVoiceNavigate(intent.destination)
            is com.magstrem.core.model.VoiceIntent.Search -> onVoiceSearch(intent.query)
            is com.magstrem.core.model.VoiceIntent.TuneChannel ->
                if (intent.matches.size == 1) viewModel.tuneById(intent.matches.single().id) else voicePick = intent.matches
            com.magstrem.core.model.VoiceIntent.Unknown -> Unit // nothing heard: nothing happens
        }
    }

    fun onBack(): Boolean {
        when {
            voicePick.isNotEmpty() -> voicePick = emptyList()
            backLayers.dismissTop() -> Unit
            viewModel.cancelNumeric() -> Unit
            panel == Panel.SUBSYNC -> panel = Panel.SUBTITLES // back to the Subtitles panel it was opened from
            panel != Panel.NONE -> panel = Panel.NONE
            hudVisible -> hudVisible = false
            // Fan View: Back from the panel returns to the picture; Back on the picture closes Fan View. Never leaves the player.
            fanOpen && fanPanelFocused.value -> runCatching { rootFocus.requestFocus() }
            fanOpen -> viewModel.closeFanView()
            else -> { if (keepsPlayingOnExit()) viewModel.handBack(); onExit() }
        }
        return true
    }
    BackHandler { onBack() }

    // Hold Back on the clean picture: leave and stop the stream (the guide's window stays empty instead of carrying
    // the channel on). A press leaves as before, keeping the picture in the guide's window.
    val backHold = remember { com.magstrem.core.designsystem.BackHold() }
    fun cleanPicture() = voicePick.isEmpty() && !backLayers.hasOpen && ui.numericPending == null && panel == Panel.NONE && !hudVisible && !fanOpen
    // A score ticker shown over the channel steps aside while anything of the player's own is on the picture.
    val tickerOverlay = com.magstrem.core.designsystem.LocalPlayerOverlay.current
    val covering = !cleanPicture() || bannerVisible
    androidx.compose.runtime.SideEffect { tickerOverlay.covering = covering }
    androidx.compose.runtime.DisposableEffect(tickerOverlay) { onDispose { tickerOverlay.covering = false } }
    fun stopAndLeave() = onExit()

    CompositionLocalProvider(LocalBackLayers provides backLayers) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { e ->
                if (!com.magstrem.core.designsystem.isBackKey(e) || ui.lockedChannel != null) return@onPreviewKeyEvent false
                val n = e.nativeKeyEvent
                when (e.type) {
                    KeyEventType.KeyDown -> when {
                        // A repeat (or a second down without a release between) belongs to the press being held.
                        backHold.pressed -> { if (backHold.held(n.eventTime)) stopAndLeave(); true }
                        n.repeatCount == 0 && cleanPicture() -> { backHold.down(n.eventTime); true }
                        else -> false
                    }
                    KeyEventType.KeyUp -> if (!backHold.pressed) false else {
                        when (backHold.up(n.eventTime)) {
                            com.magstrem.core.designsystem.BackHold.Release.TAP -> onBack()
                            com.magstrem.core.designsystem.BackHold.Release.HOLD -> stopAndLeave()
                            com.magstrem.core.designsystem.BackHold.Release.NONE -> Unit
                        }
                        true
                    }
                    else -> false
                }
            }
            .onBackKey(::onBack)
            .onPreviewKeyEvent { event ->
                // The OK press that brings up the controls moves focus onto their first button; its key-up must not
                // then press that button too (it would open the guide).
                if (event.type == KeyEventType.KeyUp && swallowOkUp && isOk(event)) { swallowOkUp = false; return@onPreviewKeyEvent true }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // The PIN pad takes every key (its PIN is a sequence of remote presses).
                if (ui.lockedChannel != null) return@onPreviewKeyEvent false
                swallowOkUp = false
                lastInteraction = System.nanoTime()
                // Voice: Info held down (its first press still shows the controls), or a search / mic key.
                val code = event.key.nativeKeyCode
                if (voice != null && VoiceKeys.starts(code, event.nativeKeyEvent.repeatCount)) { voice(); return@onPreviewKeyEvent true }
                if (code == android.view.KeyEvent.KEYCODE_INFO && event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                // Fan View: from the picture, Right goes into the stats beside it and Down to the players under it.
                if (fanOpen && !hudVisible && panel == Panel.NONE && !fanPanelFocused.value) {
                    when (event.key) {
                        androidx.compose.ui.input.key.Key.DirectionRight -> { runCatching { fanSideFocus.requestFocus() }; return@onPreviewKeyEvent true }
                        androidx.compose.ui.input.key.Key.DirectionDown -> { runCatching { fanPlayersFocus.requestFocus() }; return@onPreviewKeyEvent true }
                        else -> Unit
                    }
                }
                // Right closes it, except on the tabs, where it moves to the next tab.
                if (panel == Panel.GAMES && event.key == androidx.compose.ui.input.key.Key.DirectionRight && !sideTabsFocused) { panel = Panel.NONE; return@onPreviewKeyEvent true }
                val action = PlayerKeyMap.map(event.key.nativeKeyCode, overlayOpen = hudVisible || panel != Panel.NONE || (fanOpen && fanPanelFocused.value), timeshift = viewModel.timeshiftActive, okPauses = okPauses, upDown = upDown, skip = skip)
                    ?: return@onPreviewKeyEvent false
                // In the channel list, CH± and Page keys page through the list instead of changing channel.
                if (panel == Panel.CHANNELS && (action == PlayerKeyAction.ChannelUp || action == PlayerKeyAction.ChannelDown)) return@onPreviewKeyEvent false
                when (action) {
                    is PlayerKeyAction.Digit -> return@onPreviewKeyEvent viewModel.onDigit(action.value)
                    PlayerKeyAction.ChannelUp -> viewModel.channelUp()
                    PlayerKeyAction.ChannelDown -> viewModel.channelDown()
                    PlayerKeyAction.TogglePause -> viewModel.togglePause()
                    PlayerKeyAction.OpenAudio -> { hudVisible = true; panel = Panel.AUDIO }
                    PlayerKeyAction.OpenGuide -> openGuide()
                    PlayerKeyAction.ShowHud -> {
                        // INFO twice in a row opens the stream statistics (the controls' own button does the same).
                        val isInfo = event.key.nativeKeyCode == android.view.KeyEvent.KEYCODE_INFO
                        val now = android.os.SystemClock.uptimeMillis()
                        if (isInfo && now - lastInfoAt < INFO_DOUBLE_PRESS_MS) panel = Panel.STATS
                        if (isInfo) lastInfoAt = now
                        hudVisible = true
                    }
                    PlayerKeyAction.OpenChannelList -> openChannelList()
                    // The OK that opens the list must not also press the channel the cursor lands on with its key-up.
                    // On a picture something else stopped, OK is the way on (the note on screen says so).
                    PlayerKeyAction.ConfirmOrOpenList -> if (!viewModel.confirmNumeric()) {
                        swallowOkUp = true
                        if (player.stoppedByOther) viewModel.togglePause() else openChannelList()
                    }
                    // Pause or play at once, without waking the controls (the viewer's choice for OK).
                    PlayerKeyAction.ConfirmOrTogglePause -> if (!viewModel.confirmNumeric()) { swallowOkUp = true; viewModel.togglePause() }
                    is PlayerKeyAction.Seek -> { viewModel.seekBy(action.deltaMs); hudVisible = true }
                    PlayerKeyAction.ToggleFanView -> viewModel.toggleFanView()
                }
                true
            }
            .focusRequester(rootFocus)
            .onFocusChanged { videoFocused.value = it.isFocused }
            .focusable(),
    ) {
        // Fan View narrows the picture once (16:9 in the top-left corner, letterboxed by the player, never stretched);
        // it is the same surface, so the decoder keeps running.
        val videoModifier = if (fanOpen && fanGame != null) Modifier.align(Alignment.TopStart).fillMaxWidth(fanSplit).aspectRatio(16f / 9f) else Modifier.fillMaxSize()
        (controller ?: handedBack)?.let { com.magstrem.core.player.StageVideo(it.player, videoModifier, ui.subtitleStyle, pictureMode = ui.pictureMode) }
        if (fanOpen) fanGame?.let { g ->
            FanViewPanels(g.id, fanSplit, fanSideFocus, fanPlayersFocus, rootFocus, onPanelFocus = { fanPanelFocused.value = it })
            FanVideoRing(videoFocused, Modifier.align(Alignment.TopStart).fillMaxWidth(fanSplit).aspectRatio(16f / 9f))
        }
        com.magstrem.core.player.DisplayModeEffect(player.video?.frameRate, ui.afr)
        com.magstrem.core.player.PipEligibleEffect(player.phase == PlaybackPhase.PLAYING || player.phase == PlaybackPhase.BUFFERING)
        // In a picture-in-picture window only the picture shows (no HUD, banners or score; the remote cannot reach it).
        if (com.magstrem.core.player.inPictureInPicture()) return@Box
        controller?.let { com.magstrem.core.player.CaptionOverlay(it, viewModel.captionDelayMs, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)) }

        when (player.phase) {
            PlaybackPhase.LOADING, PlaybackPhase.BUFFERING, PlaybackPhase.RECOVERING ->
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingSpinner()
                    // What the player is doing about a failing stream, step by step; never a silent black screen.
                    val note = player.recoveryNote ?: "Reconnecting (attempt ${player.retryAttempt})…".takeIf { player.phase == PlaybackPhase.RECOVERING }
                    if (note != null) Text(note, Modifier.padding(top = 12.dp), color = MagColors.TextSecondary)
                }
            else -> Unit
        }

        if (voicePick.isNotEmpty()) {
            val firstPick = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(voicePick) { firstPick.requestWhenReady() }
            GlassPanel(Modifier.align(Alignment.Center).width(520.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Which channel?", style = MaterialTheme.typography.headlineSmall)
                    voicePick.forEachIndexed { i, c ->
                        com.magstrem.core.designsystem.MagButton(c.name, { voicePick = emptyList(); viewModel.tuneById(c.id) },
                            modifier = if (i == 0) Modifier.focusRequester(firstPick) else Modifier)
                    }
                }
            }
        }

        // A picture that stands still always says why: a pause the viewer did not ask for would look like a frozen app.
        if (player.stoppedByOther && !hudVisible && panel == Panel.NONE) {
            GlassPanel(Modifier.align(Alignment.Center).width(480.dp).testTag("player-paused-note")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paused", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (player.pausedBy == com.magstrem.core.player.PauseCause.HEADPHONES) "The headphones disconnected." else "Another app took over the sound.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                    Text("Press OK to go on.", style = MaterialTheme.typography.bodyLarge, color = MagColors.Text)
                }
            }
        }

        val error = ui.message ?: player.error
        if (error != null && player.phase != PlaybackPhase.PLAYING) {
            GlassPanel(Modifier.align(Alignment.Center).width(560.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Can't play this channel", style = MaterialTheme.typography.headlineSmall)
                    Text(error, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                    // A live channel is opened again by itself, less often the longer it is away (core/player AutoReconnect).
                    player.reconnectInSec?.takeIf { ui.message == null }?.let { s ->
                        Text("Trying again in ${com.magstrem.core.player.AutoReconnect.waitLabel(s)}…", Modifier.testTag("player-reconnect-countdown"), style = MaterialTheme.typography.bodyLarge, color = MagColors.Text)
                    }
                    Text("Right shows the controls (Retry). Up/Down changes channel, OK opens the channel list.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                }
            }
        }

        NumericOverlay(ui.numericPending, ui.numericNotFound, Modifier.align(Alignment.TopEnd).padding(40.dp))

        // Recording from this stream: a small REC mark stays up at the top right, under the HUD's LIVE badge and
        // above the stats card, so it never covers the channel header or the score.
        recording?.let { rec -> RecIndicator(rec, Modifier.align(Alignment.TopEnd).padding(top = 104.dp, end = 48.dp)) }

        ui.lockedChannel?.let { locked ->
            com.magstrem.core.designsystem.BackLayer(onBack = viewModel::cancelLockPin)
            com.magstrem.core.designsystem.PinPad(
                title = "${locked.name} is locked",
                message = "Enter the main profile's PIN. Locked channels stay open until MagStrem is restarted.",
                onSubmit = { pin -> viewModel.submitLockPin(pin) }, onCancel = viewModel::cancelLockPin,
                modifier = Modifier.align(Alignment.Center), error = ui.lockError,
            )
        }

        // The score is not on screen all the time. It comes up with the controls, for a few seconds when the
        // score changes, or while the viewer has pinned it. Non-focusable: never steals the remote.
        val scoreLine = scoreboard?.fixture?.scoreLine
        var scoreFlash by remember { mutableStateOf(false) }
        var lastScore by remember(scoreboard?.fixture?.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(scoreLine) {
            val before = lastScore
            lastScore = scoreLine
            if (before != null && scoreLine != null && before != scoreLine) { scoreFlash = true; kotlinx.coroutines.delay(8_000); scoreFlash = false }
        }
        val scoreShown = scoreboard != null && !ui.hideScores && !fanOpen && panel == Panel.NONE && (hudVisible || bannerVisible || scoresVisible || scoreFlash)
        // The score sits under the title bar when that is up, measured, so it never covers the channel details
        // however many lines they take.
        val topBarShown = !osdAtBottom && (hudVisible || bannerVisible) && panel != Panel.GAMES && panel != Panel.CHANNELS
        var topBarPx by remember { mutableStateOf(0) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val belowTopBar = if (topBarShown && topBarPx > 0) with(density) { topBarPx.toDp() } - 30.dp else if (topBarShown) 120.dp else 24.dp
        // Where the score bug and the live stats card are, so notices are laid out beside them, never over them.
        var scoreBox by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        var statsBox by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        AnimatedVisibility(
            scoreShown, modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn(MagMotion.quick()) + androidx.compose.animation.slideInVertically(MagMotion.spring()) { -it / 2 },
            exit = fadeOut(MagMotion.quick()),
        ) {
            scoreboard?.let { d -> ScoreBug(d, Modifier.padding(start = 30.dp, top = belowTopBar).onGloballyPositioned { scoreBox = it.boundsInRoot() }) }
        }
        // The live stats card, top right, only when it fits above the controls' glass sheet (never over it).
        val screenDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
        val statsFit = hudPx == 0 || screenDp - with(density) { hudPx.toDp() } - belowTopBar >= STATS_CARD_ROOM
        val statsShown = scoreboard != null && hudVisible && statsFit && panel == Panel.NONE && !ui.hideScores && !fanOpen
        if (statsShown) scoreboard?.let { d -> LiveStatsCard(d, Modifier.align(Alignment.TopEnd).padding(end = 30.dp, top = belowTopBar).onGloballyPositioned { statsBox = it.boundsInRoot() }) }
        // The channel and programme details sit at the top, or just above the controls at the bottom.
        val clock by produceState(initialValue = clockText()) { while (true) { kotlinx.coroutines.delay(1_000); value = clockText() } }
        val quickInfo = OsdLook.quickInfo(appearance.osdInfo, player.video, player.audioSummary, player.bandwidthKbps, (ui.channel?.catchupDays ?: 0) > 0, clock)
        AnimatedVisibility(visible = topBarShown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            TopBar(ui, player, scoreboard?.fixture, Modifier.onSizeChanged { topBarPx = it.height }, shade = osdShade, quickInfo = quickInfo)
        }

        AnimatedVisibility(
            visible = (hudVisible || bannerVisible) && panel != Panel.GAMES && panel != Panel.CHANNELS,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { hudPx = it.height },
        ) {
            Hud(
                shade = osdShade,
                ui = ui,
                player = player,
                interactive = hudVisible,
                hudFocus = hudFocus,
                onAudio = { panel = Panel.AUDIO },
                onSubtitles = { panel = Panel.SUBTITLES },
                onVersions = { panel = Panel.VERSIONS },
                onSources = { panel = Panel.SOURCES },
                onStats = { panel = Panel.STATS },
                onGuide = onOpenGuide,
                onGames = if (sportsReady) ({ viewModel.loadLiveGames(); panel = Panel.GAMES }) else null,
                onFanView = if (fanGame != null && !ui.hideScores) ({ hudVisible = false; viewModel.toggleFanView() }) else null,
                fanViewOpen = fanOpen,
                onScores = if (scoreboard != null && !ui.hideScores) viewModel::toggleScores else null,
                scoresVisible = scoresVisible,
                timeshift = timeshiftState,
                behindLiveMs = viewModel::behindLiveMs,
                onGoLive = viewModel::goLive,
                onSeek = viewModel::seekBy,
                onTogglePause = { viewModel.togglePause() },
                timeshiftActive = viewModel.timeshiftActive,
                onFavorite = viewModel::toggleFavorite,
                onRecord = viewModel::recordCurrent,
                recordingNow = recording != null,
                onTimeshift = if (viewModel.timeshiftOffered) viewModel::toggleTimeshift else null,
                timeshiftOn = timeshiftOn,
                // The programme on now, from its start, out of the channel's archive.
                onStartOver = viewModel.startOverKey()?.let { key -> { onPlayCatchup(key) } },
                onMultiView = { ui.channel?.let { onMultiView(it.id) } },
                captionsOn = captionsOn,
                onBoost = viewModel::cycleBoost,
                onPicture = viewModel::cyclePictureMode,
                onSync = { panel = Panel.SYNC },
                onRetry = viewModel::retry,
                // Goal marks on the timeline would give the score away in spoiler-free mode.
                events = if (ui.hideScores) emptyList() else scoreboard?.events.orEmpty(),
                recent = recentChannels, recentNow = recentNow, onRecent = { id -> viewModel.watchChannel(id) },
                onForgetRecent = viewModel::forgetRecent,
                header = if (osdAtBottom) ({ ChannelHeader(ui, player, scoreboard?.fixture, quickInfo) }) else null,
            )
        }

        // ---- Zone 1: play/pause in the middle, the long skips either side (Left / Right on it) ----
        // Fades out after 3 s without a key while playing (it keeps focus: OK still pauses at once); any key brings it
        // back. Shown and hidden by alpha and a small slide in the graphics layer (150 ms), never by recomposing the video.
        var centerShown by remember { mutableStateOf(true) }
        LaunchedEffect(hudVisible, lastInteraction, player.phase) {
            centerShown = true
            if (hudVisible && player.phase == PlaybackPhase.PLAYING) { kotlinx.coroutines.delay(3_000); centerShown = false }
        }
        val centerAlpha = androidx.compose.animation.core.animateFloatAsState(
            if (hudVisible && centerShown && panel == Panel.NONE) 1f else 0f, androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.EaseOut), label = "center",
        )
        if (hudVisible && panel == Panel.NONE) {
            CenterControls(
                paused = player.phase == PlaybackPhase.PAUSED,
                canSkip = timeshiftState is com.magstrem.core.data.recording.TimeshiftState.Buffering,
                focus = centerFocus, below = hudFocus,
                onSkip = viewModel::seekBy, onTogglePause = { viewModel.togglePause() },
                modifier = Modifier.align(Alignment.Center)
                    // Centred, but never over the controls at the bottom: when they are tall (the recent channels
                    // row), the play/pause rises to sit above them. Read while laying out, so it never recomposes.
                    .layout { m, c ->
                        val p = m.measure(c)
                        val bottom = c.maxHeight / 2 + p.height / 2
                        val limit = c.maxHeight - hudPx - 20.dp.roundToPx()
                        val lift = if (c.hasBoundedHeight && hudPx > 0) minOf(0, limit - bottom) else 0
                        layout(p.width, p.height) { p.place(0, lift) }
                    }
                    .graphicsLayer {
                        alpha = centerAlpha.value
                        translationY = (1f - centerAlpha.value) * 12.dp.toPx()
                    },
            )
        }

        notice?.let { msg -> LaunchedEffect(msg) { kotlinx.coroutines.delay(6_000); viewModel.clearNotice() } }

        AnimatedVisibility(
            visible = panel == Panel.GAMES,
            enter = slideInHorizontally(MagMotion.spring()) { -it } + fadeIn(MagMotion.quick()),
            exit = slideOutHorizontally(MagMotion.spring()) { -it } + fadeOut(MagMotion.quick()),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            SidePanel(
                tab = sideTab,
                tabs = listOfNotNull(SideTab.LIVE.takeIf { sportsReady }, SideTab.RECENT, SideTab.GAME.takeIf { thisGame != null }),
                onTab = { sideTab = it },
                onTabsFocused = { sideTabsFocused = it },
                games = liveGames, recent = recentChannels, thisGame = thisGame,
                playingId = ui.channel?.id, focus = panelFocus, hideScores = ui.hideScores,
            ) { id, game -> viewModel.watchChannel(id, game); panel = Panel.NONE }
        }
        AnimatedVisibility(
            visible = panel == Panel.CHANNELS,
            enter = slideInHorizontally(MagMotion.spring()) { -it / 3 } + fadeIn(MagMotion.quick()),
            exit = slideOutHorizontally(MagMotion.spring()) { -it / 3 } + fadeOut(MagMotion.quick()),
            modifier = Modifier.fillMaxSize(),
        ) {
            ChannelOverlay(
                groups = groupRows, page = browsePage, now = browseNow, games = liveBoard.byChannel, focusNow = listFocusNow,
                playingId = ui.channel?.id, playingGroup = viewModel.playingGroup(), openToken = listToken,
                multiViewSlots = multiViewSlots,
                landing = viewModel::landingChannel,
                onHighlightGroup = viewModel::highlightGroup,
                onCommitGroup = viewModel::commitGroup,
                onChannelFocused = viewModel::rememberChannel,
                onOk = { entry -> if (viewModel.okOnEntry(entry, listPrefs.first)) panel = Panel.NONE },
                onVersion = { v -> if (viewModel.okOnChannel(v.id, listPrefs.first)) panel = Panel.NONE },
                onMultiView = { ids -> panel = Panel.NONE; onMultiViewMany(ids) },
                onAction = { action, ch ->
                    when (action) {
                        QuickAction.FAVOURITE, QuickAction.UNFAVOURITE -> viewModel.toggleFavourite(ch)
                        QuickAction.RECORD -> viewModel.recordChannel(ch)
                        QuickAction.MULTIVIEW -> onMultiView(ch.id)
                        QuickAction.HIDE -> viewModel.hideChannel(ch)
                    }
                },
                onLeftFromGroups = {
                    when (listPrefs.second) {
                        com.magstrem.core.model.GroupsLeft.GUIDE -> { panel = Panel.NONE; onOpenGuide() }
                        com.magstrem.core.model.GroupsLeft.CLOSE -> panel = Panel.NONE
                    }
                },
            )
        }
        AnimatedVisibility(
            visible = panel != Panel.NONE && panel != Panel.GAMES && panel != Panel.CHANNELS,
            enter = slideInHorizontally(MagMotion.spring()) { it } + fadeIn(MagMotion.quick()),
            exit = slideOutHorizontally(MagMotion.spring()) { it } + fadeOut(MagMotion.quick()),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            when (panel) {
                Panel.AUDIO, Panel.SUBTITLES -> TrackPanel(
                    title = if (panel == Panel.AUDIO) "Audio" else "Subtitles",
                    options = if (panel == Panel.AUDIO) player.audioTracks else player.textTracks,
                    allowOff = panel == Panel.SUBTITLES,
                    offSelected = !player.subtitlesEnabled,
                    focus = panelFocus,
                    onSelect = { option ->
                        if (panel == Panel.AUDIO) option?.let(viewModel::selectAudio) else viewModel.selectSubtitle(option)
                        panel = Panel.NONE
                    },
                    extras = if (panel != Panel.SUBTITLES) null else ({
                        item { Text("More", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
                        if (player.textTracks.isNotEmpty()) item {
                            ListItem(
                                selected = false, onClick = { panel = Panel.SUBSYNC }, headlineContent = { Text("Subtitle timing") },
                                supportingContent = { Text(if (player.subtitleOffsetMs == 0L) "In time. Move them earlier or later" else "Moved ${"%+.1f".format(player.subtitleOffsetMs / 1000.0)} s") },
                            )
                        }
                        item {
                            ListItem(
                                selected = captionsOn, onClick = { viewModel.toggleCaptions(); panel = Panel.NONE }, headlineContent = { Text(if (captionsOn) "AI captions on" else "AI captions") },
                                supportingContent = { Text(if (captionsOn) "OK turns them off" else "Captions made from the sound (Settings → Subtitles)") },
                            )
                        }
                    }),
                )
                Panel.VERSIONS -> VersionsPanel(ui, panelFocus, onPin = viewModel::togglePin) { v -> viewModel.selectVariant(v); panel = Panel.NONE }
                Panel.SOURCES -> SourcesPanel(ui, panelFocus) { ch -> viewModel.selectVariant(ch); panel = Panel.NONE }
                Panel.STATS -> StatsPanel(
                    player, viewModel::bufferedMs, panelFocus, onCycleVideoDecoder = viewModel::cycleVideoDecoder, onCycleAudioDecoder = viewModel::cycleAudioDecoder,
                    liveOffsetMs = viewModel::liveOffsetMs, facts = viewModel::streamFacts, lowLatency = viewModel::isLowLatency, onToggleLowLatency = viewModel::toggleLowLatency,
                    externalIntent = viewModel::externalPlayerIntent,
                )
                Panel.SYNC -> com.magstrem.core.designsystem.AudioSyncPanel(player.audioDelayMs, player.audioSummary, panelFocus, viewModel::adjustAudioDelay)
                Panel.SUBSYNC -> SubtitleSyncPanel(player.subtitleOffsetMs, panelFocus, viewModel::adjustSubtitleOffset)
                Panel.NONE, Panel.GAMES, Panel.CHANNELS -> Unit
            }
        }

        // Notices in the free strip at the top, beside the score bug and the live stats card, never over them. A tip
        // (Fan View on offer) waits while a side panel is open; a warning (a backup source took over) always shows.
        val tip = notice?.takeIf { panel == Panel.NONE }
        if (tip != null || ui.notice != null) {
            NoticeLane(
                top = maxOf(32.dp, belowTopBar),
                score = scoreBox.takeIf { scoreShown },
                stats = statsBox.takeIf { statsShown },
            ) {
                ui.notice?.let { warning ->
                    GlassPanel(Modifier.widthIn(max = 560.dp).testTag("player-notice"), padding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                        Text(warning, style = MaterialTheme.typography.bodyLarge, color = MagColors.Warning)
                    }
                }
                tip?.let { GlassPanel(Modifier.widthIn(max = 720.dp).testTag("player-notice")) { Text(it, style = MaterialTheme.typography.bodyLarge) } }
            }
        }
    }
    }
}

/**
 * Fades the last [width] of the content out to the right while [active] (read when drawing, so a scrolling row never
 * recomposes for it).
 */
private fun Modifier.fadeTrailingEdge(width: androidx.compose.ui.unit.Dp = 72.dp, active: () -> Boolean): Modifier =
    graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if (!active()) return@drawWithContent
            val w = width.toPx().coerceAtMost(size.width / 3)
            drawRect(
                Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - w, endX = size.width),
                topLeft = androidx.compose.ui.geometry.Offset(size.width - w, 0f),
                size = androidx.compose.ui.geometry.Size(w, size.height),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }

/**
 * Notices across the top of the picture, centred and stacked in the strip [NoticeLanes] leaves free beside the
 * score bug and the live stats card.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.NoticeLane(
    top: androidx.compose.ui.unit.Dp,
    score: androidx.compose.ui.geometry.Rect?,
    stats: androidx.compose.ui.geometry.Rect?,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    BoxWithConstraints(Modifier.align(Alignment.TopStart).fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        // The boxes are measured in the root's pixels; the lane works in this box's dp.
        fun box(r: androidx.compose.ui.geometry.Rect?) = r?.let {
            with(density) { NoticeLanes.Box((it.left - origin.x).toDp().value, (it.right - origin.x).toDp().value, (it.bottom - origin.y).toDp().value) }
        }
        val lane = NoticeLanes.place(maxWidth.value, top.value, box(score), box(stats))
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth().padding(start = lane.start.dp, end = lane.end.dp, top = lane.top.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/** Score bug: team codes and score, with the clock in an amber block. Only what the provider publishes. */
@Composable
private fun ScoreBug(d: com.magstrem.core.model.FixtureDetail, modifier: Modifier) {
    val f = d.fixture
    Column(modifier) {
        Row(Modifier.testTag("score-bug").clip(RoundedCornerShape(3.dp)).background(MagColors.panel(0.93f)).border(1.dp, MagColors.overlay(0.13f), RoundedCornerShape(3.dp)), verticalAlignment = Alignment.CenterVertically) {
            // Crests either side of "HOME 17 – 14 AWAY": the logo when there is one, else the team's monogram in its colour.
            com.magstrem.core.designsystem.TeamCrest(f.home.abbr(), f.home.badgeUrl, Modifier.padding(start = 8.dp), size = 26.dp, teamColor = f.home.color)
            Text(f.scoreBug(), style = MagType.Score.copy(fontSize = 18.sp), color = MagColors.Text, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
            com.magstrem.core.designsystem.TeamCrest(f.away.abbr(), f.away.badgeUrl, Modifier.padding(end = 8.dp), size = 26.dp, teamColor = f.away.color)
            Box(Modifier.background(MagColors.Sky).padding(horizontal = 11.dp, vertical = 9.dp)) {
                Text(f.statusText(), style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = MagColors.OnSky)
            }
        }
        val situation = listOfNotNull(d.ballPossession?.let { "● $it" }, d.downAndDistance).metaLine()
        if (situation.isNotEmpty()) Text(situation, style = MaterialTheme.typography.bodyMedium, color = MagColors.Text,
            modifier = Modifier.padding(top = 5.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.panel(0.8f)).padding(horizontal = 9.dp, vertical = 3.dp))
    }
}

/** Live statistics for the sport (only those the provider publishes) and the latest key events. */
@Composable
private fun LiveStatsCard(d: com.magstrem.core.model.FixtureDetail, modifier: Modifier) {
    val f = d.fixture
    val wanted = when (f.sport) {
        com.magstrem.core.model.Sport.SOCCER -> listOf("Shots", "On Goal", "Corner Kicks", "Fouls")
        com.magstrem.core.model.Sport.BASKETBALL -> listOf("Field Goal %", "Three Point %", "Rebounds", "Turnovers")
        com.magstrem.core.model.Sport.AMERICAN_FOOTBALL -> listOf("Total Yards", "Turnovers", "3rd down efficiency", "Possession")
        com.magstrem.core.model.Sport.ICE_HOCKEY -> listOf("Shots", "Power Play Goals", "Faceoff Win Percent", "Hits")
        else -> emptyList()
    }
    val stats = wanted.mapNotNull { w -> d.stats.firstOrNull { it.name.equals(w, true) } }.ifEmpty { d.stats.take(3) }.take(if (d.possessionHome != null) 3 else 4)
    if (stats.isEmpty() && d.possessionHome == null && d.events.isEmpty()) return
    GlassPanel(modifier.width(220.dp)) {
        Column {
            Tag("Live match stats")
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) { Tag(f.home.abbr(), color = MagColors.Amber); Spacer(Modifier.weight(1f)); Tag(f.away.abbr(), color = MagColors.Blue) }
            d.possessionHome?.let { StatComparison("Possession", "$it%", "${100 - it}%", homeShare = it / 100f) }
            stats.forEach { StatComparison(it.name, it.home, it.away) }
            val latest = d.events.filter { it.kind != com.magstrem.core.model.EventKind.PERIOD && it.kind != com.magstrem.core.model.EventKind.PLAY }.takeLast(2).reversed()
            if (latest.isNotEmpty()) {
                Tag("Latest", Modifier.padding(top = 8.dp))
                latest.forEach { e -> Text("${e.clock}  ${e.player ?: e.text}", style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp)) }
            }
        }
    }
}

/**
 * Title bar over the picture: the channel, and beside it what is on (from the guide, or the game the sports
 * data places on this channel when it has no guide), then times, LIVE and the stream quality.
 */
@Composable
private fun TopBar(
    ui: LiveUiState, player: PlayerState, game: com.magstrem.core.model.Fixture?, modifier: Modifier = Modifier,
    shade: Float = 0.87f, quickInfo: List<String> = emptyList(),
) {
    if (ui.channel == null) return
    // The channel details on a shade falling from the top of the picture (Channel details: Top). With Bottom they sit
    // with the controls instead (see [ChannelHeader]).
    Box(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to MagColors.scrim(minOf(1f, shade * 1.05f)), 0.7f to MagColors.scrim(shade * 0.5f), 1f to Color.Transparent))
            .padding(start = 40.dp, end = 40.dp, top = 24.dp, bottom = 24.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp)) {
            ChannelHeader(ui, player, game, quickInfo)
        }
    }
}

/** Height the live stats card needs to sit above the controls' sheet. */
private val STATS_CARD_ROOM = 230.dp

/**
 * The channel and what is on: logo tile, the programme title, LIVE with the channel and its times, the description,
 * stream and quick info, and the status chips on the right. Inside the player's glass panel.
 */
@Composable
private fun ChannelHeader(ui: LiveUiState, player: PlayerState, game: com.magstrem.core.model.Fixture?, quickInfo: List<String>) {
    val channel = ui.channel ?: return
    val now = ui.nowNext.now
    val show = now?.title ?: game?.let { "${it.league.name}\u2003${it.shortTitle()}" }
    val fmt = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(5.dp)).background(MagColors.panel(0.6f)), contentAlignment = Alignment.Center) {
            ChannelLogo(channel.logoUrl, channel.name, size = 42.dp)
        }
        Column(Modifier.weight(1f)) {
            // The programme leads in the display face; under it one line: LIVE (or Paused), the channel, its number,
            // the times and what is left. The description takes one line; the rest sits in the chips on the right.
            Text(show ?: channel.name, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = com.magstrem.core.designsystem.MagFonts.Display, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (player.phase == PlaybackPhase.PAUSED) StatusPill("Paused") else PlayerLiveBadge()
                Text(channel.name, style = MaterialTheme.typography.titleMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("Ch ${channel.number}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextOnArt, maxLines = 1)
                val detail = listOfNotNull(
                    now?.let { "${fmt.format(java.util.Date(it.startMillis))} – ${fmt.format(java.util.Date(it.stopMillis))}" },
                    now?.let { p -> ((p.stopMillis - System.currentTimeMillis()) / 60_000).takeIf { it > 0 }?.let { "$it min left" } },
                    now?.subTitle ?: now?.episodeNumber,
                )
                if (detail.isNotEmpty()) Text(detail.metaLine(), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            now?.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp).widthIn(max = 900.dp))
            }
            if (ui.showStreamInfo) com.magstrem.core.designsystem.StreamBadges(
                player.video?.badges.orEmpty(), player.audioSummary, player.audioOutput, Modifier.padding(top = 8.dp), large = true,
                audio = com.magstrem.core.player.AudioBadges.of(player.audioTracks),
            )
        }
        // Chips on the right: the picture's class, favourite, tune time and the quick info the viewer chose.
        androidx.compose.foundation.layout.FlowRow(
            Modifier.widthIn(max = 380.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OsdLook.streamBadges(player.video).forEach { StatusPill(it) }
            if (channel.isFavorite) StatusPill("★ Favourite")
            player.lastStartupMs?.let { StatusPill("Tuned in ${it} ms") }
            quickInfo.forEach { StatusPill(it) }
        }
    }
}

/** Subtitle timing in the live player: ±0.5 s steps, applied at once (the renderer moves the cues; no rebuffer). */
@Composable
private fun SubtitleSyncPanel(offsetMs: Long, focus: FocusRequester, onAdjust: (Long) -> Unit) {
    GlassPanel(Modifier.width(460.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Subtitle sync", style = MaterialTheme.typography.titleLarge)
            Text(
                if (offsetMs == 0L) "On time" else "${"%+.1f".format(offsetMs / 1000.0)} s (${if (offsetMs > 0) "later" else "earlier"})",
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MagButton("Earlier −0.5 s", { onAdjust(-500) }, Modifier.focusRequester(focus))
                MagButton("Later +0.5 s", { onAdjust(500) })
                MagButton("Reset", { onAdjust(0) }, enabled = offsetMs != 0L)
            }
            Text("Captions that run ahead of the speech go later; ones that lag go earlier.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        }
    }
}

/** REC and the time recorded so far, while this stream is being recorded (the header names the programme). */
@Composable
private fun RecIndicator(rec: LiveTapRecorder.Active, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rec.id) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
    val elapsed = ((now - rec.startedAt) / 1_000).coerceAtLeast(0)
    val clock = if (elapsed >= 3_600) "%d:%02d:%02d".format(elapsed / 3_600, elapsed / 60 % 60, elapsed % 60) else "%d:%02d".format(elapsed / 60, elapsed % 60)
    Row(
        modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.scrim(0.78f)).padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Recording ${rec.title}, $clock" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MagColors.Live))
        Text("REC", style = MagType.Tag.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = Color.White)
        Text(clock, style = MagType.Tag.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = Color.White)
    }
}

/** LIVE with a steady dot (it used to pulse forever; motion here would only pull the eye off the picture). */
@Composable
private fun PlayerLiveBadge() {
    Row(
        Modifier.clip(RoundedCornerShape(3.dp)).background(MagColors.Live).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White))
        Text("Live", style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Color.White)
    }
}

/**
 * Games on now, grouped by competition, each with the viewer's channel for it: OK switches to that channel
 * without leaving the player. The game being watched is marked. Right or Back close the list.
 */
private fun isOk(e: androidx.compose.ui.input.key.KeyEvent) = e.key.nativeKeyCode.let {
    it == android.view.KeyEvent.KEYCODE_DPAD_CENTER || it == android.view.KeyEvent.KEYCODE_ENTER || it == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
}


private enum class SideTab(val label: String) { LIVE("Live now"), RECENT("Recent"), GAME("This game") }

/**
 * Left in the full-screen player: switch channel without leaving the picture. Tabs on top (Right walks
 * them), the list below (OK switches, Right closes). Live now: games on at the moment and the viewer's
 * channel for each; Recent: channels watched lately; This game: the viewer's other channels showing the game
 * on screen (another commentary, another feed, HD).
 */
@Composable
private fun SidePanel(
    tab: SideTab,
    tabs: List<SideTab>,
    onTab: (SideTab) -> Unit,
    onTabsFocused: (Boolean) -> Unit,
    games: List<LiveGame>?,
    recent: List<com.magstrem.core.model.Channel>,
    thisGame: ThisGame?,
    playingId: Long?,
    focus: FocusRequester,
    hideScores: Boolean,
    /** The channel, and the game it was picked for (null from Recent). */
    onWatch: (Long, com.magstrem.core.model.Fixture?) -> Unit,
) {
    val shown = if (tab in tabs) tab else tabs.first()
    // Walking the tabs shows each list without pulling focus down into it; until the viewer presses a key,
    // a list that finishes loading still takes focus.
    var onTabs by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    val takeFocus = !onTabs || !touched
    // With nothing to pick in the list (still loading, or no game on the viewer's channels) the tab holds focus.
    val listFocusable = when (shown) {
        SideTab.LIVE -> games?.any { it.channel != null } == true
        SideTab.RECENT -> recent.isNotEmpty()
        SideTab.GAME -> thisGame?.others?.isNotEmpty() == true
    }
    Column(
        Modifier.onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) touched = true; false }
            .fillMaxHeight().width(460.dp)
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(0f to MagColors.panel(0.97f), 1f to MagColors.panel(0.9f)))
            .padding(top = 22.dp, start = 22.dp, end = 18.dp),
    ) {
        com.magstrem.core.designsystem.TvButtonRow(
            Modifier.onFocusChanged { onTabs = it.hasFocus; onTabsFocused(it.hasFocus) }, atScreenEdge = false,
        ) {
            tabs.forEach { t ->
                com.magstrem.core.designsystem.MagChip(
                    t.label, selected = t == shown, onClick = { onTab(t) },
                    modifier = Modifier.onFocusChanged { if (it.isFocused) onTab(t) }.then(if (t == shown && !listFocusable) Modifier.focusRequester(focus) else Modifier),
                )
            }
        }
        Text(
            "OK switches channel. Right closes",
            style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, modifier = Modifier.padding(top = 10.dp, bottom = 10.dp),
        )
        when (shown) {
            SideTab.LIVE -> LiveGamesList(games, playingId, focus.takeIf { listFocusable }, hideScores, takeFocus, onWatch)
            SideTab.RECENT -> ChannelList(
                recent.map { Triple(it.id, it.name, "Ch ${it.number}" + (it.categoryName?.let { c -> "\u2003$c" } ?: "")) to it.logoUrl },
                empty = "Channels you watch appear here.", focus = focus.takeIf { listFocusable }, takeFocus = takeFocus, onWatch = { onWatch(it, null) },
            )
            SideTab.GAME -> {
                thisGame?.let { g -> Tag("Also showing ${g.fixture.shortTitle()}", Modifier.padding(bottom = 6.dp, start = 4.dp)) }
                ChannelList(
                    thisGame?.others.orEmpty().map { Triple(it.channelId, it.channelName, it.reason) to it.logoUrl },
                    empty = "None of your other channels shows this game.", focus = focus.takeIf { listFocusable }, takeFocus = takeFocus, onWatch = { onWatch(it, thisGame?.fixture) },
                )
            }
        }
    }
}

/** Channels as rows: logo, name, one line of detail; the first takes focus when the panel opens. */
@Composable
private fun ChannelList(rows: List<Pair<Triple<Long, String, String>, String?>>, empty: String, focus: FocusRequester?, takeFocus: Boolean, onWatch: (Long) -> Unit) {
    LaunchedEffect(focus != null) { if (takeFocus) focus?.requestWhenReady() }
    if (rows.isEmpty()) { Text(empty, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary); return }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        rows.forEachIndexed { i, (r, logo) ->
            val (id, name, detail) = r
            item(key = "c$id") {
                MagFocusSurface(
                    onClick = { onWatch(id) }, shape = RoundedCornerShape(3.dp), border = null, focusedScale = 1.02f, container = MagColors.overlay(0.06f),
                    modifier = Modifier.fillMaxWidth().then(if (i == 0 && focus != null) Modifier.focusRequester(focus) else Modifier),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChannelLogo(logo, name, size = 26.dp)
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveGamesList(games: List<LiveGame>?, playingId: Long?, focus: FocusRequester?, hideScores: Boolean, takeFocus: Boolean, onWatch: (Long, com.magstrem.core.model.Fixture?) -> Unit) {
    LaunchedEffect(focus != null) { if (takeFocus) focus?.requestWhenReady() }
    Column {
        when {
            games == null -> LoadingSpinner(Modifier.padding(top = 40.dp).align(Alignment.CenterHorizontally))
            games.isEmpty() -> Text("No games are on right now.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
            else -> {
                val first = games.indexOfFirst { it.channel?.channelId == playingId }.takeIf { it >= 0 } ?: games.indexOfFirst { it.channel != null }.coerceAtLeast(0)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
                    games.forEachIndexed { i, g ->
                        // Games on the viewer's channels by competition, then the rest under one heading.
                        val heading = if (g.channel == null) "Not on your channels" else g.fixture.league.name
                        val previous = games.getOrNull(i - 1)?.let { p -> if (p.channel == null) "Not on your channels" else p.fixture.league.name }
                        if (heading != previous) item(key = "h${g.fixture.id}") {
                            Tag(heading, Modifier.padding(top = if (i == 0) 0.dp else 10.dp, bottom = 4.dp, start = 4.dp))
                        }
                        item(key = g.fixture.id) {
                            val ch = g.channel
                            val playing = ch != null && ch.channelId == playingId
                            MagFocusSurface(
                                onClick = { ch?.let { onWatch(it.channelId, g.fixture) } }, enabled = ch != null,
                                shape = RoundedCornerShape(3.dp), border = null, focusedScale = 1.02f,
                                container = if (playing) MagColors.Sky.copy(alpha = 0.14f) else MagColors.overlay(0.06f),
                                modifier = Modifier.fillMaxWidth().then(if (i == first && focus != null) Modifier.focusRequester(focus) else Modifier),
                            ) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(g.fixture.shortTitle(), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            listOfNotNull("Playing".takeIf { playing }, ch?.channelName ?: g.fixture.league.name, g.fixture.statusText()).metaLine(),
                                            style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (!hideScores) g.fixture.scoreLine?.let { Text(it, style = MagType.Score.copy(fontSize = 16.sp), color = MagColors.TextPrimary, modifier = Modifier.padding(start = 10.dp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionsPanel(ui: LiveUiState, focus: FocusRequester, onPin: (com.magstrem.core.model.Channel) -> Unit, onSelect: (com.magstrem.core.model.Channel) -> Unit) {
    GlassPanel(Modifier.fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
        Column {
            Text("Versions", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 4.dp))
            Text(
                (ui.throughputKbps?.let { "Your ${ui.networkKind ?: "connection"}: about ${"%.1f".format(it / 1000.0)} Mbit/s. " } ?: "") +
                    "Long-press OK (or Menu) on a version to pin it for this channel.",
                style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 12.dp),
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ui.variants, key = { it.id }) { v ->
                    ListItem(
                        selected = v.id == ui.channel?.id,
                        onClick = { onSelect(v) },
                        onLongClick = { onPin(v) },
                        modifier = if (v == ui.variants.first()) Modifier.focusRequester(focus) else Modifier,
                        headlineContent = { Text(v.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            val tooFast = ui.throughputKbps?.let { k -> com.magstrem.core.playback.ThroughputRanking.requiredKbps(v.knownQuality) > k * 0.8 } == true
                            Text(
                                listOfNotNull(
                                    "Pinned".takeIf { v.remoteId == ui.pinnedRemoteId }, "Ch ${v.number}",
                                    // What it played at here ("1080p50", in the health label) replaces what its name claims.
                                    v.quality.label.ifEmpty { null }?.takeIf { v.measuredQuality == null }, v.health?.label,
                                    "may exceed your connection".takeIf { tooFast },
                                ).metaLine(),
                            )
                        },
                    )
                }
            }
        }
    }
}

/**
 * The channel playing, from each of the viewer's playlists that carries it (same normalized name or tvg-id). OK
 * re-tunes in place: the same player and screen, a new address from the other playlist.
 */
@Composable
private fun SourcesPanel(ui: LiveUiState, focus: FocusRequester, onSelect: (com.magstrem.core.model.Channel) -> Unit) {
    val current = ui.channel ?: return
    GlassPanel(Modifier.fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
        Column {
            Text("Sources", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 4.dp))
            Text("This channel in your other playlists. OK switches without leaving the player.", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "current") {
                    ListItem(
                        selected = true, onClick = {}, modifier = Modifier.focusRequester(focus),
                        headlineContent = { Text(current.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(listOfNotNull("Playing", "Ch ${current.number}", current.quality.label.ifEmpty { null }).metaLine()) },
                    )
                }
                items(ui.otherSources, key = { it.first.id }) { (ch, playlist) ->
                    ListItem(
                        selected = false, onClick = { onSelect(ch) },
                        headlineContent = { Text("$playlist\u2003${ch.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(listOfNotNull("Ch ${ch.number}", ch.quality.label.ifEmpty { null }, ch.health?.label).metaLine()) },
                    )
                }
            }
        }
    }
}

/** Live statistics for the current stream; every value is measured by the player, nothing is estimated. */
@Composable
private fun StatsPanel(
    player: PlayerState, bufferedMs: () -> Long, focus: FocusRequester, onCycleVideoDecoder: () -> Unit, onCycleAudioDecoder: () -> Unit,
    liveOffsetMs: () -> Long?, facts: () -> com.magstrem.core.player.StreamFacts, lowLatency: () -> Boolean, onToggleLowLatency: () -> Unit,
    externalIntent: () -> android.content.Intent?,
) {
    var buffered by remember { mutableLongStateOf(bufferedMs()) }
    var behindLive by remember { mutableStateOf(liveOffsetMs()) }
    var stream by remember { mutableStateOf(facts()) }
    var lowLat by remember { mutableStateOf(lowLatency()) }
    LaunchedEffect(Unit) {
        while (true) { buffered = bufferedMs(); behindLive = liveOffsetMs(); stream = facts(); lowLat = lowLatency(); kotlinx.coroutines.delay(1_000) }
    }
    // Opening the stream in another app gives that app its address, login included: asked for twice, never by accident.
    var confirmExternal by remember { mutableStateOf(false) }
    var externalNote by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    GlassPanel(Modifier.fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Stream statistics", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
            // Decoder switch: for a hardware decoder that misbehaves on one channel.
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MagButton("Video: ${player.videoDecoder.label}", onCycleVideoDecoder, Modifier.focusRequester(focus))
                MagButton("Audio: ${player.audioDecoder.label}", onCycleAudioDecoder)
            }
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MagButton(if (lowLat) "Low latency: on" else "Low latency: off", { onToggleLowLatency(); lowLat = !lowLat })
                MagButton(if (confirmExternal) "Yes, open it" else "Other player", {
                    if (!confirmExternal) { confirmExternal = true; externalNote = "This gives the other app the stream's address, including your login. Press again to go ahead." }
                    else {
                        confirmExternal = false
                        val intent = externalIntent()
                        externalNote = if (intent == null) "Nothing is playing." else runCatching {
                            context.startActivity(android.content.Intent.createChooser(intent, "Open with"))
                            null
                        }.getOrElse { "No other player app on this TV can open it." }
                    }
                })
            }
            externalNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.Warning) }
            StatRow("Stream", listOfNotNull(stream.kind, stream.host).metaLine().ifEmpty { "Not reported" })
            StatRow("Video", player.video?.summary?.ifEmpty { null } ?: "Not reported")
            StatRow("Audio", player.audioSummary ?: "Not reported")
            StatRow("Bitrate (declared)", player.video?.bitrate?.let { "${it / 1000} kbps" } ?: "not signalled")
            StatRow("Bandwidth estimate", player.bandwidthKbps?.let { "$it kbps" } ?: "Not reported")
            StatRow("Buffered ahead", "%.1f s".format(buffered / 1000f))
            StatRow("Behind the broadcast", behindLive?.let { "%.1f s".format(it / 1000f) } ?: "not signalled by this kind of stream")
            if (player.qualityLowered) StatRow("Quality", "lowest, after repeated stalls (until the next channel)")
            // Motion: the video's frame rate against the TV's refresh rate (uneven when one is not a multiple of the other).
            val refreshHz = androidx.compose.ui.platform.LocalView.current.display?.refreshRate
            val v = player.video
            StatRow("Frame rate", com.magstrem.core.playback.MotionLine.value(v?.frameRate, v?.frameRateMeasured == true, refreshHz) ?: "measuring…")
            com.magstrem.core.playback.MotionLine.note(v?.frameRate, refreshHz)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MagColors.Warning) }
            StatRow("Dropped frames", player.droppedFrames.toString())
            StatRow("Rebuffers", player.rebufferCount.toString())
            StatRow("First frame", player.lastStartupMs?.let { "$it ms" } ?: "Not reported")
            StatRow("Median first frame", player.medianStartupMs?.let { "$it ms" } ?: "Not reported")
            if (player.retryAttempt > 0) StatRow("Reconnects", player.retryAttempt.toString())
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NumericOverlay(pending: String?, notFound: Int?, modifier: Modifier) {
    val text = pending ?: notFound?.let { "$it ✕" } ?: return
    GlassPanel(modifier, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 28.dp, vertical = 16.dp)) {
        Column(horizontalAlignment = Alignment.End) {
            Text(text, style = MaterialTheme.typography.displaySmall, color = if (notFound != null) MagColors.Live else LocalMagAccent.current.color)
            if (notFound != null) Text("No channel $notFound", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        }
    }
}

@Composable
private fun Hud(
    shade: Float,
    ui: LiveUiState,
    player: PlayerState,
    interactive: Boolean,
    hudFocus: FocusRequester,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onVersions: () -> Unit,
    onSources: () -> Unit = {},
    onStats: () -> Unit,
    onGuide: () -> Unit,
    onGames: (() -> Unit)?,
    onFanView: (() -> Unit)? = null,
    fanViewOpen: Boolean = false,
    onScores: (() -> Unit)?,
    scoresVisible: Boolean,
    timeshift: com.magstrem.core.data.recording.TimeshiftState,
    behindLiveMs: () -> Long,
    onGoLive: () -> Unit,
    onRecord: () -> Unit,
    recordingNow: Boolean = false,
    onTimeshift: (() -> Unit)? = null,
    timeshiftOn: Boolean = false,
    onStartOver: (() -> Unit)? = null,
    onBoost: () -> Unit,
    onPicture: () -> Unit,
    onSync: () -> Unit,
    onMultiView: () -> Unit,
    captionsOn: Boolean = false,
    onSeek: (Long) -> Unit,
    onTogglePause: () -> Unit,
    timeshiftActive: Boolean,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
    events: List<com.magstrem.core.model.MatchEvent> = emptyList(),
    recent: List<com.magstrem.core.model.Channel> = emptyList(),
    recentNow: Map<Long, com.magstrem.core.model.EpgProgramme> = emptyMap(),
    onRecent: (Long) -> Unit = {},
    onForgetRecent: (com.magstrem.core.model.Channel) -> Unit = {},
    /** The channel details, at the top of the sheet (Channel details: Bottom); null when they are at the top. */
    header: (@Composable () -> Unit)? = null,
) {
    val channel = ui.channel ?: return
    val now = System.currentTimeMillis()
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    // No box over the picture: the channel details, the timeline and the controls stand on a deep shade that rises
    // from the bottom edge, as the credits of a film would. The picture stays full-bleed above it.
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.28f to MagColors.scrim(shade * 0.62f), 1f to MagColors.scrim(minOf(1f, shade * 1.08f))))
            .padding(start = 40.dp, end = 40.dp, top = 24.dp, bottom = 26.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp)) {
            header?.let { it(); Spacer(Modifier.height(14.dp)) }
            if (timeshiftActive && timeshift is com.magstrem.core.data.recording.TimeshiftState.Buffering) {
                var behind by remember { mutableLongStateOf(behindLiveMs()) }
                LaunchedEffect(Unit) { while (true) { behind = behindLiveMs(); kotlinx.coroutines.delay(1_000) } }
                val buffered = timeshift.bufferedMs.coerceAtLeast(1)
                val windowStart = now - buffered
                val marks = events.mapNotNull { e ->
                    val w = e.wallclockMillis ?: return@mapNotNull null
                    if (w < windowStart || w > now) return@mapNotNull null
                    val color = when (e.kind) {
                        com.magstrem.core.model.EventKind.YELLOW_CARD -> MagColors.Amber
                        com.magstrem.core.model.EventKind.RED_CARD, com.magstrem.core.model.EventKind.PENALTY -> MagColors.Live
                        com.magstrem.core.model.EventKind.SUBSTITUTION, com.magstrem.core.model.EventKind.PERIOD, com.magstrem.core.model.EventKind.PLAY -> return@mapNotNull null
                        else -> MagColors.Ok
                    }
                    ((w - windowStart).toFloat() / buffered) to color
                }
                SeekBar(position = 1f - (behind.toFloat() / buffered).coerceIn(0f, 1f), marks = marks)
                Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 11.dp)) {
                    Text(if (behind < 3_000) "Live" else "−${behind / 60_000}:${"%02d".format((behind / 1_000) % 60)} behind live", style = MagType.Tag.copy(fontSize = 12.sp), color = if (behind < 3_000) MagColors.Live else MagColors.TextOnArt)
                    Spacer(Modifier.weight(1f))
                    Text(events.filter { it.wallclockMillis != null && it.wallclockMillis!! >= windowStart && it.kind in setOf(com.magstrem.core.model.EventKind.GOAL, com.magstrem.core.model.EventKind.PENALTY_GOAL, com.magstrem.core.model.EventKind.SCORE, com.magstrem.core.model.EventKind.RED_CARD) }
                        .takeLast(3).joinToString("   ") { "${it.clock} ${it.player ?: ""}".trim() }, style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text("${buffered / 60_000} min buffered", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt)
                }
            } else ui.nowNext.now?.let { p ->
                SeekBar(position = p.progressAt(now), marks = emptyList())
                Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 11.dp)) {
                    Text("${fmt.format(Date(p.startMillis))}", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt)
                    Spacer(Modifier.weight(1f))
                    ui.nowNext.next?.let { n -> Text("Next ${fmt.format(Date(n.startMillis))}  ${n.title}", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Spacer(Modifier.weight(1f))
                    Text("${fmt.format(Date(p.stopMillis))}", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt)
                }
            }
            if (ui.nowNext.now == null && !timeshiftActive) {
                Text(
                    if (channel.epgChannelId == null) "No guide linked to this channel" else "No programme information right now",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, modifier = Modifier.padding(bottom = 10.dp),
                )
            }
            if (interactive) {
                val pills = androidx.compose.foundation.lazy.rememberLazyListState()
                com.magstrem.core.designsystem.TvLazyRow(
                    // More pills off to the right fade out at the edge instead of ending in a cut-off word. Only the
                    // trailing edge: the focused pill always sits at the leading one.
                    Modifier.fillMaxWidth().fadeTrailingEdge { pills.canScrollForward },
                    state = pills,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp, horizontal = 2.dp),
                ) {
                    // Pause and the skips live in the middle of the picture now (zone 1); Go live leads the row while rewound.
                    if (timeshiftActive) {
                        item { MagButton("Go live", onGoLive, live = true, compact = true, modifier = Modifier.focusRequester(hudFocus)) }
                    } else {
                        item { MagButton("Guide", onGuide, icon = MagIcons.Guide, compact = true, modifier = Modifier.focusRequester(hudFocus)) }
                    }
                    if (onGames != null) item { MagButton("Live games", onGames, icon = MagIcons.Sports, compact = true) }
                    if (onFanView != null) item { MagButton(if (fanViewOpen) "Close Fan View" else "Fan View", onFanView, icon = MagIcons.Sports, compact = true) }
                    item { MagButton("Audio: ${player.audioTracks.size}", onAudio, enabled = player.audioTracks.size > 1, compact = true) }
                    // Tracks, timing and AI captions all live behind one button.
                    item { MagButton(if (captionsOn) "Subtitles: AI on" else if (player.subtitlesEnabled) "Subtitles: on" else "Subtitles", onSubtitles, compact = true) }
                    if (ui.variants.size > 1) item { MagButton("Versions: ${ui.variants.size}", onVersions, compact = true) }
                    // The same channel from the viewer's other playlists: switch provider without leaving the player.
                    if (ui.otherSources.isNotEmpty()) item { MagButton("Sources: ${ui.otherSources.size + 1}", onSources, compact = true) }
                    item { MagButton("MultiView", onMultiView, icon = MagIcons.MultiView, compact = true) }
                    if (onStartOver != null) item { MagButton("Start over", onStartOver, icon = MagIcons.History, compact = true) }
                    // Only when timeshift is set up (Settings) or turned on here: "Timeshift · on" keeps the buffer.
                    if (onTimeshift != null) item { MagButton(if (timeshiftOn) "Timeshift: on" else "Timeshift: off", onTimeshift, compact = true) }
                    item { MagButton(if (recordingNow) "Stop recording" else "Record", onRecord, icon = MagIcons.Record, compact = true) }
                    if (onScores != null) item { MagButton(if (scoresVisible) "Unpin score" else "Keep score on screen", onScores, compact = true) }
                    item { MagButton(if (player.volumeBoostDb == 0) "Boost" else "Boost +${player.volumeBoostDb} dB", onBoost, compact = true) }
                    item { MagButton("Picture: ${ui.pictureMode.label}", onPicture, compact = true) }
                    item { MagButton(if (player.audioDelayMs == 0) "Audio sync" else "Sync ${if (player.audioDelayMs > 0) "+" else "−"}${kotlin.math.abs(player.audioDelayMs)} ms", onSync, compact = true) }
                    item { MagButton(if (channel.isFavorite) "★ Favourite" else "☆ Favourite", onFavorite, compact = true) }
                    if (timeshiftActive) item { MagButton("Guide", onGuide, icon = MagIcons.Guide, compact = true) }
                    item { MagButton("Stats", onStats, compact = true) }
                    if (player.phase == PlaybackPhase.ERROR || ui.message != null) item { MagButton("Retry", onRetry, compact = true) }
                }
                // Below the pills: the TV Guide, then the channels watched lately. Down from the pills enters the row,
                // Up returns; OK tunes in place (same player, same screen).
                RecentChannelsRow(recent, recentNow, onGuide, onRecent, Modifier.padding(top = 14.dp), onForget = onForgetRecent)
            }
        }
    }
}

/** 16:9 glass cards, 180 × 101 dp: "TV Guide" first, then the recent channels, most recent first. */
@Composable
private fun RecentChannelsRow(
    recent: List<com.magstrem.core.model.Channel>,
    nowOn: Map<Long, com.magstrem.core.model.EpgProgramme>,
    onGuide: () -> Unit,
    onPick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** Hold OK on a channel: off the recent list (the channel itself stays). */
    onForget: (com.magstrem.core.model.Channel) -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Recent channels. Hold OK to remove one", style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt)
        com.magstrem.core.designsystem.TvLazyRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp, horizontal = 4.dp),
        ) {
            item(key = "guide", contentType = "guide") {
                RecentCard(onGuide) {
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Icon(MagIcons.Guide, contentDescription = null, tint = MagColors.Sky, modifier = Modifier.size(24.dp))
                        Text("TV Guide", style = MaterialTheme.typography.titleMedium, color = MagColors.TextPrimary, maxLines = 1)
                    }
                }
            }
            items(recent, key = { it.id }, contentType = { "recent" }) { c ->
                val p = nowOn[c.id]
                RecentCard({ onPick(c.id) }, onLongClick = { onForget(c) }) {
                    Column(Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ChannelLogo(c.logoUrl, c.name, size = 24.dp)
                            Spacer(Modifier.weight(1f))
                            // The channel number in a small pill, tabular figures.
                            Text(
                                c.number.toString(), style = MagType.Badge.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = MagColors.TextPrimary, maxLines = 1,
                                modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(MagColors.overlay(0.14f)).padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                        Text(c.name, style = MaterialTheme.typography.titleMedium, color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(p?.title ?: "", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.weight(1f))
                        // How far the programme on now has run: 2 dp, drawn (no layout per minute).
                        if (p != null) Box(Modifier.fillMaxWidth().height(2.dp).drawBehind {
                            val f = ((System.currentTimeMillis() - p.startMillis).toFloat() / (p.stopMillis - p.startMillis).coerceAtLeast(1)).coerceIn(0f, 1f)
                            drawRect(MagColors.overlay(0.18f))
                            drawRect(MagColors.Sky, size = androidx.compose.ui.geometry.Size(size.width * f, size.height))
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentCard(onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    com.magstrem.core.designsystem.MagFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.size(width = 180.dp, height = 84.dp),
        shape = RoundedCornerShape(4.dp),
        container = MagColors.Glass,
        border = MagColors.Line,
        content = content,
    )
}

/**
 * Zone 1 of the player controls: one large play/pause button in the middle, with the long skips (30 s unless changed) drawn either side.
 * OK toggles; Left / Right on it skip that far back / forward (when the timeshift buffer allows); Down goes to the row
 * of pills (zone 2), and Up from the pills comes back here.
 */
@Composable
private fun CenterControls(
    paused: Boolean, canSkip: Boolean, focus: FocusRequester, below: FocusRequester,
    onSkip: (Long) -> Unit, onTogglePause: () -> Unit, modifier: Modifier = Modifier,
) {
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        SkipHint(MagIcons.Back10, "−" + com.magstrem.core.model.SkipSteps.label(skip.longSeconds), enabled = canSkip)
        MagIconButton(
            if (paused) MagIcons.Play else MagIcons.Pause, if (paused) "Play" else "Pause", onTogglePause,
            Modifier.focusRequester(focus)
                .focusProperties { left = FocusRequester.Cancel; right = FocusRequester.Cancel; up = FocusRequester.Cancel }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    // Down: the first pill when it is on screen, else the nearest one below (plain focus search).
                    if (e.key == Key.DirectionDown) return@onPreviewKeyEvent runCatching { below.requestFocus() }.getOrDefault(false)
                    if (!canSkip) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> { onSkip(-skip.longMs); true }
                        Key.DirectionRight -> { onSkip(skip.longMs); true }
                        else -> false
                    }
                },
            size = 76.dp,
        )
        SkipHint(MagIcons.Forward10, "+" + com.magstrem.core.model.SkipSteps.label(skip.longSeconds), enabled = canSkip)
    }
}

/** A skip shown beside play/pause (not focusable: Left / Right on play/pause do it). */
@Composable
private fun SkipHint(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.35f }) {
        Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MagColors.scrim(0.55f)), contentAlignment = Alignment.Center) {
            androidx.tv.material3.Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MagColors.Text)
        }
        Text(label, style = MagType.Tag.copy(fontSize = 12.sp), color = MagColors.TextOnArt)
    }
}

/** Amber progress with a white knob and coloured event marks (goals green, cards amber/red). */
@Composable
private fun SeekBar(position: Float, marks: List<Pair<Float, Color>>) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val h = 4.dp.toPx()
        val y = size.height / 2
        drawRoundRect(MagColors.overlay(0.3f), topLeft = androidx.compose.ui.geometry.Offset(0f, y - h / 2), size = androidx.compose.ui.geometry.Size(size.width, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
        drawRoundRect(MagColors.Text, topLeft = androidx.compose.ui.geometry.Offset(0f, y - h / 2), size = androidx.compose.ui.geometry.Size(size.width * position, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
        marks.forEach { (x, c) -> drawRoundRect(c, topLeft = androidx.compose.ui.geometry.Offset(size.width * x - 1.dp.toPx(), y - 6.dp.toPx()), size = androidx.compose.ui.geometry.Size(2.dp.toPx(), 12.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())) }
        drawCircle(MagColors.Text.copy(alpha = 0.3f), radius = 9.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width * position, y))
        drawCircle(Color.White, radius = 6.5.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width * position, y))
    }
}

@Composable
private fun StreamInfoLine(player: PlayerState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        player.video?.summary?.takeIf { it.isNotEmpty() }?.let { Badge(it) }
        player.audioSummary?.takeIf { it.isNotEmpty() }?.let { Badge(it) }
        com.magstrem.core.player.AudioBadges.of(player.audioTracks).forEach { Badge(it) }
        // Measured tune time for this channel; shown so performance claims are visible, not assumed.
        player.lastStartupMs?.let { Badge("Start ${it}ms") }
        if (player.phase == PlaybackPhase.PAUSED) Badge("Paused", color = MagColors.Warning, textColor = Color.Black)
        if (player.phase == PlaybackPhase.PLAYING) Badge("Live", color = MagColors.Live)
    }
}

@Composable
private fun ProgrammeLine(label: String, programme: EpgProgramme?, now: Long, showProgress: Boolean) {
    programme ?: return
    val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, modifier = Modifier.width(56.dp), style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
        Text("${fmt.format(Date(programme.startMillis))} – ${fmt.format(Date(programme.stopMillis))}", modifier = Modifier.width(170.dp), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(programme.title, programme.episodeNumber).metaLine(),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (showProgress) ProgressLine(programme.progressAt(now), Modifier.padding(top = 6.dp).width(420.dp))
        }
    }
}

@Composable
private fun TrackPanel(
    title: String,
    options: List<TrackOption>,
    allowOff: Boolean,
    offSelected: Boolean,
    focus: FocusRequester,
    onSelect: (TrackOption?) -> Unit,
    /** More rows under the tracks (the Subtitles panel: timing and AI captions). */
    extras: (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? = null,
) {
    GlassPanel(Modifier.fillMaxHeight().width(420.dp).padding(vertical = 24.dp)) {
        Column {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (allowOff) item {
                    ListItem(selected = offSelected, onClick = { onSelect(null) }, modifier = Modifier.focusRequester(focus), headlineContent = { Text("Off") })
                }
                items(options) { o ->
                    val first = !allowOff && o == options.firstOrNull()
                    ListItem(
                        selected = o.isSelected,
                        onClick = { onSelect(o) },
                        enabled = o.isSupported,
                        modifier = if (first) Modifier.focusRequester(focus) else Modifier,
                        headlineContent = { Text(o.label) },
                        supportingContent = if (!o.isSupported) ({ Text("Not supported on this device") }) else null,
                        trailingContent = if (o.isSelected) ({ Icon(Icons.Filled.Check, contentDescription = "Selected") }) else null,
                    )
                }
                extras?.invoke(this)
            }
        }
    }
}

/** Two INFO presses within this time open the stream statistics. */
private const val INFO_DOUBLE_PRESS_MS = 700L

private fun clockText(): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())

/** A ring around the picture in Fan View while the cursor is on it (read here only, so moving focus recomposes nothing else). */
@Composable
private fun FanVideoRing(focused: State<Boolean>, modifier: Modifier) {
    Box(modifier.drawBehind {
        if (focused.value) drawRect(MagColors.Sky, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
    })
}
