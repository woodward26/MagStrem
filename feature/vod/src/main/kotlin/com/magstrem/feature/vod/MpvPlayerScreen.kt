package com.magstrem.feature.vod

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.model.SkipSteps
import com.magstrem.core.model.metaLine
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.mpv.MpvTrack
import com.magstrem.core.mpv.MpvVideo
import com.magstrem.core.playback.PlaybackSpeeds
import com.magstrem.core.player.DisplayModeEffect

private enum class MpvPanel { NONE, AUDIO, SUBTITLES, TIMING, CHAPTERS, MORE }

/**
 * Films and episodes played by mpv. Remote: OK shows the controls (and pauses/plays from them), Left/Right
 * scrub 10 s, Rewind/Fast-forward 30 s (Settings changes both), Play/Pause toggles, Back hides the controls, then leaves (the position
 * is saved). [onUseStandard] reopens the title in the standard player.
 */
@Composable
fun MpvPlayerScreen(onExit: () -> Unit, onUseStandard: () -> Unit, viewModel: MpvPlayerViewModel = hiltViewModel()) {
    val player by viewModel.player.collectAsStateWithLifecycle()
    val st by viewModel.state.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val skip = com.magstrem.core.designsystem.LocalSkipSteps.current
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(MpvPanel.NONE) }
    var lastKey by remember { mutableLongStateOf(0L) }
    // The button the cursor goes back to when its panel closes; Play whenever the controls come up anew.
    var returnTo by remember { mutableStateOf("play") }
    val rootFocus = remember { FocusRequester() }
    val controlsFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }
    val failed = ui.error != null

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }
    LaunchedEffect(controls, lastKey, st.paused, panel) {
        if (controls && panel == MpvPanel.NONE && !st.paused && !failed) { kotlinx.coroutines.delay(5_000); controls = false }
    }
    LaunchedEffect(controls, panel, failed) {
        if (!controls) returnTo = "play"
        when {
            failed -> errorFocus.requestWhenReady()
            panel != MpvPanel.NONE -> panelFocus.requestWhenReady()
            controls -> controlsFocus.requestWhenReady()
            else -> rootFocus.requestWhenReady()
        }
    }
    LaunchedEffect(Unit) {
        viewModel.remoteActions.collect { a ->
            when (a) {
                com.magstrem.core.model.RemoteAction.PLAY_PAUSE -> { viewModel.togglePause(); controls = true }
                com.magstrem.core.model.RemoteAction.INFO -> { panel = MpvPanel.NONE; controls = !controls }
                com.magstrem.core.model.RemoteAction.AUDIO_TRACK -> { controls = true; panel = MpvPanel.AUDIO }
                com.magstrem.core.model.RemoteAction.SUBTITLES -> { controls = true; panel = MpvPanel.SUBTITLES }
                else -> Unit
            }
        }
    }

    // Back closes one layer at a time, on the key path ahead of navigation (see BackKey.kt).
    fun onBack(): Boolean {
        when {
            failed -> onExit()
            ui.nextCountdown != null -> viewModel.cancelAutoplay()
            panel == MpvPanel.TIMING -> panel = MpvPanel.MORE
            panel != MpvPanel.NONE -> panel = MpvPanel.NONE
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
                if (e.type != KeyEventType.KeyDown || failed) return@onPreviewKeyEvent false
                lastKey = System.nanoTime()
                when (e.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { viewModel.togglePause(); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { viewModel.scrub(-skip.longMs); controls = true; true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { viewModel.scrub(skip.longMs); controls = true; true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (!controls || ui.scrubTargetMs != null) { viewModel.scrub(-skip.shortMs); controls = true; true } else false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (!controls || ui.scrubTargetMs != null) { viewModel.scrub(skip.shortMs); controls = true; true } else false
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO ->
                        if (!controls && panel == MpvPanel.NONE) { controls = true; true } else false
                    else -> false
                }
            }
            .focusRequester(rootFocus).focusable(),
    ) {
        player?.let { MpvVideo(it, Modifier.fillMaxSize()) }
        DisplayModeEffect(st.frameRate, ui.afr)
        if (st.buffering && !failed) LoadingSpinner(Modifier.align(Alignment.Center))

        ui.error?.let { err ->
            GlassPanel(Modifier.align(Alignment.Center).width(600.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Can't play this with mpv", style = MaterialTheme.typography.headlineSmall)
                    Text(err, color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (ui.offerStandard) MagButton("Play with the standard player", onUseStandard, Modifier.focusRequester(errorFocus))
                        MagButton("Go back", onExit, if (ui.offerStandard) Modifier else Modifier.focusRequester(errorFocus))
                    }
                }
            }
        }

        AnimatedVisibility(controls && !failed, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            fun open(p: MpvPanel, from: String): () -> Unit = { returnTo = from; panel = p }
            FilmOverlay(
                ui.item, st.facts.badges(ui.release), st.chapters, st.positionMs, st.durationMs ?: ui.item?.runtimeMs ?: 0,
                listOfNotNull(
                    FilmButton("play", if (st.paused) MagIcons.Play else MagIcons.Pause, if (st.paused) "Play" else "Pause") { viewModel.togglePause() },
                    FilmButton("back", MagIcons.Back10, "Back " + SkipSteps.label(skip.shortSeconds)) { viewModel.seekBy(-skip.shortMs) },
                    FilmButton("ahead", MagIcons.Forward10, "Ahead " + SkipSteps.label(skip.longSeconds)) { viewModel.seekBy(skip.longMs) },
                    ui.next?.let { FilmButton("next", MagIcons.Next, "Next episode") { viewModel.playNext() } },
                    if (st.subtitleTracks.isEmpty() || !viewModel.enhanced) null
                    else FilmButton("subtitles", MagIcons.Subtitles, "Subtitles (${st.subtitleTracks.size})", open(MpvPanel.SUBTITLES, "subtitles")),
                    if (st.audioTracks.isEmpty()) null else FilmButton("audio", MagIcons.Speaker, audioLabel(st.audioTracks.size), open(MpvPanel.AUDIO, "audio")),
                    if (st.chapters.isEmpty()) null else FilmButton("chapters", MagIcons.Channels, "Chapters", open(MpvPanel.CHAPTERS, "chapters")),
                    FilmButton("more", MagIcons.ChevronRight, "More", open(MpvPanel.MORE, "more")),
                ),
                returnTo, controlsFocus, scrubTargetMs = ui.scrubTargetMs,
            )
        }

        when (panel) {
            MpvPanel.AUDIO, MpvPanel.SUBTITLES -> MpvTracksPanel(
                if (panel == MpvPanel.AUDIO) st.audioTracks else st.subtitleTracks, allowOff = panel == MpvPanel.SUBTITLES, focus = panelFocus,
                modifier = Modifier.align(Alignment.CenterEnd),
            ) { id ->
                if (panel == MpvPanel.AUDIO) id?.let(viewModel::selectAudio) else viewModel.selectSubtitle(id)
                panel = MpvPanel.NONE
            }
            MpvPanel.TIMING -> GlassPanel(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp).padding(vertical = 24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Timing", style = MaterialTheme.typography.titleLarge)
                    Text("Subtitles ${"%+.1f".format(st.subtitleDelayMs / 1000.0)} s", color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("−0.1 s", { viewModel.nudgeSubtitles(-100) }, Modifier.focusRequester(panelFocus))
                        MagButton("+0.1 s", { viewModel.nudgeSubtitles(100) })
                        MagButton("Reset", { viewModel.nudgeSubtitles(0) })
                    }
                    Text("Sound ${"%+d".format(st.audioDelayMs)} ms (positive: sound later)", color = MagColors.TextSecondary)
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("−50 ms", { viewModel.nudgeAudio(-50) })
                        MagButton("+50 ms", { viewModel.nudgeAudio(50) })
                        MagButton("Reset", { viewModel.nudgeAudio(0) })
                    }
                }
            }
            MpvPanel.CHAPTERS -> ChaptersPanel(st.chapters, st.positionMs, panelFocus, Modifier.align(Alignment.CenterEnd)) { viewModel.seekTo(it.startMs); panel = MpvPanel.NONE }
            MpvPanel.MORE -> MorePanel(
                listOf("Playing with mpv", st.hardware?.let { if (it) "decoded by the TV" else "decoded in software" }).metaLine(),
                listOfNotNull(
                    FilmOption("Start over", null) { viewModel.restart(); panel = MpvPanel.NONE },
                    FilmOption("Speed", PlaybackSpeeds.label(st.speed.toFloat())) { viewModel.cycleSpeed() },
                    FilmOption("Timing", null) { panel = MpvPanel.TIMING },
                    if (viewModel.enhanced) FilmOption("Deband", if (ui.settings.deband) "On" else "Off") { viewModel.toggleDeband() } else null,
                    if (viewModel.enhanced) FilmOption("Scaling", ui.settings.scaling.label) { viewModel.cycleScaling() } else null,
                    FilmOption("Play with the standard player", null, onUseStandard),
                ),
                panelFocus, Modifier.align(Alignment.CenterEnd),
            )
            MpvPanel.NONE -> Unit
        }

        ui.nextCountdown?.let { s ->
            GlassPanel(Modifier.align(Alignment.BottomEnd).padding(48.dp).width(420.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Next episode in $s s", style = MaterialTheme.typography.titleMedium)
                    ui.next?.let { Text(it.displayTitle, color = MagColors.TextSecondary) }
                    MagButton("Play now", { viewModel.playNext() })
                }
            }
        }
    }
}

@Composable
private fun MpvTracksPanel(tracks: List<MpvTrack>, allowOff: Boolean, focus: FocusRequester, modifier: Modifier, onSelect: (Int?) -> Unit) {
    GlassPanel(modifier.fillMaxHeight().width(440.dp).padding(vertical = 24.dp)) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (allowOff) item { ListItem(selected = tracks.none { it.selected }, onClick = { onSelect(null) }, modifier = Modifier.focusRequester(focus), headlineContent = { Text("Off") }) }
            items(tracks, key = { it.type + it.id }) { t ->
                ListItem(
                    selected = t.selected, onClick = { onSelect(t.id) },
                    modifier = if (!allowOff && t == tracks.first()) Modifier.focusRequester(focus) else Modifier,
                    headlineContent = { Text(t.label) },
                )
            }
        }
    }
}
