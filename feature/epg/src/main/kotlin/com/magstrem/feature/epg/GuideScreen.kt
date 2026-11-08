package com.magstrem.feature.epg

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.Recording
import com.magstrem.core.model.RecordingState
import java.text.DateFormat
import java.util.Date

private val ROW_HEIGHT = 76.dp
private val CHANNEL_COLUMN = 260.dp

/**
 * TV guide grid. Remote: D-pad moves between programmes (Left at the start of the window leaves to the
 * navigation drawer, Up at the first row reaches the header), OK plays an airing programme or opens
 * details, Menu/Info opens details, Play/Pause jumps to now.
 */
@Composable
fun GuideScreen(onPlay: (Long) -> Unit, viewModel: GuideViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val gridFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var gridFocused by remember { mutableStateOf(false) }
    val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    BackHandler(enabled = s.details != null) { viewModel.hideDetails() }

    LaunchedEffect(s.loading, s.rows.isNotEmpty()) { if (!s.loading && s.rows.isNotEmpty()) runCatching { gridFocus.requestFocus() } }
    LaunchedEffect(s.details) { runCatching { if (s.details != null) detailsFocus.requestFocus() else if (!s.loading) gridFocus.requestFocus() } }
    // Keep the focused row on screen.
    LaunchedEffect(s.focusRow) {
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val last = visible.lastOrNull()?.index ?: 0
        if (s.focusRow < first + 1 || s.focusRow > last - 1) listState.scrollToItem((s.focusRow - 2).coerceAtLeast(0))
    }

    AmbientBackground {
        when {
            s.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            s.playlists.isEmpty() -> StateMessage("No playlists", "Add a playlist and a guide source in Settings.", Modifier.align(Alignment.Center))
            else -> Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 24.dp)) {
                GuideHeader(s, viewModel)
                TimeRuler(s.viewStart, timeFmt)
                if (s.rows.isEmpty()) {
                    StateMessage("No channels in this group", null)
                } else {
                    Box(Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = false,
                            modifier = Modifier
                                .fillMaxSize()
                                .focusRequester(gridFocus)
                                .onFocusChanged { gridFocused = it.isFocused }
                                .onKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                    when (e.key.nativeKeyCode) {
                                        KeyEvent.KEYCODE_DPAD_UP -> viewModel.moveVertical(-1)
                                        KeyEvent.KEYCODE_DPAD_DOWN -> viewModel.moveVertical(+1)
                                        KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { viewModel.moveVertical(-8); true }
                                        KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { viewModel.moveVertical(+8); true }
                                        KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.moveHorizontal(-1)
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.moveHorizontal(+1)
                                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { viewModel.jumpToNow(); true }
                                        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { viewModel.showDetails(); true }
                                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                            val slot = viewModel.focusedSlot()
                                            val now = System.currentTimeMillis()
                                            val row = s.rows.getOrNull(s.focusRow)
                                            if (row != null && (slot?.programme == null || slot.programme!!.isAiringAt(now))) onPlay(row.primary.id)
                                            else viewModel.showDetails()
                                            true
                                        }
                                        else -> false
                                    }
                                }
                                .focusable(),
                        ) {
                            itemsIndexed(s.rows, key = { _, lc -> lc.primary.id }) { index, lc ->
                                GuideRow(
                                    lc = lc,
                                    slots = GuideLayout.slots(s.programmes[lc.primary.remoteId].orEmpty(), s.from, s.to),
                                    loaded = s.programmes.containsKey(lc.primary.remoteId),
                                    viewStart = s.viewStart,
                                    focusedAnchor = if (index == s.focusRow && gridFocused) s.focusAnchor else null,
                                    reminderStarts = s.reminders.filter { it.remoteId == lc.primary.remoteId && it.playlistId == lc.primary.playlistId }.map { it.startMillis }.toSet(),
                                    recordStarts = s.recordings.filter { it.channelRemoteId == lc.primary.remoteId && it.playlistId == lc.primary.playlistId }.map { it.startMillis }.toSet(),
                                )
                            }
                        }
                        NowLine(s.viewStart)
                    }
                    FocusedSummary(viewModel.focusedSlot(), s.rows.getOrNull(s.focusRow), timeFmt)
                }
            }
        }
        s.details?.let { slot ->
            val row = s.rows.getOrNull(s.focusRow)
            if (row != null && slot.programme != null) {
                ProgrammeDetails(slot, row, viewModel.reminderFor(slot.programme!!, row.primary.remoteId) != null, detailsFocus, timeFmt,
                    recording = viewModel.recordingFor(slot.programme!!, row.primary.remoteId),
                    onWatch = { onPlay(row.primary.id) },
                    onReminder = { viewModel.toggleReminder(row, slot.programme!!) },
                    onRecord = { viewModel.toggleRecording(row, slot.programme!!) },
                    onRecordSeries = { viewModel.recordSeries(row, slot.programme!!) },
                    onClose = viewModel::hideDetails,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
        s.message?.let { msg ->
            LaunchedEffect(msg) { kotlinx.coroutines.delay(3_000); viewModel.clearMessage() }
            GlassPanel(Modifier.align(Alignment.TopCenter).padding(24.dp)) { Text(msg, color = MagColors.Warning) }
        }
    }
}

@Composable
private fun GuideHeader(s: GuideUiState, vm: GuideViewModel) {
    val dateFmt = remember { DateFormat.getDateInstance(DateFormat.FULL) }
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("TV Guide", style = MaterialTheme.typography.headlineMedium)
            Text(dateFmt.format(Date(s.viewStart)), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
        }
        if (s.playlists.size > 1) MagButton(s.playlists.firstOrNull { it.id == s.playlistId }?.name ?: "Playlist", vm::cyclePlaylist)
        MagButton("Group: " + (s.categories.firstOrNull { it.id == s.categoryId }?.name ?: "All"), vm::cycleCategory, enabled = s.categories.isNotEmpty())
        MagButton("Now", vm::jumpToNow)
    }
}

@Composable
private fun TimeRuler(viewStart: Long, fmt: DateFormat) {
    Row(Modifier.fillMaxWidth().height(32.dp)) {
        Box(Modifier.width(CHANNEL_COLUMN))
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / GuideViewModel.VIEW_SPAN
            var t = GuideLayout.floorToHalfHour(viewStart)
            while (t < viewStart + GuideViewModel.VIEW_SPAN) {
                if (t >= viewStart) {
                    Text(fmt.format(Date(t)), Modifier.offset(x = ((t - viewStart) * dpPerMs).dp), style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
                }
                t += GuideLayout.HALF_HOUR
            }
        }
    }
}

@Composable
private fun NowLine(viewStart: Long) {
    val now = System.currentTimeMillis()
    if (now < viewStart || now > viewStart + GuideViewModel.VIEW_SPAN) return
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(CHANNEL_COLUMN))
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val x = (maxWidth.value * (now - viewStart) / GuideViewModel.VIEW_SPAN).dp
            Box(Modifier.offset(x = x).width(2.dp).fillMaxHeight().background(MagColors.Live))
        }
    }
}

@Composable
private fun GuideRow(
    lc: LogicalChannel,
    slots: List<GuideSlot>,
    loaded: Boolean,
    viewStart: Long,
    focusedAnchor: Long?,
    reminderStarts: Set<Long>,
    recordStarts: Set<Long> = emptySet(),
) {
    val c = lc.primary
    val accent = LocalMagAccent.current.color
    val now = System.currentTimeMillis()
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(vertical = 3.dp)) {
        Row(
            Modifier.width(CHANNEL_COLUMN).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if (focusedAnchor != null) MagColors.SurfaceRaised else MagColors.Surface).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(c.number.toString(), Modifier.width(44.dp), style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
            ChannelLogo(c.logoUrl, c.name, size = 44.dp)
            Text(c.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(start = 4.dp).clip(RoundedCornerShape(10.dp))) {
            val dpPerMs = maxWidth.value / GuideViewModel.VIEW_SPAN
            val viewEnd = viewStart + GuideViewModel.VIEW_SPAN
            val focusedIndex = focusedAnchor?.let { GuideLayout.indexAt(slots, it) } ?: -1
            slots.forEachIndexed { i, slot ->
                if (slot.stop <= viewStart || slot.start >= viewEnd) return@forEachIndexed
                val x = ((maxOf(slot.start, viewStart) - viewStart) * dpPerMs).dp
                val w: Dp = ((minOf(slot.stop, viewEnd) - maxOf(slot.start, viewStart)) * dpPerMs).dp - 3.dp
                val focused = i == focusedIndex
                val airing = slot.programme?.isAiringAt(now) == true
                Box(
                    Modifier.offset(x = x).width(w.coerceAtLeast(2.dp)).fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                focused -> MagColors.SurfaceRaised
                                airing -> Color(0xFF1C2438)
                                else -> MagColors.Surface
                            },
                        )
                        .then(if (focused) Modifier.border(2.dp, accent, RoundedCornerShape(8.dp)) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    val p = slot.programme
                    Column {
                        Text(
                            p?.title ?: if (loaded) "No information" else "…",
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (p == null) MagColors.TextSecondary else MagColors.TextPrimary,
                        )
                        if (p != null && w > 120.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(p.startMillis)), style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                                if (p.startMillis in reminderStarts) Text("⏰", style = MaterialTheme.typography.labelMedium)
                                if (p.startMillis in recordStarts) Text("● REC", style = MaterialTheme.typography.labelMedium, color = MagColors.Live)
                                if (p.isLive) Text("LIVE", style = MaterialTheme.typography.labelMedium, color = MagColors.Live)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusedSummary(slot: GuideSlot?, row: LogicalChannel?, fmt: DateFormat) {
    val p = slot?.programme
    GlassPanel(Modifier.fillMaxWidth().height(110.dp).padding(vertical = 8.dp), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
        if (p == null) {
            Text(row?.primary?.name?.let { "$it — no programme information" } ?: "", color = MagColors.TextSecondary)
        } else {
            Column {
                Text(listOfNotNull(p.title, p.episodeNumber).joinToString("  ·  "), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${fmt.format(Date(p.startMillis))} – ${fmt.format(Date(p.stopMillis))} · ${row?.primary?.name.orEmpty()}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                p.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MagColors.TextSecondary) }
            }
        }
    }
}

@Composable
private fun ProgrammeDetails(
    slot: GuideSlot,
    row: LogicalChannel,
    hasReminder: Boolean,
    focus: FocusRequester,
    fmt: DateFormat,
    recording: Recording?,
    onWatch: () -> Unit,
    onReminder: () -> Unit,
    onRecord: () -> Unit,
    onRecordSeries: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val p = slot.programme ?: return
    val now = System.currentTimeMillis()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onReminder() }
    GlassPanel(modifier.fillMaxHeight().width(560.dp).padding(vertical = 24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(p.title, style = MaterialTheme.typography.headlineSmall)
            p.subTitle?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary) }
            Text(
                "${row.primary.name} · ${fmt.format(Date(p.startMillis))} – ${fmt.format(Date(p.stopMillis))}" + (p.episodeNumber?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.categories.take(3).forEach { Badge(it) }
                if (p.isNew) Badge("New")
                if (p.isLive) Badge("Live", color = MagColors.Live)
            }
            p.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 8, overflow = TextOverflow.Ellipsis) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                when {
                    p.isAiringAt(now) -> MagButton("Watch now", onWatch, Modifier.focusRequester(focus))
                    p.startMillis > now -> MagButton(if (hasReminder) "Cancel reminder" else "Remind me", {
                        val needsPermission = Build.VERSION.SDK_INT >= 33 && !hasReminder &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        // Reminders work in-app either way; the permission only adds a system notification.
                        if (needsPermission) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else onReminder()
                    }, Modifier.focusRequester(focus))
                    else -> MagButton("Watch channel", onWatch, Modifier.focusRequester(focus))
                }
                if (p.stopMillis > now) {
                    MagButton(
                        when (recording?.state) {
                            RecordingState.RECORDING -> "Stop recording"
                            RecordingState.SCHEDULED -> "Cancel recording"
                            else -> "Record"
                        },
                        onRecord,
                    )
                    if (recording == null) MagButton("Record series", onRecordSeries)
                }
                MagButton("Close", onClose)
            }
            recording?.let { Text(if (it.state == RecordingState.RECORDING) "● Recording now" else "● Recording scheduled", color = MagColors.Live, style = MaterialTheme.typography.labelLarge) }
        }
    }
}
