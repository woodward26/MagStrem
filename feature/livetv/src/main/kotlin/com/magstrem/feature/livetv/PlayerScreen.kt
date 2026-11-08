package com.magstrem.feature.livetv

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.PlayerState
import com.magstrem.core.player.PlayerVideoSurface
import com.magstrem.core.player.TrackOption
import java.text.DateFormat
import java.util.Date

private enum class Panel { NONE, AUDIO, SUBTITLES, VERSIONS, STATS }


/**
 * Full-screen live player.
 *
 * Remote mapping with the HUD hidden: Up/Down or CH+/CH− zap, digits tune directly, OK / Left / Right /
 * Info show the HUD, Menu opens audio tracks, Play/Pause toggles. Back closes HUD/panels first, then exits.
 */
@Composable
fun PlayerScreen(onExit: () -> Unit, onOpenGuide: () -> Unit, onMultiView: (Long) -> Unit = {}, viewModel: PlayerViewModel = hiltViewModel()) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scoreboard by viewModel.scoreboard.collectAsStateWithLifecycle()
    val scoresVisible by viewModel.scoresVisible.collectAsStateWithLifecycle()
    val timeshiftState by viewModel.timeshiftState.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()

    var hudVisible by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    var bannerUntil by remember { mutableLongStateOf(0L) }
    var bannerVisible by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val hudFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }

    // Zap banner: show channel info briefly after every tune.
    LaunchedEffect(ui.tuneCount) {
        if (ui.tuneCount == 0) return@LaunchedEffect
        bannerVisible = true
        kotlinx.coroutines.delay(4_000)
        bannerVisible = false
    }
    // Auto-hide HUD after inactivity (not while a panel is open).
    LaunchedEffect(hudVisible, lastInteraction, panel) {
        if (hudVisible && panel == Panel.NONE) {
            kotlinx.coroutines.delay(7_000)
            hudVisible = false
        }
    }
    LaunchedEffect(hudVisible, panel) {
        runCatching {
            when {
                panel != Panel.NONE -> panelFocus.requestFocus()
                hudVisible -> hudFocus.requestFocus()
                else -> rootFocus.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            viewModel.cancelNumeric() -> Unit
            panel != Panel.NONE -> panel = Panel.NONE
            hudVisible -> hudVisible = false
            else -> onExit()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastInteraction = System.nanoTime()
                val action = PlayerKeyMap.map(event.key.nativeKeyCode, overlayOpen = hudVisible || panel != Panel.NONE, timeshift = viewModel.timeshiftActive)
                    ?: return@onPreviewKeyEvent false
                when (action) {
                    is PlayerKeyAction.Digit -> return@onPreviewKeyEvent viewModel.onDigit(action.value)
                    PlayerKeyAction.ChannelUp -> viewModel.channelUp()
                    PlayerKeyAction.ChannelDown -> viewModel.channelDown()
                    PlayerKeyAction.TogglePause -> viewModel.togglePause()
                    PlayerKeyAction.OpenAudio -> { hudVisible = true; panel = Panel.AUDIO }
                    PlayerKeyAction.OpenGuide -> onOpenGuide()
                    PlayerKeyAction.ShowHud -> hudVisible = true
                    PlayerKeyAction.ConfirmOrShowHud -> if (!viewModel.confirmNumeric()) hudVisible = true
                    is PlayerKeyAction.Seek -> { viewModel.seekBy(action.deltaMs); hudVisible = true }
                }
                true
            }
            .focusRequester(rootFocus)
            .focusable(),
    ) {
        controller?.let { PlayerVideoSurface(it.player, Modifier.fillMaxSize(), ui.subtitleStyle) }
        com.magstrem.core.player.DisplayModeEffect(player.video?.frameRate, ui.frameRateMode)
        controller?.let { com.magstrem.core.player.CaptionOverlay(it, viewModel.captionDelayMs, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)) }

        when (player.phase) {
            PlaybackPhase.LOADING, PlaybackPhase.BUFFERING, PlaybackPhase.RECOVERING ->
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingSpinner()
                    if (player.phase == PlaybackPhase.RECOVERING) {
                        Text("Reconnecting (attempt ${player.retryAttempt})…", Modifier.padding(top = 12.dp), color = MagColors.TextSecondary)
                    }
                }
            else -> Unit
        }

        val error = ui.message ?: player.error
        if (error != null && player.phase != PlaybackPhase.PLAYING) {
            GlassPanel(Modifier.align(Alignment.Center).width(560.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Can't play this channel", style = MaterialTheme.typography.headlineSmall)
                    Text(error, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                    Text("Press OK to retry, Up/Down to change channel.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                }
            }
        }

        NumericOverlay(ui.numericPending, ui.numericNotFound, Modifier.align(Alignment.TopEnd).padding(40.dp))

        // Non-focusable: never steals the remote from the player.
        scoreboard?.takeIf { scoresVisible && panel == Panel.NONE }?.let { Scoreboard(it, Modifier.align(Alignment.TopStart).padding(36.dp)) }

        AnimatedVisibility(
            visible = hudVisible || bannerVisible,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Hud(
                ui = ui,
                player = player,
                interactive = hudVisible,
                hudFocus = hudFocus,
                onAudio = { panel = Panel.AUDIO },
                onSubtitles = { panel = Panel.SUBTITLES },
                onVersions = { panel = Panel.VERSIONS },
                onStats = { panel = Panel.STATS },
                onGuide = onOpenGuide,
                onScores = if (scoreboard != null) viewModel::toggleScores else null,
                scoresVisible = scoresVisible,
                timeshift = timeshiftState,
                behindLiveMs = viewModel::behindLiveMs,
                onGoLive = viewModel::goLive,
                onSeek = viewModel::seekBy,
                onTogglePause = { viewModel.togglePause() },
                timeshiftActive = viewModel.timeshiftActive,
                onFavorite = viewModel::toggleFavorite,
                onRecord = viewModel::recordCurrent,
                onMultiView = { ui.channel?.let { onMultiView(it.id) } },
                onCaptions = viewModel::toggleCaptions,
                onBoost = viewModel::cycleBoost,
                onRetry = viewModel::retry,
            )
        }

        notice?.let { msg ->
            LaunchedEffect(msg) { kotlinx.coroutines.delay(6_000); viewModel.clearNotice() }
            GlassPanel(Modifier.align(Alignment.TopCenter).padding(32.dp).width(720.dp)) { Text(msg, style = MaterialTheme.typography.bodyLarge) }
        }

        AnimatedVisibility(
            visible = panel != Panel.NONE,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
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
                )
                Panel.VERSIONS -> VersionsPanel(ui, panelFocus, onPin = viewModel::togglePin) { v -> viewModel.selectVariant(v); panel = Panel.NONE }
                Panel.STATS -> StatsPanel(player, viewModel::bufferedMs, panelFocus, onCycleVideoDecoder = viewModel::cycleVideoDecoder, onCycleAudioDecoder = viewModel::cycleAudioDecoder)
                Panel.NONE -> Unit
            }
        }

        ui.notice?.let { notice ->
            GlassPanel(Modifier.align(Alignment.TopStart).padding(40.dp).width(560.dp), padding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                Text(notice, style = MaterialTheme.typography.bodyLarge, color = MagColors.Warning)
            }
        }
    }
}

/** Compact live score. Shows only what the provider publishes (no invented clock, possession or downs). */
@Composable
private fun Scoreboard(d: com.magstrem.core.model.FixtureDetail, modifier: Modifier) {
    val f = d.fixture
    fun code(t: com.magstrem.core.model.Team) = (t.alternates.firstOrNull { it.length in 3..4 && it.all(Char::isLetter) } ?: t.shortName ?: t.name).take(14)
    GlassPanel(modifier.width(400.dp), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(f.league.name, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(code(f.home), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(f.scoreLine ?: "–", style = MaterialTheme.typography.headlineSmall)
                Text(code(f.away), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badge(
                    when (f.status) {
                        com.magstrem.core.model.MatchStatus.HALFTIME -> "HT"
                        com.magstrem.core.model.MatchStatus.FINISHED -> "FT"
                        else -> f.clock ?: "LIVE"
                    },
                    color = if (f.status.isLive) MagColors.Live else MagColors.SurfaceRaised,
                )
                d.possessionHome?.let { Badge("Possession $it% – ${100 - it}%") }
                d.ballPossession?.let { Badge("● $it") }
                d.downAndDistance?.let { Badge(it) }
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
                            val tooFast = ui.throughputKbps?.let { k -> com.magstrem.core.playback.ThroughputRanking.requiredKbps(v.quality) > k * 0.8 } == true
                            Text(
                                listOfNotNull(
                                    "📌 Pinned".takeIf { v.remoteId == ui.pinnedRemoteId }, "Ch ${v.number}", v.quality.label.ifEmpty { null }, v.health?.label,
                                    "may exceed your connection".takeIf { tooFast },
                                ).joinToString(" · "),
                            )
                        },
                    )
                }
            }
        }
    }
}

/** Live statistics for the current stream; every value is measured by the player, nothing is estimated. */
@Composable
private fun StatsPanel(player: PlayerState, bufferedMs: () -> Long, focus: FocusRequester, onCycleVideoDecoder: () -> Unit, onCycleAudioDecoder: () -> Unit) {
    var buffered by remember { mutableLongStateOf(bufferedMs()) }
    LaunchedEffect(Unit) {
        while (true) { buffered = bufferedMs(); kotlinx.coroutines.delay(1_000) }
    }
    GlassPanel(Modifier.fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Stream statistics", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
            // Decoder switch: for a hardware decoder that misbehaves on one channel.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MagButton("Video: ${player.videoDecoder.label}", onCycleVideoDecoder, Modifier.focusRequester(focus))
                MagButton("Audio: ${player.audioDecoder.label}", onCycleAudioDecoder)
            }
            StatRow("Video", player.video?.summary?.ifEmpty { null } ?: "—")
            StatRow("Audio", player.audioSummary ?: "—")
            StatRow("Bitrate (declared)", player.video?.bitrate?.let { "${it / 1000} kbps" } ?: "not signalled")
            StatRow("Bandwidth estimate", player.bandwidthKbps?.let { "$it kbps" } ?: "—")
            StatRow("Buffered ahead", "%.1f s".format(buffered / 1000f))
            StatRow("Dropped frames", player.droppedFrames.toString())
            StatRow("Rebuffers", player.rebufferCount.toString())
            StatRow("First frame", player.lastStartupMs?.let { "$it ms" } ?: "—")
            StatRow("Median first frame", player.medianStartupMs?.let { "$it ms" } ?: "—")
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
    ui: LiveUiState,
    player: PlayerState,
    interactive: Boolean,
    hudFocus: FocusRequester,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onVersions: () -> Unit,
    onStats: () -> Unit,
    onGuide: () -> Unit,
    onScores: (() -> Unit)?,
    scoresVisible: Boolean,
    timeshift: com.magstrem.core.data.recording.TimeshiftState,
    behindLiveMs: () -> Long,
    onGoLive: () -> Unit,
    onRecord: () -> Unit,
    onBoost: () -> Unit,
    onMultiView: () -> Unit,
    onCaptions: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePause: () -> Unit,
    timeshiftActive: Boolean,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
) {
    val channel = ui.channel ?: return
    val now = System.currentTimeMillis()
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
            .padding(horizontal = 48.dp, vertical = 32.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(channel.number.toString(), style = MaterialTheme.typography.displaySmall, color = LocalMagAccent.current.color)
                ChannelLogo(channel.logoUrl, channel.name, size = 64.dp)
                Column(Modifier.weight(1f)) {
                    Text(channel.name, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ui.showStreamInfo) StreamInfoLine(player)
                }
                if (channel.isFavorite) Icon(Icons.Filled.Favorite, contentDescription = "Favorite", tint = LocalMagAccent.current.color)
            }
            if (timeshiftActive && timeshift is com.magstrem.core.data.recording.TimeshiftState.Buffering) {
                var behind by remember { mutableLongStateOf(behindLiveMs()) }
                LaunchedEffect(Unit) { while (true) { behind = behindLiveMs(); kotlinx.coroutines.delay(1_000) } }
                val buffered = timeshift.bufferedMs
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (behind < 3_000) "LIVE" else "−${behind / 60_000}:${"%02d".format((behind / 1_000) % 60)}", style = MaterialTheme.typography.labelLarge, color = if (behind < 3_000) MagColors.Live else LocalMagAccent.current.color)
                    ProgressLine(if (buffered > 0) 1f - (behind.toFloat() / buffered).coerceIn(0f, 1f) else 1f, Modifier.weight(1f))
                    Text("${buffered / 60_000} min buffered", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                }
            }
            ProgrammeLine("Now", ui.nowNext.now, now, showProgress = true)
            ProgrammeLine("Next", ui.nowNext.next, now, showProgress = false)
            if (ui.nowNext.now == null && ui.nowNext.next == null) {
                Text(
                    if (channel.epgChannelId == null) "No guide linked to this channel" else "No programme information right now",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                )
            }
            if (interactive) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    MagButton(if (channel.isFavorite) "Unfavorite" else "Favorite", onFavorite, Modifier.focusRequester(hudFocus))
                    if (timeshiftActive) {
                        MagButton(if (player.phase == PlaybackPhase.PAUSED) "Play" else "Pause", onTogglePause)
                        MagButton("−30 s", { onSeek(-30_000) })
                        MagButton("+30 s", { onSeek(30_000) })
                        MagButton("Go live", onGoLive)
                    }
                    MagButton("Audio (${player.audioTracks.size})", onAudio, enabled = player.audioTracks.size > 1)
                    MagButton("Subtitles (${player.textTracks.size})", onSubtitles, enabled = player.textTracks.isNotEmpty())
                    if (ui.variants.size > 1) MagButton("Versions (${ui.variants.size})", onVersions)
                    MagButton(if (player.volumeBoostDb == 0) "Boost off" else "Boost +${player.volumeBoostDb} dB", onBoost)
                    MagButton("Record", onRecord)
                    MagButton("MultiView", onMultiView)
                    MagButton("AI captions", onCaptions)
                    MagButton("Stats", onStats)
                    MagButton("Guide", onGuide)
                    if (onScores != null) MagButton(if (scoresVisible) "Hide score" else "Show score", onScores)
                    if (player.phase == PlaybackPhase.ERROR || ui.message != null) MagButton("Retry", onRetry)
                }
            }
        }
    }
}

@Composable
private fun StreamInfoLine(player: PlayerState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        player.video?.summary?.takeIf { it.isNotEmpty() }?.let { Badge(it) }
        player.audioSummary?.takeIf { it.isNotEmpty() }?.let { Badge(it) }
        // Measured tune time for this channel; shown so performance claims are visible, not assumed.
        player.lastStartupMs?.let { Badge("Start ${it}ms") }
        if (player.phase == PlaybackPhase.PAUSED) Badge("Paused", color = MagColors.Warning, textColor = Color.Black)
        if (player.phase == PlaybackPhase.PLAYING) Badge("LIVE", color = MagColors.Live)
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
                listOfNotNull(programme.title, programme.episodeNumber).joinToString("  ·  "),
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
            }
        }
    }
}
