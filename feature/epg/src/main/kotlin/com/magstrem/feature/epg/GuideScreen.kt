package com.magstrem.feature.epg

import kotlinx.coroutines.launch
import com.magstrem.core.designsystem.GroupEntry
import com.magstrem.core.designsystem.GroupsPanel
import androidx.tv.material3.Icon
import com.magstrem.core.designsystem.MagMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import com.magstrem.core.designsystem.tvRowGroup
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.OutlineBadge
import com.magstrem.core.designsystem.ProgressLine
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.Recording
import com.magstrem.core.model.RecordingState
import com.magstrem.core.model.StreamQuality
import com.magstrem.core.player.PlayerVideoSurface
import java.text.DateFormat
import java.util.Date

private val ROW_HEIGHT = 36.dp
private val ROW_GAP = 3.dp
private val CHANNEL_COLUMN = 214.dp
private val CELL_SHAPE = RoundedCornerShape(5.dp)

/** True for programmes the guide marks as sport. */
internal fun EpgProgramme.isSport(): Boolean = categories.any { it.contains("sport", ignoreCase = true) }

/**
 * TV guide. The top third previews the focused channel (live video plus programme information); the grid
 * below is one focus target that handles the D-pad itself, so focus can never get lost between cells.
 * Remote: D-pad moves between programmes (Left at the start of the window goes to the menu, Up at the first
 * row reaches the filters), OK plays an airing programme or opens details, Menu/Info opens details,
 * Play/Pause jumps to now, CH+/CH- page through channels.
 */
@Composable
fun GuideScreen(onPlay: (Long) -> Unit, viewModel: GuideViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val gridFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var gridFocused by remember { mutableStateOf(false) }
    var groupsOpen by remember { mutableStateOf(false) }
    val rail = com.magstrem.core.designsystem.LocalRailFocus.current
    val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    // Full-screen playback must never compete with the preview for the provider's connection.
    val play: (Long) -> Unit = { id -> viewModel.stopPreview(); onPlay(id) }

    DisposableEffect(Unit) {
        viewModel.startPreview()
        onDispose { viewModel.stopPreview() }
    }
    BackHandler(enabled = s.details != null) { viewModel.hideDetails() }

    LaunchedEffect(s.loading, s.rows.isNotEmpty()) { if (!s.loading && s.rows.isNotEmpty()) gridFocus.requestWhenReady() }
    LaunchedEffect(s.details) { if (s.details != null) detailsFocus.requestWhenReady() else if (!s.loading && s.rows.isNotEmpty()) gridFocus.requestWhenReady() }
    // The focused row holds the third line and the list glides under it, so there is always a row or two of
    // context above and the eye does not have to chase the cursor down the screen.
    LaunchedEffect(s.focusRow) { listState.animateScrollToItem((s.focusRow - 2).coerceAtLeast(0)) }

    AmbientBackground {
        when {
            s.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            s.playlists.isEmpty() -> StateMessage("No playlists", "Add a playlist and a guide source in Sources & settings.", Modifier.align(Alignment.Center))
            else -> Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
                val row = s.rows.getOrNull(s.focusRow)
                PreviewPanel(
                    row = row,
                    programme = viewModel.focusedSlot()?.programme,
                    previewing = preview != null && s.previewChannelId == row?.primary?.id,
                    video = { preview?.let { c -> PlayerVideoSurface(c.player, Modifier.fillMaxSize()) } },
                    fmt = timeFmt,
                    filters = { FilterBar(s, viewModel) },
                )
                TimeHeader(s.viewStart, timeFmt)
                if (s.rows.isEmpty()) {
                    StateMessage("No channels", if (s.sportsOnly || s.hdOnly) "Nothing matches these filters." else "No channels in this group.")
                } else {
                    Box(Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = false,
                            verticalArrangement = Arrangement.spacedBy(ROW_GAP),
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
                                        // Left past the first programme opens the channel groups; Left again reaches the menu.
                                        KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.moveHorizontal(-1) || run { groupsOpen = true; true }
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.moveHorizontal(+1)
                                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { viewModel.jumpToNow(); true }
                                        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { viewModel.showDetails(); true }
                                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                            val slot = viewModel.focusedSlot()
                                            val now = System.currentTimeMillis()
                                            if (row != null && (slot?.programme == null || slot.programme!!.isAiringAt(now))) play(row.primary.id)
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
                                    rowFocused = index == s.focusRow && gridFocused,
                                    playing = preview != null && s.previewChannelId == lc.primary.id,
                                    focusedAnchor = if (index == s.focusRow && gridFocused) s.focusAnchor else null,
                                    reminderStarts = s.reminders.filter { it.remoteId == lc.primary.remoteId && it.playlistId == lc.primary.playlistId }.map { it.startMillis }.toSet(),
                                    recordStarts = s.recordings.filter { it.channelRemoteId == lc.primary.remoteId && it.playlistId == lc.primary.playlistId }.map { it.startMillis }.toSet(),
                                    timeFmt = timeFmt,
                                )
                            }
                        }
                        NowLine(s.viewStart)
                    }
                }
            }
        }
        GroupsPanel(
            open = groupsOpen,
            entries = buildList {
                if (s.playlists.size > 1) s.playlists.forEach { add(GroupEntry("pl${it.id}", it.name, selected = it.id == s.playlistId, section = "Playlists")) }
                val section = if (s.playlists.size > 1) "Groups" else null
                add(GroupEntry("all", "All channels", selected = s.categoryId == null, section = section))
                s.categories.forEach { add(GroupEntry("c${it.id}", it.name, it.channelCount, selected = it.id == s.categoryId, section = section)) }
            },
            onPick = { e ->
                when {
                    e.key == "all" -> viewModel.selectCategory(null)
                    e.key.startsWith("pl") -> viewModel.selectPlaylist(e.key.removePrefix("pl").toLong())
                    else -> viewModel.selectCategory(e.key.removePrefix("c").toLong())
                }
                groupsOpen = false
                scope.launch { gridFocus.requestWhenReady() }
            },
            onClose = { toRail ->
                groupsOpen = false
                scope.launch { if (toRail && rail != null) runCatching { rail.requestFocus() } else gridFocus.requestWhenReady() }
            },
        )
        s.details?.let { slot ->
            val row = s.rows.getOrNull(s.focusRow)
            if (row != null && slot.programme != null) {
                ProgrammeDetails(slot, row, viewModel.reminderFor(slot.programme!!, row.primary.remoteId) != null, detailsFocus, timeFmt,
                    recording = viewModel.recordingFor(slot.programme!!, row.primary.remoteId),
                    onWatch = { play(row.primary.id) },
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

/** Live picture of the focused channel next to what is on it; the filters sit under the description. */
@Composable
private fun PreviewPanel(row: LogicalChannel?, programme: EpgProgramme?, previewing: Boolean, video: @Composable () -> Unit, fmt: DateFormat, filters: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(176.dp).padding(start = 12.dp, end = 22.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(
            Modifier.width(300.dp).height(169.dp).clip(RoundedCornerShape(9.dp))
                .background(Brush.radialGradient(listOf(Color(0xFF1A2440), Color(0xFF0A0D16)), radius = 500f)),
        ) {
            if (row != null) ChannelLogo(row.primary.logoUrl, row.primary.name, Modifier.align(Alignment.Center), size = 46.dp)
            video()
            if (previewing) Row(
                Modifier.align(Alignment.BottomEnd).padding(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xBB000000)).padding(horizontal = 6.dp, vertical = 2.5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(MagColors.Live))
                Text("LIVE", style = MagType.Tag.copy(fontSize = 9.sp), color = Color.White)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 2.dp)) {
            // What is under the cursor fades in place as the cursor moves; the frame around it does not jump.
            Crossfade(targetState = row to programme, animationSpec = MagMotion.quick(), label = "info", modifier = Modifier.weight(1f)) { (r, p) -> ProgrammeInfo(r, p, fmt) }
            filters()
        }
    }
}

@Composable
private fun ProgrammeInfo(row: LogicalChannel?, programme: EpgProgramme?, fmt: DateFormat) {
    val now = System.currentTimeMillis()
    Column {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                programme?.title ?: row?.primary?.name ?: "", style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = MagColors.Text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp),
            )
            if (row?.primary?.isFavorite == true) Icon(MagIcons.Star, contentDescription = "Favourite", tint = MagColors.Amber, modifier = Modifier.padding(top = 4.dp).size(16.dp))
        }
        Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (programme != null) {
                Text("${fmt.format(Date(programme.startMillis))} – ${fmt.format(Date(programme.stopMillis))}", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute)
                when {
                    programme.isAiringAt(now) -> {
                        ProgressLine(programme.progressAt(now), Modifier.width(44.dp), color = Color.White, height = 2.5.dp)
                        Text("${((programme.stopMillis - now) / 60_000).coerceAtLeast(1)} min", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute)
                    }
                    programme.startMillis > now -> Text("in ${((programme.startMillis - now) / 60_000).coerceAtLeast(1)} min", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute)
                }
                if (programme.isSport() && programme.isAiringAt(now)) OutlineBadge("Live sport", color = MagColors.Live)
                if (programme.isNew) OutlineBadge("New")
                programme.episodeNumber?.let { OutlineBadge(it) }
            }
            if ((row?.primary?.catchupDays ?: 0) > 0) OutlineBadge("Catch-up", color = MagColors.Sky)
            row?.variants?.maxByOrNull { it.quality.rank }?.quality?.takeIf { it != StreamQuality.UNKNOWN }?.let { OutlineBadge(it.label) }
            Spacer(Modifier.weight(1f))
            Text(listOfNotNull(row?.primary?.name, row?.primary?.categoryName).joinToString("  ·  "), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Text, maxLines = 1)
        }
        Text(
            programme?.description ?: if (programme == null && row != null) "No guide information for this channel." else "",
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp, lineHeight = 18.sp), color = MagColors.Mute, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

@Composable
private fun FilterBar(s: GuideUiState, vm: GuideViewModel) {
    Row(Modifier.tvRowGroup().fillMaxWidth().padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        // The current group, and where to find the others: Left from the guide opens the list.
        val group = s.categories.firstOrNull { it.id == s.categoryId }?.name ?: "All channels"
        val playlist = s.playlists.takeIf { it.size > 1 }?.firstOrNull { it.id == s.playlistId }?.name
        Text("‹  " + listOfNotNull(playlist, group).joinToString(" · "), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute, maxLines = 1, modifier = Modifier.padding(end = 6.dp))
        MagChip("Now", selected = false, onClick = vm::jumpToNow)
        MagChip("Sports only", selected = s.sportsOnly, onClick = vm::toggleSportsOnly, icon = MagIcons.Sports)
        MagChip("HD", selected = s.hdOnly, onClick = vm::toggleHdOnly)
    }
}

@Composable
private fun TimeHeader(viewStart: Long, fmt: DateFormat) {
    val today = remember { java.text.SimpleDateFormat("EEE, MMM d", java.util.Locale.getDefault()) }
    val now = Date()
    Row(
        Modifier.fillMaxWidth().height(28.dp).drawBehind { drawRect(Color(0x18FFFFFF), topLeft = Offset(0f, size.height - 1f), size = androidx.compose.ui.geometry.Size(size.width, 1f)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${today.format(now)}, ${fmt.format(now)}", Modifier.width(CHANNEL_COLUMN).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = MagColors.Blue, maxLines = 1)
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / GuideViewModel.VIEW_SPAN
            var t = GuideLayout.floorToHalfHour(viewStart)
            while (t < viewStart + GuideViewModel.VIEW_SPAN) {
                if (t >= viewStart) Text(fmt.format(Date(t)), Modifier.align(Alignment.CenterStart).offset(x = ((t - viewStart) * dpPerMs).dp + 2.dp), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = MagColors.Mute)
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
            Box(Modifier.offset(x = x).width(1.dp).fillMaxHeight().background(MagColors.Blue.copy(alpha = 0.75f)))
            Box(Modifier.offset(x = x - 2.5.dp, y = (-3).dp).size(6.dp).clip(CircleShape).background(MagColors.Blue))
        }
    }
}

@Composable
private fun GuideRow(
    lc: LogicalChannel,
    slots: List<GuideSlot>,
    loaded: Boolean,
    viewStart: Long,
    rowFocused: Boolean,
    playing: Boolean,
    focusedAnchor: Long?,
    reminderStarts: Set<Long>,
    recordStarts: Set<Long>,
    timeFmt: DateFormat,
) {
    val c = lc.primary
    val now = System.currentTimeMillis()
    val accent by animateColorAsState(if (rowFocused) MagColors.Blue else MagColors.Text, MagMotion.quick(), label = "row")
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(Modifier.width(CHANNEL_COLUMN).fillMaxHeight().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.number.toString(), Modifier.width(34.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), color = accent, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            ChannelLogo(c.logoUrl, c.name, size = 24.dp)
            Spacer(Modifier.width(9.dp))
            Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                playing -> Icon(MagIcons.Play, contentDescription = "Playing in the preview", tint = MagColors.Blue, modifier = Modifier.size(12.dp))
                (c.catchupDays ?: 0) > 0 -> Icon(MagIcons.History, contentDescription = "Catch-up", tint = MagColors.Mute, modifier = Modifier.size(13.dp))
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / GuideViewModel.VIEW_SPAN
            val viewEnd = viewStart + GuideViewModel.VIEW_SPAN
            val focusedIndex = focusedAnchor?.let { GuideLayout.indexAt(slots, it) } ?: -1
            slots.forEachIndexed { i, slot ->
                if (slot.stop <= viewStart || slot.start >= viewEnd) return@forEachIndexed
                val x = ((maxOf(slot.start, viewStart) - viewStart) * dpPerMs).dp
                val w: Dp = ((minOf(slot.stop, viewEnd) - maxOf(slot.start, viewStart)) * dpPerMs).dp - 3.dp
                val focused = i == focusedIndex
                val p = slot.programme
                val airing = p?.isAiringAt(now) == true
                // The highlight fades from cell to cell instead of snapping.
                val ended = p != null && p.stopMillis <= now
                val fill by animateColorAsState(
                    when { focused -> MagColors.FocusFill; airing -> MagColors.S2; else -> MagColors.S1 }, MagMotion.quick(), label = "cell",
                )
                Row(
                    Modifier.offset(x = x).width(w.coerceAtLeast(2.dp)).fillMaxHeight().clip(CELL_SHAPE).background(fill)
                        .then(if (focused) Modifier.border(2.dp, MagColors.Sky, CELL_SHAPE) else Modifier)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (p != null && p.isSport() && airing) Box(Modifier.size(5.dp).clip(CircleShape).background(MagColors.Live))
                    Text(
                        p?.title ?: if (loaded) "No information" else "…",
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                        color = when { focused -> MagColors.FocusText; p == null || ended -> MagColors.Dim; else -> MagColors.Text },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (p != null && w > 60.dp) {
                        if (p.startMillis in reminderStarts) Text("⏰", fontSize = 9.5.sp)
                        if (p.startMillis in recordStarts) Text("● REC", style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp), color = MagColors.Live)
                    }
                }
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
    GlassPanel(modifier.fillMaxHeight().width(380.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(p.title, style = MaterialTheme.typography.headlineLarge)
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
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 6.dp)) {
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
