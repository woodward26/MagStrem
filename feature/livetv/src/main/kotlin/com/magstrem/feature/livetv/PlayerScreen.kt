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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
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

private enum class Panel { NONE, AUDIO, SUBTITLES }

private val digitKeys = mapOf(
    Key.Zero to 0, Key.One to 1, Key.Two to 2, Key.Three to 3, Key.Four to 4,
    Key.Five to 5, Key.Six to 6, Key.Seven to 7, Key.Eight to 8, Key.Nine to 9,
    Key.NumPad0 to 0, Key.NumPad1 to 1, Key.NumPad2 to 2, Key.NumPad3 to 3, Key.NumPad4 to 4,
    Key.NumPad5 to 5, Key.NumPad6 to 6, Key.NumPad7 to 7, Key.NumPad8 to 8, Key.NumPad9 to 9,
)

/**
 * Full-screen live player.
 *
 * Remote mapping with the HUD hidden: Up/Down or CH+/CH− zap, digits tune directly, OK / Left / Right /
 * Info show the HUD, Menu opens audio tracks, Play/Pause toggles. Back closes HUD/panels first, then exits.
 */
@Composable
fun PlayerScreen(onExit: () -> Unit, viewModel: PlayerViewModel = hiltViewModel()) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()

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
                digitKeys[event.key]?.let { return@onPreviewKeyEvent viewModel.onDigit(it) }
                when (event.key) {
                    Key.ChannelUp, Key.PageUp -> { viewModel.channelUp(); true }
                    Key.ChannelDown, Key.PageDown -> { viewModel.channelDown(); true }
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { viewModel.togglePause(); true }
                    Key.Menu -> { hudVisible = true; panel = Panel.AUDIO; true }
                    else -> if (!hudVisible && panel == Panel.NONE) when (event.key) {
                        Key.DirectionUp -> { viewModel.channelUp(); true }
                        Key.DirectionDown -> { viewModel.channelDown(); true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (!viewModel.confirmNumeric()) hudVisible = true; true }
                        Key.DirectionLeft, Key.DirectionRight, Key.Info, Key.Guide -> { hudVisible = true; true }
                        else -> false
                    } else false
                }
            }
            .focusRequester(rootFocus)
            .focusable(),
    ) {
        controller?.let { PlayerVideoSurface(it.player, Modifier.fillMaxSize()) }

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
                onFavorite = viewModel::toggleFavorite,
                onRetry = viewModel::retry,
            )
        }

        AnimatedVisibility(
            visible = panel != Panel.NONE,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            TrackPanel(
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
        }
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
                    MagButton("Audio (${player.audioTracks.size})", onAudio, enabled = player.audioTracks.size > 1)
                    MagButton("Subtitles (${player.textTracks.size})", onSubtitles, enabled = player.textTracks.isNotEmpty())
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
