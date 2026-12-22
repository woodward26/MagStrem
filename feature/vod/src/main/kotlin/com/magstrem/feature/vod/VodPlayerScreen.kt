package com.magstrem.feature.vod

import androidx.compose.foundation.horizontalScroll
import com.magstrem.core.designsystem.tvRow
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.designsystem.requestWhenReady
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import com.magstrem.core.designsystem.onBackKey
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Image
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
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.player.PlaybackPhase
import com.magstrem.core.player.DisplayModeEffect
import com.magstrem.core.player.PlayerVideoSurface
import com.magstrem.core.playback.PlaybackSpeeds
import com.magstrem.core.player.TrackOption
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.stateIn
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.magstrem.core.model.metaLine

/** [engine]: a [com.magstrem.core.model.VodEngine] name to use for this title; null follows the setting. */
/** [source]: a stream chosen in the sources list (an add-on stream) instead of the item's own. */
@Serializable data class VodPlayerRoute(val key: String, val fromStart: Boolean = false, val engine: String? = null, val source: String? = null)

/** Which player a title opens in: the one asked for, else the viewer's setting. */
@dagger.hilt.android.lifecycle.HiltViewModel
class PlayerChoiceViewModel @javax.inject.Inject constructor(
    savedState: androidx.lifecycle.SavedStateHandle,
    settings: com.magstrem.core.datastore.SettingsRepository,
) : androidx.lifecycle.ViewModel() {
    val engine: kotlinx.coroutines.flow.StateFlow<com.magstrem.core.model.VodEngine?> = kotlinx.coroutines.flow.flow {
        val asked = savedState.get<String>("engine")?.let { n -> com.magstrem.core.model.VodEngine.entries.firstOrNull { it.name == n } }
        emit(asked ?: settings.current().vodEngine)
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
}

/** [onSwitch] reopens the title in the other player (replacing this screen). */
/** [onMultiView]: open MultiView with this title in its first window, at the given position (encoded MediaKey, ms). */
fun NavGraphBuilder.vodPlayerScreen(onExit: () -> Unit, onSwitch: (VodPlayerRoute) -> Unit = {}, onMultiView: ((String, Long) -> Unit)? = null) {
    composable<VodPlayerRoute> { entry ->
        val route: VodPlayerRoute = entry.toRoute()
        val choice: PlayerChoiceViewModel = hiltViewModel()
        // A custom channel follows its schedule in the standard player (mpv opens single titles only).
        val customChannel = com.magstrem.core.model.MediaKey.decode(route.key)?.sourceId == com.magstrem.core.model.MediaKey.CUSTOM_CHANNEL_SOURCE
        when (if (customChannel) com.magstrem.core.model.VodEngine.STANDARD else choice.engine.collectAsStateWithLifecycle().value) {
            null -> Box(Modifier.fillMaxSize().background(Color.Black))
            com.magstrem.core.model.VodEngine.MPV -> MpvPlayerScreen(onExit, onUseStandard = { onSwitch(VodPlayerRoute(route.key, false, com.magstrem.core.model.VodEngine.STANDARD.name, route.source)) })
            com.magstrem.core.model.VodEngine.STANDARD -> VodPlayerScreen(onExit, onPlayWithMpv = { onSwitch(VodPlayerRoute(route.key, false, com.magstrem.core.model.VodEngine.MPV.name, route.source)) }, onMultiView = onMultiView.takeIf { !customChannel })
        }
    }
}

private enum class VodPanel { NONE, AUDIO, SUBTITLES, TIMING, SYNC, FIND }

fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Remote: OK toggles the controls (and pauses/plays when they are open), Left/Right seek 10 s and Rewind/
 * Fast-forward 30 s (Settings changes both), Play/Pause toggles, Back hides controls, then exits (position is saved).
 */
@Composable
fun VodPlayerScreen(onExit: () -> Unit, onPlayWithMpv: (() -> Unit)? = null, onMultiView: ((String, Long) -> Unit)? = null, viewModel: VodPlayerViewModel = hiltViewModel()) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val captionStatus by remember(controller) { controller?.captions?.status ?: kotlinx.coroutines.flow.MutableStateFlow(com.magstrem.core.player.CaptionEngine.Status.Off) }.collectAsStateWithLifecycle()
    val captionsOn = captionStatus !is com.magstrem.core.player.CaptionEngine.Status.Off
    val player by viewModel.playerState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(VodPanel.NONE) }
    var lastKey by remember { mutableLongStateOf(0L) }
    val rootFocus = remember { FocusRequester() }
    val controlsFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val mismatchFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }
    val failed = (ui.error ?: player.error) != null
    LaunchedEffect(failed) { if (failed) errorFocus.requestWhenReady() }
    val asking = ui.runtimeMismatch != null

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }
    LaunchedEffect(controls, lastKey, player.phase, panel) {
        if (controls && panel == VodPanel.NONE && player.phase == PlaybackPhase.PLAYING) { kotlinx.coroutines.delay(5_000); controls = false }
    }
    LaunchedEffect(controls, panel, asking) {
        if (asking) { controls = false; panel = VodPanel.NONE; mismatchFocus.requestWhenReady(); return@LaunchedEffect }
        runCatching { when { panel != VodPanel.NONE -> panelFocus.requestFocus(); controls -> controlsFocus.requestFocus(); else -> rootFocus.requestFocus() } }
    }

    LaunchedEffect(Unit) {
        viewModel.remoteActions.collect { a ->
            when (a) {
                com.magstrem.core.model.RemoteAction.PLAY_PAUSE -> { viewModel.togglePause(); controls = true }
                com.magstrem.core.model.RemoteAction.INFO -> { panel = VodPanel.NONE; controls = !controls }
                com.magstrem.core.model.RemoteAction.AUDIO_TRACK -> { controls = true; panel = VodPanel.AUDIO }
                com.magstrem.core.model.RemoteAction.SUBTITLES -> { controls = true; panel = VodPanel.SUBTITLES }
                com.magstrem.core.model.RemoteAction.PICTURE_MODE -> viewModel.cyclePictureMode()
                else -> Unit
            }
        }
    }

    // Back closes one layer at a time, on the key path ahead of navigation (see BackKey.kt).
    fun onBack(): Boolean {
        when {
            asking -> onExit()
            ui.nextCountdown != null -> viewModel.cancelAutoplay()
            panel == VodPanel.FIND || panel == VodPanel.TIMING -> panel = VodPanel.SUBTITLES
            panel != VodPanel.NONE -> panel = VodPanel.NONE
            controls -> controls = false
            else -> onExit()
        }
        return true
    }
    BackHandler { onBack() }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onBackKey(::onBack)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastKey = System.nanoTime()
                // The wrong-file question owns the remote until it is answered.
                if (asking) return@onPreviewKeyEvent false
                when (e.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { viewModel.togglePause(); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { viewModel.scrub(-skip.longMs); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { viewModel.scrub(skip.longMs); controls = true; true }
                    // While scrubbing, Left/Right keep moving the marker even though the controls are visible.
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (!controls || ui.scrubTargetMs != null) { viewModel.scrub(-skip.shortMs); controls = true; true } else false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (!controls || ui.scrubTargetMs != null) { viewModel.scrub(skip.shortMs); controls = true; true } else false
                    // A Skip intro / credits button on screen: OK skips (the controls are not woken for it).
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> when {
                        !controls && panel == VodPanel.NONE && ui.activeSkip != null && ui.nextCountdown == null -> { viewModel.skipSegment(); true }
                        !controls && panel == VodPanel.NONE -> { controls = true; true }
                        else -> false
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO ->
                        if (!controls && panel == VodPanel.NONE) { controls = true; true } else false
                    else -> false
                }
            }
            .focusRequester(rootFocus).focusable(),
    ) {
        controller?.let { PlayerVideoSurface(it.player, Modifier.fillMaxSize(), ui.subtitleStyle, pictureMode = ui.pictureMode) }
        DisplayModeEffect(player.video?.frameRate, ui.afr)
        com.magstrem.core.player.PipEligibleEffect(player.phase == PlaybackPhase.PLAYING || player.phase == PlaybackPhase.BUFFERING)
        // In a picture-in-picture window only the picture shows.
        if (com.magstrem.core.player.inPictureInPicture()) return@Box
        controller?.let { com.magstrem.core.player.CaptionOverlay(it, viewModel.captionDelayMs, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp)) }

        if (player.phase == PlaybackPhase.LOADING || player.phase == PlaybackPhase.BUFFERING || player.phase == PlaybackPhase.RECOVERING) {
            LoadingSpinner(Modifier.align(Alignment.Center))
        }
        (ui.error ?: player.error)?.let { err ->
            GlassPanel(Modifier.align(Alignment.Center).width(560.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Can't play this title", style = MaterialTheme.typography.headlineSmall)
                    Text(err, color = MagColors.TextSecondary)
                    // mpv decodes in software what the TV cannot (old codecs, unusual audio): worth a try.
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onPlayWithMpv != null) MagButton("Try with mpv", onPlayWithMpv, Modifier.focusRequester(errorFocus))
                        MagButton("Go back", onExit, if (onPlayWithMpv == null) Modifier.focusRequester(errorFocus) else Modifier)
                    }
                }
            }
        }

        ui.runtimeMismatch?.let { m ->
            val check = com.magstrem.core.playback.RuntimeCheck
            GlassPanel(Modifier.align(Alignment.Center).width(600.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("This may be the wrong file", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${ui.item?.displayTitle ?: "This title"} is listed at ${check.label(m.listedMs)}, but this file runs ${check.label(m.fileMs)}. " +
                            "A source sometimes serves a different title under the same name; it can also be an extended cut or a wrong listing.",
                        color = MagColors.TextSecondary,
                    )
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("Play it anyway", { viewModel.acceptRuntimeMismatch() }, Modifier.focusRequester(mismatchFocus))
                        MagButton("Go back", onExit)
                    }
                }
            }
        }

        AnimatedVisibility(controls && !asking, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            val item = ui.item
            val duration = ui.durationMs ?: item?.runtimeMs ?: 0
            Column(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.9f)))).padding(horizontal = 56.dp, vertical = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ui.channelLine?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.Sky) }
                item?.let {
                    if (it.seriesTitle != null) Text(it.seriesTitle!!, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
                    Text(it.displayTitle, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ui.scrubTargetMs?.let { target ->
                    val fraction = if (duration > 0) (target.toFloat() / duration).coerceIn(0f, 1f) else 0f
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val x = (maxWidth - 240.dp) * fraction
                        Column(Modifier.offset(x = x).width(240.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ui.preview?.let { bmp ->
                                Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.width(240.dp).height(135.dp).clip(RoundedCornerShape(3.dp)))
                            }
                            Text(formatTime(target), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                ProgressLine(if (duration > 0) ((ui.scrubTargetMs ?: ui.positionMs).toFloat() / duration) else 0f)
                Row(Modifier.fillMaxWidth()) {
                    Text(formatTime(ui.positionMs), style = MaterialTheme.typography.labelLarge)
                    Box(Modifier.weight(1f))
                    Text(if (duration > 0) "-" + formatTime((duration - ui.positionMs).coerceAtLeast(0)) else "", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
                }
                Row(Modifier.tvRow().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MagButton(if (player.phase == PlaybackPhase.PLAYING) "Pause" else "Play", { viewModel.togglePause() }, Modifier.focusRequester(controlsFocus))
                    MagButton("−" + com.magstrem.core.model.SkipSteps.label(skip.shortSeconds), { viewModel.seekBy(-skip.shortMs) })
                    MagButton("+" + com.magstrem.core.model.SkipSteps.label(skip.longSeconds), { viewModel.seekBy(skip.longMs) })
                    MagButton("Start over", { viewModel.restart() })
                    MagButton("Audio (${player.audioTracks.size})", { panel = VodPanel.AUDIO }, enabled = player.audioTracks.size > 1)
                    // Tracks, finding more, timing and AI captions all live behind one button.
                    MagButton(subtitlesLabel(player.textTracks.size, player.subtitlesEnabled, captionsOn), { panel = VodPanel.SUBTITLES })
                    MagButton("Speed ${PlaybackSpeeds.label(player.speed)}", { viewModel.cycleSpeed() })
                    MagButton(if (player.volumeBoostDb == 0) "Boost off" else "Boost +${player.volumeBoostDb} dB", { viewModel.cycleBoost() })
                    MagButton("Picture: ${ui.pictureMode.label}", { viewModel.cyclePictureMode() })
                    MagButton(if (player.audioDelayMs == 0) "Audio sync" else "Sync ${if (player.audioDelayMs > 0) "+" else "−"}${kotlin.math.abs(player.audioDelayMs)} ms", { panel = VodPanel.SYNC })
                    MagButton("Decoder: ${player.videoDecoder.label}", { viewModel.cycleVideoDecoder() })
                    if (ui.next != null) MagButton("Next episode", { viewModel.playNext() })
                    // Beside other windows (live channels, more films), from where it is now.
                    val item = ui.item
                    if (onMultiView != null && item != null && item.isPlayable) MagButton("MultiView", { onMultiView(item.key.encode(), controller?.positionMs ?: ui.positionMs) }, icon = com.magstrem.core.designsystem.MagIcons.MultiView)
                }
                com.magstrem.core.designsystem.StreamBadges(
                    player.video?.badges.orEmpty(), player.audioSummary, player.audioOutput,
                    audio = com.magstrem.core.player.AudioBadges.of(player.audioTracks),
                )
            }
        }

        if (panel == VodPanel.SYNC) {
            com.magstrem.core.designsystem.AudioSyncPanel(
                player.audioDelayMs, player.audioSummary, panelFocus, viewModel::adjustAudioDelay, Modifier.align(Alignment.CenterEnd),
            )
        } else if (panel == VodPanel.FIND) {
            val search by viewModel.subtitleSearch.collectAsStateWithLifecycle()
            FindSubtitlesPanel(search, viewModel.hasOpenSubtitlesKey, panelFocus, Modifier.align(Alignment.CenterEnd), viewModel::findSubtitles) { r ->
                viewModel.pickSubtitle(r)
            }
        } else if (panel == VodPanel.TIMING) {
            GlassPanel(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Subtitle timing", style = MaterialTheme.typography.titleLarge)
                    Text("Offset ${"%+.1f".format(player.subtitleOffsetMs / 1000.0)} s. Moves every subtitle track, without rebuffering", color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("−0.5 s", { viewModel.nudgeSubtitles(-500) }, Modifier.focusRequester(panelFocus))
                        MagButton("+0.5 s", { viewModel.nudgeSubtitles(500) })
                        MagButton("Reset", { viewModel.resetSubtitleTiming() })
                    }
                    Text("Sync by ear: press Heard it when you hear a line, then Saw it when its subtitle shows.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton(if (ui.heardAtMs == null) "Heard it" else "Heard ✓", { viewModel.markHeard() })
                        MagButton("Saw it", { viewModel.markSaw() }, enabled = ui.heardAtMs != null)
                    }
                    if (ui.canAutoSync) {
                        Text("Auto-sync lines the file up with the subtitle track inside the video.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                        MagButton("Auto-sync", { viewModel.autoSync() })
                    }
                }
            }
        } else if (panel == VodPanel.SUBTITLES) {
            SubtitlesPanel(
                player.textTracks, offSelected = !player.subtitlesEnabled, offsetMs = player.subtitleOffsetMs, captionsOn = captionsOn,
                focus = panelFocus, modifier = Modifier.align(Alignment.CenterEnd),
                onSelect = { o -> viewModel.selectSubtitle(o); panel = VodPanel.NONE },
                onFind = { panel = VodPanel.FIND; if (viewModel.hasOpenSubtitlesKey) viewModel.findSubtitles() },
                onTiming = { panel = VodPanel.TIMING },
                onCaptions = { viewModel.toggleCaptions(); panel = VodPanel.NONE },
            )
        } else if (panel != VodPanel.NONE) {
            Tracks(
                if (panel == VodPanel.AUDIO) player.audioTracks else player.textTracks,
                allowOff = panel == VodPanel.SUBTITLES, offSelected = !player.subtitlesEnabled, focus = panelFocus,
                modifier = Modifier.align(Alignment.CenterEnd),
            ) { o ->
                if (panel == VodPanel.AUDIO) o?.let(viewModel::selectAudio) else viewModel.selectSubtitle(o)
                panel = VodPanel.NONE
            }
        }

        ui.notice?.let { msg ->
            LaunchedEffect(msg) { kotlinx.coroutines.delay(5_000); viewModel.clearNotice() }
            GlassPanel(Modifier.align(Alignment.TopCenter).padding(32.dp).width(720.dp)) { Text(msg, style = MaterialTheme.typography.bodyLarge) }
        }

        // Skip intro / recap / credits, bottom right, while the playhead is in one (OK skips; with the controls up it
        // is a button among them).
        ui.activeSkip?.takeIf { panel == VodPanel.NONE && ui.nextCountdown == null }?.let { seg ->
            com.magstrem.core.designsystem.MagButton(
                if (controls) seg.kind.label else "${seg.kind.label} (OK)", { viewModel.skipSegment() },
                Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (controls) 200.dp else 72.dp),
            )
        }

        ui.nextCountdown?.let { s ->
            GlassPanel(Modifier.align(Alignment.BottomEnd).padding(48.dp).width(420.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Next episode in $s s", style = MaterialTheme.typography.titleMedium)
                    ui.next?.let { Text(it.displayTitle, color = MagColors.TextSecondary) }
                    Text("OK to play now. Back to cancel", style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                    MagButton("Play now", { viewModel.playNext() })
                }
            }
        }
    }
}

/** OpenSubtitles results for the title playing: language, the release each was timed for, downloads. OK adds it. */
@Composable
private fun FindSubtitlesPanel(
    search: VodPlayerViewModel.SubtitleSearch,
    hasKey: Boolean,
    focus: FocusRequester,
    modifier: Modifier,
    onSearch: (Boolean) -> Unit,
    onPick: (com.magstrem.core.data.subtitles.SubtitleResult) -> Unit,
) {
    GlassPanel(modifier.fillMaxHeight().width(560.dp).padding(vertical = 24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Find subtitles", style = MaterialTheme.typography.titleLarge)
            if (!hasKey) {
                Text("Add your OpenSubtitles API key in Settings → API keys to search opensubtitles.com.", color = MagColors.TextSecondary, modifier = Modifier.focusRequester(focus).focusable())
                return@Column
            }
            Text(
                "OpenSubtitles\u2003" + (if (search.languages.isEmpty()) "all languages" else search.languages.joinToString { it.uppercase() }),
                style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
            )
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MagButton(if (search.languages.isEmpty()) "My language" else "All languages", { onSearch(search.languages.isNotEmpty()) }, Modifier.then(if (search.results.isEmpty()) Modifier.focusRequester(focus) else Modifier))
            }
            when {
                search.loading -> Text("Searching…", color = MagColors.TextSecondary)
                search.error != null -> Text(search.error, color = MagColors.Warning)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(search.results, key = { it.fileId }) { r ->
                    ListItem(
                        selected = false, onClick = { onPick(r) }, enabled = search.fetching == null,
                        modifier = if (r == search.results.first()) Modifier.focusRequester(focus) else Modifier,
                        headlineContent = { Text("${r.language.uppercase()}\u2003${r.release}", maxLines = 1) },
                        supportingContent = {
                            Text(
                                listOfNotNull(
                                    "${r.downloads} downloads", r.fps?.let { "%.3f fps".format(it) }, "SDH".takeIf { r.hearingImpaired },
                                    "Trusted".takeIf { r.fromTrusted }, "Downloading…".takeIf { search.fetching == r.fileId },
                                ).metaLine(),
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
        }
    }
}

/** The Subtitles button's label: how many tracks, whether one shows, and whether AI captions are on. */
internal fun subtitlesLabel(tracks: Int, enabled: Boolean, captionsOn: Boolean): String =
    "Subtitles" + when {
        captionsOn -> "\u2003AI on"
        tracks > 0 && enabled -> "\u2003on"
        tracks > 0 -> " ($tracks)"
        else -> ""
    }

/**
 * Everything about subtitles in one panel: Off and the title's tracks (OK picks one and closes), then Find subtitles,
 * Subtitle timing (with tracks to time) and AI captions (OK turns them on or off and closes, so its message shows).
 */
@Composable
private fun SubtitlesPanel(
    tracks: List<TrackOption>, offSelected: Boolean, offsetMs: Long, captionsOn: Boolean, focus: FocusRequester, modifier: Modifier,
    onSelect: (TrackOption?) -> Unit, onFind: () -> Unit, onTiming: () -> Unit, onCaptions: () -> Unit,
) {
    GlassPanel(modifier.fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("Subtitles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 6.dp)) }
            item { ListItem(selected = offSelected, onClick = { onSelect(null) }, modifier = Modifier.focusRequester(focus), headlineContent = { Text("Off") }) }
            items(tracks) { o ->
                ListItem(
                    selected = o.isSelected, onClick = { onSelect(o) }, enabled = o.isSupported, headlineContent = { Text(o.label) },
                    supportingContent = if (!o.isSupported) ({ Text("Not supported on this device") }) else null,
                )
            }
            item { Text("More", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
            item {
                ListItem(selected = false, onClick = onFind, headlineContent = { Text("Find subtitles") }, supportingContent = { Text("Search OpenSubtitles for this title") })
            }
            if (tracks.isNotEmpty()) item {
                ListItem(
                    selected = false, onClick = onTiming, headlineContent = { Text("Subtitle timing") },
                    supportingContent = { Text(if (offsetMs == 0L) "In time. Move them earlier or later" else "Moved ${"%+.1f".format(offsetMs / 1000.0)} s") },
                )
            }
            item {
                ListItem(
                    selected = captionsOn, onClick = onCaptions, headlineContent = { Text(if (captionsOn) "AI captions on" else "AI captions") },
                    supportingContent = { Text(if (captionsOn) "OK turns them off" else "Captions made from the sound (Settings → Subtitles)") },
                )
            }
        }
    }
}

@Composable
private fun Tracks(options: List<TrackOption>, allowOff: Boolean, offSelected: Boolean, focus: FocusRequester, modifier: Modifier, onSelect: (TrackOption?) -> Unit) {
    GlassPanel(modifier.fillMaxHeight().width(420.dp).padding(vertical = 24.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (allowOff) item { ListItem(selected = offSelected, onClick = { onSelect(null) }, modifier = Modifier.focusRequester(focus), headlineContent = { Text("Off") }) }
            items(options) { o ->
                ListItem(
                    selected = o.isSelected, onClick = { onSelect(o) }, enabled = o.isSupported,
                    modifier = if (!allowOff && o == options.first()) Modifier.focusRequester(focus) else Modifier,
                    headlineContent = { Text(o.label) },
                )
            }
        }
    }
}
