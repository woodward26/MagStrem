package com.magstrem.feature.epg

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.items
import com.magstrem.core.designsystem.hairlineDivider
import androidx.compose.ui.text.drawText
import com.magstrem.core.designsystem.Spacing
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.LocalMagFocused
import com.magstrem.core.designsystem.LiveBadge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.produceState
import kotlinx.coroutines.launch
import androidx.tv.material3.Icon
import com.magstrem.core.designsystem.MagMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.designsystem.TvTextField
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import com.magstrem.core.designsystem.onBackKey
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Size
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

private val CATEGORY_COLUMN = 224.dp

/** Sizes that follow the viewer's [com.magstrem.core.model.GuideLook]: row height, and a channel column just wide enough for what it shows. */
internal data class GuideGeometry(val rowHeight: Dp, val rowGap: Dp, val logoSize: Dp, val numberWidth: Dp, val channelColumn: Dp) {
    companion object {
        fun of(look: com.magstrem.core.model.GuideLook): GuideGeometry {
            val row = look.rowSize.heightDp.dp
            val scale = look.textSize.scale
            val logo = (row * 0.72f).coerceAtMost(42.dp)
            val number = (36 * scale).dp
            var width = 18.dp
            if (look.channelLogos) width += logo + 8.dp
            if (look.channelNumbers) width += number + 8.dp
            if (look.channelNames) width += (124 * scale).dp
            return GuideGeometry(row, if (row < 34.dp) 2.dp else 3.dp, logo, number, width.coerceAtLeast(64.dp))
        }
    }
}
/** The guide's measures for the rows inside it: rows read their height from here, not from a constant. */
internal val LocalGuideGeometry = androidx.compose.runtime.staticCompositionLocalOf { GuideGeometry.of(com.magstrem.core.model.GuideLook()) }

private val CELL_SHAPE = RoundedCornerShape(8.dp)

/** Group names that make the header a scoreboard. */
private val SPORTS_GROUP = Regex("(?i)sport|football|soccer|\\bnba\\b|\\bnfl\\b|\\bnhl\\b|\\bmlb\\b|\\bufc\\b|rugby|cricket|tennis|golf|boxing|racing|motorsport|\\bf1\\b|basketball|hockey|baseball")

/** Keys that move the cursor in the grid (and so fold the header). */
private val GRID_MOVES = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND)

/** How much the focused programme cell grows. */
private const val CELL_FOCUS_SCALE = 1.02f

/** The focus glow: three widening, fading bands (no blur, so no extra layer). */
private val GLOW_BANDS = listOf(2f to 0.30f, 5f to 0.14f, 9f to 0.06f)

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
fun GuideScreen(onPlay: (Long) -> Unit, onAssignGuide: (Long) -> Unit = {}, onCustomize: () -> Unit = {}, onPlayCatchup: (String) -> Unit = {}, onExit: (() -> Unit)? = null, onCatchupGuide: (Long) -> Unit = {}, onCustomTv: () -> Unit = {}, viewModel: GuideViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    // Marks per channel, rebuilt only when reminders or recordings change (not on every cursor move).
    val reminderIndex = remember(s.reminders) { s.reminders.groupBy({ it.playlistId to it.remoteId }, { it.startMillis }).mapValues { it.value.toSet() } }
    val recordIndex = remember(s.recordings) { s.recordings.groupBy({ it.playlistId to it.channelRemoteId }, { it.startMillis }).mapValues { it.value.toSet() } }
    val gridFrom = minOf(s.archiveFrom, s.from).takeIf { it > 0 } ?: s.from
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val liveBoard by viewModel.liveBoard.collectAsStateWithLifecycle()
    val sourcePanel by viewModel.sourcePanel.collectAsStateWithLifecycle()
    val searchPanel by viewModel.search.collectAsStateWithLifecycle()
    val locks by viewModel.locks.collectAsStateWithLifecycle()
    val refreshStatus by viewModel.refreshStatus.collectAsStateWithLifecycle()
    val gridFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var gridFocused by remember { mutableStateOf(false) }
    // The header's buttons (Info, favourite, record), reached with Up from the top of the grid.
    var headerFocused by remember { mutableStateOf(false) }
    val categoryFocus = remember { FocusRequester() }
    val categoryList = rememberLazyListState()
    val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val look = s.look
    val geometry = remember(look) { GuideGeometry.of(look) }
    // The groups column folds away while the viewer browses the grid and slides back with Left, so choosing a
    // group and reading the guide each get the room they need. "Always shown" keeps it open.
    var categoriesFocused by remember { mutableStateOf(false) }
    // Set by the first move inside the grid, cleared when the categories take the focus: the header folds as soon as
    // the viewer starts browsing the grid and opens again when they step back out of it.
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(categoriesFocused) { if (categoriesFocused) browsing = false }
    var opening by remember { mutableStateOf(false) }
    LaunchedEffect(categoriesFocused) { if (categoriesFocused) opening = false }
    val categoriesOpen = look.categories == com.magstrem.core.model.GuideCategoryMode.ALWAYS || categoriesFocused || opening
    // Kept as a State and read only where the column is measured: the fold then re-lays-out the guide on each
    // animation frame without recomposing the whole screen.
    val categoryWidth = androidx.compose.animation.core.animateDpAsState(if (categoriesOpen) CATEGORY_COLUMN else 0.dp, MagMotion.spring(), label = "groups")
    // Full-screen playback must never compete with the preview for the provider's connection.
    // OK on the channel in the preview hands that player over, still running.
    val play: (Long) -> Unit = { id -> viewModel.handOffPreview(id); onPlay(id) }

    DisposableEffect(Unit) {
        viewModel.startPreview()
        onDispose { viewModel.stopPreview() }
    }
    // The preview must not play on in the background (Home without picture-in-picture, or the window closed):
    // stopped with the app, back on the live edge when it returns.
    val suspended = remember { booleanArrayOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { preview?.let { it.suspendPlayback(); suspended[0] = true } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { if (suspended[0]) { suspended[0] = false; preview?.resumePlayback() } }
    // Home while the preview plays shrinks it into a corner window (when the viewer turned that on). The grid is
    // not composed while there: only the picture, and the guide comes back as it was, cursor included.
    com.magstrem.core.player.PipEligibleEffect(preview != null)
    val inPip = com.magstrem.core.player.inPictureInPicture()
    val wasPip = remember { booleanArrayOf(false) }
    LaunchedEffect(inPip) {
        if (inPip) wasPip[0] = true
        else if (wasPip[0]) { wasPip[0] = false; if (s.rows.isNotEmpty() && !categoriesFocused) gridFocus.requestWhenReady() }
    }
    if (inPip) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { preview?.let { c -> PlayerVideoSurface(c.player, Modifier.fillMaxSize()) } }
        return
    }
    fun focusCategories() {
        opening = true
        scope.launch { kotlinx.coroutines.delay(1_500); opening = false }
        scope.launch {
            categoryList.scrollToItem(selectedCategoryIndex(s))
            categoryFocus.requestWhenReady()
        }
    }
    // Back walks up the screen, one layer at a time, and is always consumed inside the guide until the categories:
    // panels and details close; from the archive the cursor returns to now; from the grid it moves to the categories;
    // only Back on the categories leaves the guide. Handled on the key path, before navigation.
    fun guideBack(): Boolean = when {
        sourcePanel != null -> { viewModel.closeSourcePanel(); scope.launch { gridFocus.requestWhenReady() }; true }
        searchPanel != null -> { viewModel.closeSearch(); scope.launch { gridFocus.requestWhenReady() }; true }
        s.details != null -> { viewModel.hideDetails(); true }
        headerFocused && s.rows.isNotEmpty() -> { scope.launch { gridFocus.requestWhenReady() }; true }
        gridFocused && viewModel.inArchive() -> { viewModel.jumpToNow(); true }
        gridFocused && s.rows.isNotEmpty() -> { focusCategories(); true }
        // On the categories Back leaves the guide, here and explicitly (not left to the back dispatcher, whose callback
        // order is not fixed).
        categoriesFocused && onExit != null -> { viewModel.commitCategoryPreview(); onExit(); true }
        else -> false
    }
    BackHandler(enabled = sourcePanel != null || searchPanel != null || s.details != null || ((gridFocused || headerFocused) && s.rows.isNotEmpty())) { guideBack() }

    // The grid takes focus when the guide opens and when the details panel closes. Never while the viewer is in
    // the group list: browsing past an empty group and on to a full one must not pull the cursor into the grid.
    // The first landing always goes to the grid, even when focus came in through the groups column beside it.
    var landed by remember { mutableStateOf(false) }
    LaunchedEffect(s.loading, s.rows.isNotEmpty()) {
        if (!s.loading && s.rows.isNotEmpty() && (!landed || !categoriesFocused)) { gridFocus.requestWhenReady(); landed = true }
    }
    LaunchedEffect(s.details) { if (s.details != null) detailsFocus.requestWhenReady() else if (!s.loading && s.rows.isNotEmpty() && !categoriesFocused) gridFocus.requestWhenReady() }
    // The focused row holds the third line and the list glides under it, so there is always a row or two of
    // context above and the eye does not have to chase the cursor down the screen.
    LaunchedEffect(s.focusRow) { listState.animateScrollToItem((s.focusRow - 2).coerceAtLeast(0)) }
    // A new group or filter is a new list: start it from its top. Rows are keyed by channel, so without this the list
    // would stay on whichever channel was first before (going back to All channels from News would open on CNN).
    LaunchedEffect(s.playlistId, s.categoryId, s.sportsOnly, s.hdOnly) { listState.scrollToItem((s.focusRow - 2).coerceAtLeast(0)) }

    AmbientBackground(Modifier.onBackKey(::guideBack)) {
        when {
            s.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            s.playlists.isEmpty() -> StateMessage("No playlists", "Add a playlist and a guide source in Sources & settings.", Modifier.align(Alignment.Center))
            // The grid stops short of the right and bottom edges (TV safe area); the backdrop still runs to the edge.
            // Three panes as glass panels: the groups down the left, the programme on the right above the grid.
            // The grid stops short of the right and bottom edges (TV safe area); the backdrop still runs to the edge.
            // Focus coming into the guide from the menu lands in the grid, not on the groups beside it.
            else -> Row(
                Modifier.fillMaxSize().padding(start = 10.dp, top = 12.dp, end = Spacing.SafeHorizontal, bottom = Spacing.SafeVertical)
                    .focusProperties { onEnter = { if (s.rows.isNotEmpty()) runCatching { gridFocus.requestFocus() } } }.focusGroup(),
            ) {
                CategoryColumn(
                    Modifier
                        .layout { measurable, constraints ->
                            val w = categoryWidth.value.roundToPx().coerceAtLeast(0)
                            val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                            layout(w, placeable.height) { placeable.place(0, 0) }
                        }
                        .clipToBounds().onFocusChanged { categoriesFocused = it.hasFocus },
                    s, categoryList, categoryFocus,
                    onPlaylist = { viewModel.selectPlaylist(it); scope.launch { gridFocus.requestWhenReady() } },
                    onCategory = { viewModel.chooseCategory(it); scope.launch { gridFocus.requestWhenReady() } },
                    onCategoryFocused = viewModel::previewCategory,
                    onSportsOnly = viewModel::toggleSportsOnly,
                    onHdOnly = viewModel::toggleHdOnly,
                    // Right before the pause on a group is over still opens that group, not the one before.
                    onRight = { viewModel.commitCategoryPreview(); scope.launch { gridFocus.requestWhenReady() } },
                    onCustomize = onCustomize,
                    onSearch = viewModel::openSearch,
                    onCatchupGuide = { viewModel.stopPreview(); onCatchupGuide(-1) },
                    onCustomTv = { viewModel.stopPreview(); onCustomTv() },
                )
                Column(Modifier.weight(1f)) {
                val row = s.rows.getOrNull(s.focusRow)
                // A sports group (or the Live sport filter) turns the header into a scoreboard beside the programme.
                val sportsContext = s.sportsOnly || SPORTS_GROUP.containsMatchIn(s.categories.firstOrNull { it.id == s.categoryId }?.name.orEmpty())
                val upcoming by viewModel.upcomingGames.collectAsStateWithLifecycle()
                LaunchedEffect(sportsContext) { if (sportsContext) viewModel.loadUpcomingGames() }
                val sportsHeader = if (!sportsContext) null else remember(liveBoard, s.rows, upcoming) {
                    val names = s.rows.flatMap { lc -> lc.variants.map { it.id to lc.primary.name } }.toMap()
                    SportsHeader(liveBoard.byChannel.entries.mapNotNull { (id, f) -> names[id]?.let { f to it } }.distinctBy { it.first.id }, upcoming)
                }
                // The header folds down to its title line once the viewer moves in the grid (or it scrolls), leaving the rows the room.
                val scrolled by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 } }
                val collapsed = scrolled || s.focusRow >= 2 || (gridFocused && browsing)
                when (look.header) {
                    com.magstrem.core.model.GuideHeaderMode.FULL -> GuideHeader(
                        collapsed = collapsed,
                        row = row,
                        // A placeholder block is not a programme: the header shows the channel alone (no "live", no countdown).
                        programme = viewModel.focusedSlot()?.programme?.takeUnless { it.synthetic },
                        previewing = preview != null && s.previewChannelId == row?.primary?.id,
                        video = { preview?.let { c -> PlayerVideoSurface(c.player, Modifier.fillMaxSize()) } },
                        fmt = timeFmt,
                        sports = sportsHeader,
                        actions = row?.let { r -> @Composable {
                            val p = viewModel.focusedSlot()?.programme?.takeUnless { it.synthetic }
                            HeaderActions(
                                favorite = r.primary.isFavorite,
                                recording = p?.let { viewModel.recordingFor(it, r.primary.remoteId) } != null,
                                canRecord = p != null && p.stopMillis > System.currentTimeMillis(),
                                onInfo = viewModel::showDetails,
                                onFavorite = { viewModel.toggleFavorite(r) },
                                onRecord = { p?.let { viewModel.toggleRecording(r, it) } },
                            )
                        } },
                        onActionsFocused = { headerFocused = it },
                    )
                    com.magstrem.core.model.GuideHeaderMode.COMPACT -> CompactHeader(row, viewModel.focusedSlot()?.programme?.takeUnless { it.synthetic }, timeFmt, look.clock)
                    com.magstrem.core.model.GuideHeaderMode.OFF -> Unit
                }
                // The grid's glass panel: the date and time ruler, then the channels.
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MagColors.Glass).border(1.dp, MagColors.Line, RoundedCornerShape(16.dp)).padding(top = 4.dp, end = 6.dp, bottom = 4.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        if (s.fallbackActive) FallbackStrip(s.guideProblem, onSource = viewModel::openSourcePanel)
                        else s.staleNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Amber, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
                        TimeHeader(
                            s.viewStart, s.span, timeFmt, geometry, onNow = viewModel::jumpToNow,
                            // While the groups are folded away, the group shown is named here, with the way back.
                            group = if (categoriesOpen) null else "‹ " + (s.categories.firstOrNull { it.id == s.categoryId }?.name ?: "All channels"),
                        )
                        if (s.rows.isEmpty()) {
                            StateMessage("No channels", if (s.sportsOnly || s.hdOnly) "Nothing matches these filters." else "No channels in this group.")
                        } else {
                            Box(Modifier.weight(1f)) {
                                HalfHourLines(s.viewStart, s.span, geometry)
                                LazyColumn(
                                    state = listState,
                                    userScrollEnabled = false,
                                    verticalArrangement = Arrangement.spacedBy(geometry.rowGap),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .focusRequester(gridFocus)
                                        .onFocusChanged { gridFocused = it.isFocused }
                                        .onKeyEvent { e ->
                                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                            if (e.key.nativeKeyCode in GRID_MOVES) browsing = true
                                            when (e.key.nativeKeyCode) {
                                                KeyEvent.KEYCODE_DPAD_UP -> viewModel.moveVertical(-1)
                                                KeyEvent.KEYCODE_DPAD_DOWN -> viewModel.moveVertical(+1)
                                                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { viewModel.moveVertical(-8); true }
                                                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { viewModel.moveVertical(+8); true }
                                                // Left from the programme on now (never back through a catch-up archive) goes to the
                                                // categories, on the one shown; Left again reaches the menu.
                                                KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.moveHorizontal(-1) || run { focusCategories(); true }
                                                // The archive of a catch-up channel: one programme back per press.
                                                KeyEvent.KEYCODE_MEDIA_REWIND -> { viewModel.browseArchive(); true }
                                                KeyEvent.KEYCODE_DPAD_RIGHT -> viewModel.moveHorizontal(+1)
                                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { viewModel.jumpToNow(); true }
                                                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { viewModel.showDetails(); true }
                                                // The remote's record button records the programme under the cursor, or stops it.
                                                KeyEvent.KEYCODE_MEDIA_RECORD -> {
                                                    val p = viewModel.focusedSlot()?.programme
                                                    if (row != null && p != null && p.stopMillis > System.currentTimeMillis()) viewModel.toggleRecording(row, p)
                                                    true
                                                }
                                                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                                    val slot = viewModel.focusedSlot()
                                                    val now = System.currentTimeMillis()
                                                    val p = slot?.programme
                                                    // A programme that has ended plays from the channel's archive, when it has one.
                                                    val catchup = if (row != null && p != null && p.stopMillis <= now) s.catchupKey(row, p) else null
                                                    when {
                                                        catchup != null -> { viewModel.stopPreview(); onPlayCatchup(catchup) }
                                                        row != null && (p == null || p.isAiringAt(now)) -> play(row.primary.id)
                                                        else -> {
                                                            // An aired programme the archive does not reach: say why, then show its details.
                                                            if (row != null && p != null && p.stopMillis <= now) s.archiveProblem(row, p)?.let(viewModel::showMessage)
                                                            viewModel.showDetails()
                                                        }
                                                    }
                                                    true
                                                }
                                                else -> false
                                            }
                                        }
                                        .focusable(),
                                ) {
                                    itemsIndexed(s.rows, key = { _, lc -> lc.primary.id }, contentType = { _, _ -> "guideRow" }) { index, lc ->
                                        // Every D-pad step makes a new screen state. The row's slots and marks are worked out
                                        // again only when its programmes, the window or the marks change, so the rows the
                                        // cursor did not touch take the same values and skip recomposition.
                                        val programmes = s.programmes[lc.primary.remoteId]
                                        val slots = remember(programmes, gridFrom, s.to) { GuideLayout.slots(programmes.orEmpty(), gridFrom, s.to) }
                                        val rowKey = lc.primary.playlistId to lc.primary.remoteId
                                        androidx.compose.runtime.CompositionLocalProvider(LocalGuideGeometry provides geometry) {
                                        GuideRow(
                                            lc = lc,
                                            // Drawn from the earliest time shown, so channels without an archive show their past
                                            // greyed out while a catch-up row is browsed back; the cursor still stops at [rowFrom].
                                            slots = slots,
                                            loaded = s.programmes.containsKey(lc.primary.remoteId),
                                            viewStart = s.viewStart,
                                            rowFocused = index == s.focusRow && gridFocused,
                                            playing = preview != null && s.previewChannelId == lc.primary.id,
                                            focusedAnchor = if (index == s.focusRow && gridFocused) s.focusAnchor else null,
                                            game = lc.variants.firstNotNullOfOrNull { liveBoard.byChannel[it.id] },
                                            reminderStarts = reminderIndex[rowKey] ?: emptySet(),
                                            recordStarts = recordIndex[rowKey] ?: emptySet(),
                                            timeFmt = timeFmt,
                                            span = s.span,
                                            look = look,
                                            geometry = geometry,
                                            locked = locks.isLocked(lc.primary),
                                        )
                                        }
                                    }
                                }
                                if (look.nowLine) NowLine(s.viewStart, s.span, geometry)
                            }
                        }
                    }
                }
                }
            }
        }
        s.details?.let { slot ->
            val row = s.rows.getOrNull(s.focusRow)
            if (row != null) {
                val p = slot.programme
                val lockAction = if (locks.canLock) (if (locks.isMarked(row.primary)) "Unlock channel" else "Lock channel") to { viewModel.toggleChannelLock(row); Unit } else null
                androidx.compose.runtime.CompositionLocalProvider(LocalChannelLock provides lockAction) {
                ProgrammeDetails(slot, row, p != null && viewModel.reminderFor(p, row.primary.remoteId) != null, detailsFocus, timeFmt,
                    recording = p?.let { viewModel.recordingFor(it, row.primary.remoteId) },
                    onWatch = { play(row.primary.id) },
                    // From the start: an aired programme, or the one on now, from the channel's archive.
                    onFromStart = p?.let { prog -> s.catchupKey(row, prog) }?.let { key -> { viewModel.stopPreview(); onPlayCatchup(key) } },
                    onReminder = { p?.let { viewModel.toggleReminder(row, it) } },
                    onRecord = { p?.let { viewModel.toggleRecording(row, it) } },
                    onRecordSeries = { p?.let { viewModel.recordSeries(row, it) } },
                    onFavorite = { viewModel.toggleFavorite(row) },
                    onHide = { viewModel.hideChannel(row) },
                    onAssignGuide = { viewModel.hideDetails(); onAssignGuide(row.primary.id) },
                    onClose = viewModel::hideDetails,
                    // Catch-up: the way into the archive (Left from the grid no longer walks into it).
                    onEarlier = if ((row.primary.catchupDays ?: 0) > 0 && (p == null || p.stopMillis > System.currentTimeMillis())) ({ viewModel.browseArchive(); Unit }) else null,
                    // The three-pane catch-up guide, on this channel.
                    onCatchupGuide = if ((listOf(row.primary) + row.variants).any { (it.catchupDays ?: 0) > 0 }) ({ viewModel.hideDetails(); viewModel.stopPreview(); onCatchupGuide(row.primary.id) }) else null,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    onGuideSource = { viewModel.hideDetails(); viewModel.openSourcePanel() },
                )
                }
            }
        }
        if (locks.pinForGroup != null) {
            com.magstrem.core.designsystem.BackLayer(onBack = viewModel::cancelGroupPin)
            com.magstrem.core.designsystem.PinPad(
                title = "This group is locked",
                message = "Enter the main profile's PIN. Locked groups stay open until MagStrem is restarted.",
                onSubmit = viewModel::submitGroupPin, onCancel = viewModel::cancelGroupPin,
                modifier = Modifier.align(Alignment.Center), error = locks.pinError,
            )
        }
        s.message?.let { msg ->
            LaunchedEffect(msg) { kotlinx.coroutines.delay(3_000); viewModel.clearMessage() }
            GlassPanel(Modifier.align(Alignment.TopCenter).padding(24.dp)) { Text(msg, color = MagColors.Warning) }
        }
        searchPanel?.let { ui ->
            GuideSearchPanel(
                ui, onQuery = viewModel::setSearchQuery,
                onPick = { hit -> viewModel.goToProgramme(hit); scope.launch { gridFocus.requestWhenReady() } },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        sourcePanel?.let { ui ->
            GuideSourcePanel(
                ui, refreshStatus,
                onTest = viewModel::testSource, onToggle = viewModel::toggleSource, onDraft = viewModel::setUrlDraft,
                onUse = viewModel::useDraftUrl, onRefresh = viewModel::refreshGuideNow,
                onClose = { viewModel.closeSourcePanel(); scope.launch { gridFocus.requestWhenReady() } },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * Programme search inside the guide: type part of a title, pick a result, and the grid moves to that channel at
 * that time. Upcoming programmes only (what the guide can show); Back closes it.
 */
@Composable
private fun GuideSearchPanel(ui: GuideSearchUi, onQuery: (String) -> Unit, onPick: (com.magstrem.core.model.ProgrammeHit) -> Unit, modifier: Modifier) {
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestWhenReady() }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    GlassPanel(modifier.fillMaxHeight().width(520.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "head") {
                Text("Find a programme", style = MaterialTheme.typography.headlineSmall)
                com.magstrem.core.designsystem.TvTextField(
                    ui.query, onQuery, "Part of the title", Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(field),
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                )
            }
            item(key = "state") {
                val note = when {
                    ui.query.trim().length < 2 -> "Type at least two letters."
                    ui.searching -> "Searching…"
                    ui.hits.isEmpty() -> "Nothing coming up with that in the title."
                    else -> null
                }
                if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            }
            items(ui.hits, key = { "${it.channelId}-${it.programme.startMillis}" }) { hit ->
                com.magstrem.core.designsystem.SettingRow(
                    hit.programme.title, null, { onPick(hit) },
                    subtitle = "${hit.channelName} · ${fmt.format(java.util.Date(hit.programme.startMillis))}",
                )
            }
        }
    }
}

/**
 * Shown above the grid while some rows show placeholder blocks: says so quietly, with the reason when the
 * playlist's guide itself is the problem, and one button to the guide source.
 */
@Composable
private fun FallbackStrip(problem: String?, onSource: () -> Unit) {
    // A slim translucent pill above the grid, not a banner: OK on it opens the guide source panel.
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 18.dp, top = 2.dp, bottom = 6.dp)) {
        MagFocusSurface(
            onClick = onSource, shape = RoundedCornerShape(50), border = null, focusedScale = 1.03f,
            container = MagColors.Warning.copy(alpha = 0.14f), modifier = Modifier.height(32.dp),
        ) {
            Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val focused = LocalMagFocused.current
                Text("⚠", style = MaterialTheme.typography.labelLarge, color = if (focused) MagColors.FocusText else MagColors.Warning)
                Text(
                    "Placeholder guide" + (problem?.let { " · $it" } ?: "") + " · Check guide source",
                    style = MaterialTheme.typography.labelLarge, color = if (focused) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The playlist's guide sources without leaving the guide: what each delivered or why it failed, a test of each,
 * a new guide address (tested before it is saved), and "Update guide now".
 */
@Composable
private fun GuideSourcePanel(
    ui: GuideSourceUi,
    refreshStatus: String?,
    onTest: (Long) -> Unit,
    onToggle: (Long, Boolean) -> Unit,
    onDraft: (String) -> Unit,
    onUse: () -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    GlassPanel(modifier.fillMaxHeight().width(520.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Guide source", style = MaterialTheme.typography.headlineSmall)
                Text(ui.playlistName.ifEmpty { "This playlist" }, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            }
            if (ui.sources.isEmpty()) item {
                Text("This playlist has no guide address. Enter one below (the provider usually gives an XMLTV address).", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
            }
            items(ui.sources, key = { it.id }) { src ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MagColors.S1).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(src.name + if (src.enabled) "" else " (off)", style = MaterialTheme.typography.titleMedium)
                    Text(src.url, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val status = when {
                        src.lastError != null -> "Failed: ${src.lastError}"
                        src.lastRefreshedAt == null -> "Not downloaded yet"
                        else -> "Updated ${fmt.format(Date(src.lastRefreshedAt!!))} · ${"%,d".format(src.programmes ?: 0)} programmes" +
                            (src.playlistChannels?.let { total -> " · ${src.matchedChannels ?: 0} of $total channels matched" } ?: "")
                    }
                    Text(status, style = MaterialTheme.typography.bodyMedium, color = if (src.lastError != null) MagColors.Warning else MagColors.TextSecondary)
                    ui.results[src.id]?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) }
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MagButton("Test", { onTest(src.id) }, compact = true)
                        MagButton(if (src.enabled) "Turn off" else "Turn on", { onToggle(src.id, !src.enabled) }, compact = true)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvTextField(ui.urlDraft, onDraft, "New guide address (XMLTV)", Modifier.fillMaxWidth(), placeholder = "http://…/epg.xml.gz")
                    ui.urlResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
                    refreshStatus?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) }
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MagButton("Test and use", onUse, enabled = !ui.busy && ui.urlDraft.isNotBlank())
                        MagButton("Update guide now", onRefresh, Modifier.focusRequester(first))
                        MagButton("Close", onClose)
                    }
                }
            }
        }
    }
}

/** What the header of a sports group shows beside the programme: games on now on the viewer's channels, and next ones. */
private data class SportsHeader(val live: List<Pair<com.magstrem.core.model.Fixture, String>>, val upcoming: List<com.magstrem.core.model.Fixture>)

/**
 * The guide's header, after a cinematic TV look: the live picture in a rounded 16:9 window on the left (the
 * programme's artwork while no preview plays, else the channel's logo), and a glass card with what is under the
 * cursor. In a sports group the card also carries the scores of the games on now and the next kick-offs.
 * It folds to the card's title line once the viewer browses the grid, so the grid keeps its rows; the fold is read
 * in the layout and graphics layers, so it animates without recomposing.
 */
@Composable
private fun GuideHeader(
    collapsed: Boolean, row: LogicalChannel?, programme: EpgProgramme?, previewing: Boolean, video: @Composable () -> Unit,
    fmt: DateFormat, sports: SportsHeader? = null,
    actions: (@Composable () -> Unit)? = null,
    onActionsFocused: (Boolean) -> Unit = {},
) {
    // 0 = open (picture, card), 1 = folded (64 dp: the card's title line).
    val fold = androidx.compose.animation.core.animateFloatAsState(if (collapsed) 1f else 0f, MagMotion.standard(), label = "fold")
    val now = System.currentTimeMillis()
    val airing = programme?.isAiringAt(now) == true
    Box(
        Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
            val h = (HEADER_OPEN + (HEADER_FOLDED - HEADER_OPEN) * fold.value).roundToPx()
            val placeable = m.measure(c.copy(minHeight = HEADER_OPEN.roundToPx(), maxHeight = HEADER_OPEN.roundToPx()))
            layout(placeable.width, h) { placeable.place(0, 0) }
        },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 12.dp, bottom = 12.dp)) {
            // ---- The live preview: its width folds away with the header, handing the room to the card. ----
            Box(
                Modifier.fillMaxHeight().clipToBounds().layout { m, c ->
                    val h = c.maxHeight
                    // 16:9 at the header's height, but never more than ~42% of it: the card beside needs the room.
                    val full = minOf(h * 16 / 9, (c.maxWidth * 0.42f).toInt())
                    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(full, h))
                    val w = ((full + 16.dp.roundToPx()) * (1f - fold.value)).toInt()
                    layout(w, h) { p.place(0, 0) }
                }.graphicsLayer { alpha = 1f - fold.value },
            ) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(MagColors.S2).border(1.dp, MagColors.Line, RoundedCornerShape(14.dp))) {
                    Crossfade(programme?.iconUrl, animationSpec = MagMotion.standard(), label = "art") { key ->
                        if (key != null) AsyncImage(model = key, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else if (!previewing && row != null) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(MagColors.Sky.copy(alpha = 0.16f), Color.Transparent)))) {
                            ChannelLogo(row.primary.logoUrl, row.primary.name, Modifier.align(Alignment.Center), size = 64.dp, alternates = row.logoAlternates)
                        }
                    }
                    video()
                    if (airing) LiveBadge(Modifier.align(Alignment.TopStart).padding(10.dp))
                }
            }
            // ---- The glass card ----
            Row(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(MagColors.Glass).border(1.dp, MagColors.Line, RoundedCornerShape(16.dp)),
            ) {
                Column(Modifier.weight(if (sports != null) 0.46f else 1f)) {
                    Crossfade(targetState = row to programme, animationSpec = MagMotion.quick(), label = "info", modifier = Modifier.weight(1f)) { (r, p) -> HeaderInfo(r, p, fmt, fold) }
                    // Info, favourite and record for what the cursor is on; not reachable while the header is folded.
                    if (actions != null) Box(
                        Modifier.padding(start = 16.dp, bottom = 12.dp).graphicsLayer { alpha = 1f - fold.value }
                            .focusProperties { canFocus = !collapsed }.onFocusChanged { onActionsFocused(it.hasFocus) },
                    ) { actions() }
                }
                if (sports != null) {
                    Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 14.dp).background(MagColors.Line))
                    SportsPanel(sports, fmt, Modifier.weight(0.54f).fillMaxHeight().graphicsLayer { alpha = 1f - fold.value })
                }
            }
        }
    }
}

/** Scores of the games on now (on the viewer's channels) and the next kick-offs, for a sports group. */
@Composable
private fun SportsPanel(s: SportsHeader, fmt: DateFormat, modifier: Modifier) {
    Column(modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val liveRows = if (s.upcoming.isEmpty()) 3 else 2
        Text("LIVE NOW", style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Live)
        if (s.live.isEmpty()) Text("No games on your channels right now", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1)
        s.live.take(liveRows).forEach { (game, channel) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.magstrem.core.designsystem.LiveScorePill(game, logos = true)
                Text(channel, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (s.upcoming.isNotEmpty()) {
            Text("UP NEXT", style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Sky, modifier = Modifier.padding(top = 4.dp))
            s.upcoming.take(2).forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fmt.format(Date(f.startMillis)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.Sky, modifier = Modifier.width(78.dp))
                    Text("${f.home.name} v ${f.away.name}", style = MaterialTheme.typography.bodyMedium, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(f.league.name, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, maxLines = 1)
                }
            }
        }
    }
}

/** The header card's buttons: details, favourite and record for the programme under the cursor. */
@Composable
private fun HeaderActions(favorite: Boolean, recording: Boolean, canRecord: Boolean, onInfo: () -> Unit, onFavorite: () -> Unit, onRecord: () -> Unit) {
    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MagButton("Info", onInfo, icon = MagIcons.Info, compact = true)
        MagButton(if (favorite) "Favourite" else "Favourite +", onFavorite, icon = if (favorite) MagIcons.Heart else MagIcons.Star, compact = true)
        if (canRecord || recording) MagButton(if (recording) "Stop" else "Record", onRecord, icon = MagIcons.Recordings, compact = true)
    }
}

/** One line instead of the picture and description: what is under the cursor, its channel and times. */
@Composable
private fun CompactHeader(row: LogicalChannel?, programme: EpgProgramme?, fmt: DateFormat, clock: Boolean) {
    val now = System.currentTimeMillis()
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 22.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (programme?.isAiringAt(now) == true) LiveBadge()
        Text(programme?.title ?: row?.primary?.name ?: "", style = MaterialTheme.typography.titleLarge, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (row != null) Text(row.primary.name, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, maxLines = 1)
        if (programme != null) Text("${fmt.format(Date(programme.startMillis))} – ${fmt.format(Date(programme.stopMillis))}", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, maxLines = 1)
        Spacer(Modifier.weight(1f))
        if (clock) Text(fmt.format(Date(now)), style = MagType.Score.copy(fontSize = 20.sp), color = MagColors.Text)
    }
}

/**
 * The card's text. First line (kept when the header folds): the channel's logo, the programme in large type, and
 * the time. Under it: the channel, episode and badges; a progress line with start, end and time left; the
 * description. A placeholder block shows the channel alone.
 */
@Composable
private fun HeaderInfo(row: LogicalChannel?, programme: EpgProgramme?, fmt: DateFormat, fold: androidx.compose.runtime.State<Float>) {
    val now = System.currentTimeMillis()
    val airing = programme?.isAiringAt(now) == true
    Column(Modifier.fillMaxSize().padding(start = 16.dp, top = 6.dp, end = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (row != null) ChannelLogo(row.primary.logoUrl, row.primary.name, alternates = row.logoAlternates, size = 34.dp)
            Text(
                programme?.title ?: row?.primary?.name ?: "", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
        }
        Row(Modifier.graphicsLayer { alpha = 1f - fold.value }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (row != null) Text(row.primary.name, style = MaterialTheme.typography.titleMedium, color = MagColors.Sky, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp))
            (programme?.subTitle ?: programme?.episodeNumber)?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 320.dp)) }
            row?.variants?.maxByOrNull { it.quality.rank }?.quality?.takeIf { it != StreamQuality.UNKNOWN }?.let { OutlineBadge(it.label) }
            if (programme?.isNew == true) OutlineBadge("New")
            if (programme != null && programme.isSport() && airing) OutlineBadge("Live sport", color = MagColors.Live)
            if ((row?.primary?.catchupDays ?: 0) > 0) OutlineBadge("Catch-up", color = MagColors.Sky)
            if (row?.primary?.isFavorite == true) Icon(MagIcons.Star, contentDescription = "Favourite", tint = MagColors.Amber, modifier = Modifier.size(14.dp))
        }
        Text(
            programme?.description ?: if (programme == null && row != null) "No guide information for this channel. The guide shows placeholder blocks for it; check the guide source to get listings." else "",
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, lineHeight = 20.sp), color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 760.dp).graphicsLayer { alpha = 1f - fold.value },
        )
        if (programme != null) Row(Modifier.fillMaxWidth().padding(top = 2.dp).graphicsLayer { alpha = 1f - fold.value }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(fmt.format(Date(programme.startMillis)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextOnArt, maxLines = 1, softWrap = false)
            // The bar takes whatever room the times leave, so they never wrap.
            ProgressLine(if (airing) programme.progressAt(now) else if (programme.stopMillis <= now) 1f else 0f, Modifier.weight(1f).widthIn(max = 260.dp), color = MagColors.Sky, height = 3.dp)
            Text(fmt.format(Date(programme.stopMillis)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextOnArt, maxLines = 1, softWrap = false)
            val minutes = ((if (airing) programme.stopMillis - now else programme.stopMillis - programme.startMillis) / 60_000).coerceAtLeast(1)
            Text(if (airing) "· $minutes min left" else if (programme.startMillis > now) "· in ${((programme.startMillis - now) / 60_000).coerceAtLeast(1)} min" else "· $minutes min", style = MaterialTheme.typography.labelLarge, color = MagColors.TextOnArt, maxLines = 1, softWrap = false)
        }
    }
}

private val HEADER_OPEN = 212.dp
private val HEADER_FOLDED = 64.dp

/** Index of the shown group in the category list: All channels first, then the groups. */
private fun selectedCategoryIndex(s: GuideUiState): Int = s.categories.indexOfFirst { it.id == s.categoryId } + 1

/**
 * Channel groups, always on screen to the left of the channels, with an icon and the number of channels; the
 * group shown is marked in sky blue. Reached with Left from the guide; OK picks a group, Right returns to the
 * grid without changing it, Left goes on to the menu. Two filters sit at the end.
 */
@Composable
private fun CategoryColumn(
    modifier: Modifier,
    s: GuideUiState,
    list: androidx.compose.foundation.lazy.LazyListState,
    selectedFocus: FocusRequester,
    onPlaylist: (Long) -> Unit,
    onCategory: (Long?) -> Unit,
    onCategoryFocused: (Long?) -> Unit,
    onSportsOnly: () -> Unit,
    onHdOnly: () -> Unit,
    onRight: () -> Unit,
    onCustomize: () -> Unit,
    onSearch: () -> Unit,
    onCatchupGuide: () -> Unit = {},
    onCustomTv: () -> Unit = {},
) {
    // The list keeps its full width while the column around it folds, so it slides out instead of squashing.
    Box(modifier.fillMaxHeight()) {
    LazyColumn(
        state = list,
        modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true).width(CATEGORY_COLUMN).fillMaxHeight()
            .padding(end = 12.dp).clip(RoundedCornerShape(16.dp)).background(MagColors.Glass).border(1.dp, MagColors.Line, RoundedCornerShape(16.dp))
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.DirectionRight) { onRight(); true } else false }
            // Up at the top and Down at the bottom stay in the list.
            .focusProperties { onExit = { if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Up || requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Down) cancelFocusChange() } },
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "all") {
            CategoryItem(null, "All channels", s.playlists.firstOrNull { it.id == s.playlistId }?.channelCount, s.categoryId == null, onClick = { onCategory(null) },
                modifier = (if (s.categoryId == null) Modifier.focusRequester(selectedFocus) else Modifier).onFocusChanged { if (it.isFocused) onCategoryFocused(null) })
        }
        items(s.categories, key = { "c${it.id}" }) { c ->
            // Resting on a group shows its channels in the grid; OK (or Right) then goes into them.
            CategoryItem(null, c.name, c.channelCount, c.id == s.categoryId, onClick = { onCategory(c.id) },
                modifier = (if (c.id == s.categoryId) Modifier.focusRequester(selectedFocus) else Modifier).onFocusChanged { if (it.isFocused) onCategoryFocused(c.id) })
        }
        item(key = "h-filters") { CategoryHeading("Filters") }
        item(key = "f-sport") { CategoryItem(MagIcons.Sports, "Live sport", null, s.sportsOnly, onClick = onSportsOnly, toggle = true) }
        item(key = "f-hd") { CategoryItem(MagIcons.Guide, "HD only", null, s.hdOnly, onClick = onHdOnly, toggle = true) }
        if (s.playlists.size > 1) {
            item(key = "h-pl") { CategoryHeading("Providers") }
            items(s.playlists, key = { "pl${it.id}" }) { pl -> CategoryItem(null, pl.name, pl.channelCount, pl.id == s.playlistId, onClick = { onPlaylist(pl.id) }) }
        }
        item(key = "h-tools") { CategoryHeading("More") }
        item(key = "find") { CategoryItem(MagIcons.Search, "Find a programme", null, false, onClick = onSearch) }
        item(key = "catchup") { CategoryItem(MagIcons.History, "Catch-up guide", null, false, onClick = onCatchupGuide) }
        item(key = "custom") { CategoryItem(MagIcons.Channels, "My channels", null, false, onClick = onCustomTv) }
        item(key = "look") { CategoryItem(MagIcons.Settings, "Customise guide", null, false, onClick = onCustomize) }
    }
    }
}

/** A small heading between the column's parts ("Filters", "Providers"), above a hairline. */
@Composable
private fun CategoryHeading(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(MagColors.Line))
        Tag(text, Modifier.padding(start = 10.dp, top = 10.dp))
    }
}

/**
 * One line of the groups column: the name and its channel count. The group shown has a sky outline and a faint
 * sky fill; actions (search, catch-up…) carry an icon.
 */
@Composable
private fun CategoryItem(icon: androidx.compose.ui.graphics.vector.ImageVector?, name: String, count: Int?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, toggle: Boolean = false) {
    val chosen = selected && !toggle
    MagFocusSurface(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(40.dp), shape = RoundedCornerShape(10.dp),
        border = if (chosen) MagColors.Sky else null, focusedScale = 1.04f,
        container = if (chosen) MagColors.Sky.copy(alpha = 0.12f) else Color.Transparent,
    ) {
        val focused = LocalMagFocused.current
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = when { focused -> MagColors.FocusText; selected -> MagColors.Sky; else -> MagColors.Mute })
            // A long group name scrolls while focused instead of staying cut off.
            Text(name, Modifier.weight(1f).then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
                color = when { focused -> MagColors.FocusText; chosen -> MagColors.Text; else -> MagColors.TextPrimary }, maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis)
            when {
                toggle && selected -> Text("✓", style = MaterialTheme.typography.bodyMedium, color = if (focused) MagColors.FocusText else MagColors.Sky)
                count != null -> Text(count.toString(), textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(min = 32.dp),
                    style = MagType.Badge.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"), color = if (focused) MagColors.FocusText else MagColors.Mute)
            }
        }
    }
}

/** A plain icon for a group from its name; a list icon when nothing fits. */
private fun categoryIcon(name: String): androidx.compose.ui.graphics.vector.ImageVector {
    val n = name.lowercase()
    fun has(vararg k: String) = k.any { it in n }
    return when {
        has("sport", "football", "soccer", "nba", "nfl", "nhl", "mlb", "ppv", "fight", "golf", "tennis", "racing") -> MagIcons.Sports
        has("movie", "film", "cinema", "vod") -> MagIcons.Film
        has("news") -> MagIcons.News
        has("kid", "child", "cartoon", "family", "junior") -> MagIcons.Kids
        has("music", "radio", "mtv") -> MagIcons.Music
        has("docu", "nature", "science", "history", "international", "world", "country") -> MagIcons.Globe
        has("entertain", "series", "show", "drama", "comedy") -> MagIcons.Star
        has("life", "food", "travel", "home", "fashion") -> MagIcons.Heart
        else -> MagIcons.Channels
    }
}

@Composable
private fun TimeHeader(viewStart: Long, span: Long, fmt: DateFormat, geometry: GuideGeometry, onNow: () -> Unit, group: String?) {
    val now by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() } }
    Row(
        Modifier.fillMaxWidth().height(32.dp).hairlineDivider(MagColors.Line),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.width(geometry.channelColumn).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (group != null) Text(group, style = MaterialTheme.typography.labelLarge, color = MagColors.Sky, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            // The day the grid shows, beside the way back to now.
            else Text(
                remember(viewStart / 86_400_000L) { java.text.SimpleDateFormat("EEE, MMM d", java.util.Locale.getDefault()).format(Date(viewStart)) },
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MagColors.Text, maxLines = 1, modifier = Modifier.weight(1f, fill = false),
            )
            MagChip("Now", selected = true, onClick = onNow)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / span
            val nowX = if (now in viewStart..(viewStart + span)) ((now - viewStart) * dpPerMs).dp else null
            // Half-hour marks, or hourly ones when many hours are on screen; a mark under the NOW pill is left out.
            val step = if (span > 3 * 3_600_000L) 2 * GuideLayout.HALF_HOUR else GuideLayout.HALF_HOUR
            var t = GuideLayout.floorToHalfHour(viewStart)
            while (t < viewStart + span) {
                val x = ((t - viewStart) * dpPerMs).dp
                if (t >= viewStart && (nowX == null || x < nowX - 64.dp || x > nowX + 36.dp)) {
                    Text(fmt.format(Date(t)), Modifier.align(Alignment.CenterStart).offset(x = x + 2.dp), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = MagColors.Text)
                }
                t += step
            }
            // The current time in a pill on the ruler, centred over the NOW line below it.
            if (nowX != null) Text(
                fmt.format(Date(now)),
                Modifier.align(Alignment.CenterStart).layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0))
                    layout(p.width, p.height) { p.place((nowX.roundToPx() - p.width / 2).coerceAtLeast(0), 0) }
                }.clip(CircleShape).background(MagColors.Sky).padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = MagColors.OnSky, maxLines = 1,
            )
        }
    }
}

/** 1 dp vertical lines every half hour through the grid, behind the rows: the time ruler's marks carried down. */
@Composable
private fun HalfHourLines(viewStart: Long, span: Long, geometry: GuideGeometry) {
    val column = geometry.channelColumn
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val left = column.toPx()
            val w = 1.dp.toPx()
            val step = if (span > 3 * 3_600_000L) 2 * GuideLayout.HALF_HOUR else GuideLayout.HALF_HOUR
            val width = size.width
            val xs = buildList<Float> {
                var t = GuideLayout.floorToHalfHour(viewStart)
                while (t < viewStart + span) { if (t > viewStart) add(left + (width - left) * ((t - viewStart).toFloat() / span)); t += step }
            }
            val lineSize = Size(w, size.height)
            onDrawBehind { val c = MagColors.Line; xs.forEach { x -> drawRect(c, topLeft = Offset(x - w / 2, 0f), size = lineSize) } }
        },
    )
}

@Composable
private fun NowLine(viewStart: Long, span: Long, geometry: GuideGeometry) {
    // The clock is read in the draw phase: the line moves once a minute by redrawing, never animating and without
    // recomposing the guide.
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); clock.longValue = System.currentTimeMillis() } }
    val column = geometry.channelColumn
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val left = column.toPx()
            val w = 2.dp.toPx()
            val outer = Size(10.dp.toPx(), size.height)
            val inner = Size(5.dp.toPx(), size.height)
            val line = Size(w, size.height)
            val dot = 4.dp.toPx()
            onDrawBehind {
                val now = clock.longValue
                if (now < viewStart || now > viewStart + span) return@onDrawBehind
                val x = left + (size.width - left) * ((now - viewStart).toFloat() / span)
                val sky = MagColors.Sky
                // A crisp 2 dp line over a soft glow (two wider, fainter bands: no blur, so no extra layer)...
                drawRect(sky.copy(alpha = 0.10f), topLeft = Offset(x - outer.width / 2, 0f), size = outer)
                drawRect(sky.copy(alpha = 0.22f), topLeft = Offset(x - inner.width / 2, 0f), size = inner)
                drawRect(sky, topLeft = Offset(x - w / 2, 0f), size = line)
                // ...topped by a glowing dot where it meets the ruler, instead of a box over the first row.
                drawCircle(sky.copy(alpha = 0.25f), radius = dot * 2.2f, center = Offset(x, dot))
                drawCircle(sky, radius = dot, center = Offset(x, dot))
            }
        },
    )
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
    /** The live game this channel shows, for a score pill on the programme airing now. */
    game: com.magstrem.core.model.Fixture?,
    reminderStarts: Set<Long>,
    recordStarts: Set<Long>,
    timeFmt: DateFormat,
    span: Long,
    look: com.magstrem.core.model.GuideLook,
    geometry: GuideGeometry,
    /** Parental lock in force: marked beside the name. */
    locked: Boolean = false,
) {
    val c = lc.primary
    val now = System.currentTimeMillis()
    val scale = look.textSize.scale
    val accent by animateColorAsState(if (rowFocused) MagColors.Sky else MagColors.Text, MagMotion.quick(), label = "row")
    // The cursor's row is "selected" for accessibility services (and tests): the grid itself holds the focus.
    Row(Modifier.fillMaxWidth().height(LocalGuideGeometry.current.rowHeight).semantics { selected = rowFocused }) {
        Row(Modifier.width(geometry.channelColumn).fillMaxHeight().padding(start = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (look.channelLogos) ChannelLogo(c.logoUrl, c.name, size = geometry.logoSize, alternates = remember(lc) { lc.logoAlternates })
            if (look.channelNumbers) Text(
                c.number.toString(), Modifier.width(geometry.numberWidth), textAlign = androidx.compose.ui.text.style.TextAlign.End,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = MagType.atLeast(14.sp * scale)), color = accent, maxLines = 1,
            )
            if (look.channelNames) Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall.copy(fontSize = MagType.atLeast(13.5.sp * scale)), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Spacer(Modifier.weight(1f))
            when {
                locked -> Icon(MagIcons.Lock, contentDescription = "Locked", tint = MagColors.Warning, modifier = Modifier.size(13.dp))
                playing -> Icon(MagIcons.Play, contentDescription = "Playing in the preview", tint = MagColors.Sky, modifier = Modifier.size(12.dp))
                (c.catchupDays ?: 0) > 0 -> Icon(MagIcons.History, contentDescription = "Catch-up", tint = MagColors.Mute, modifier = Modifier.size(13.dp))
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / span
            val viewEnd = viewStart + span
            val focusedIndex = focusedAnchor?.let { GuideLayout.indexAt(slots, it) } ?: -1
            slots.forEachIndexed { i, slot ->
                if (slot.stop <= viewStart || slot.start >= viewEnd) return@forEachIndexed
                // Keyed by start time: when the window moves, each cell keeps its own fade instead of inheriting
                // the state of whatever cell used to sit at that position.
                androidx.compose.runtime.key(slot.start) {
                val x = ((maxOf(slot.start, viewStart) - viewStart) * dpPerMs).dp
                val w: Dp = ((minOf(slot.stop, viewEnd) - maxOf(slot.start, viewStart)) * dpPerMs).dp - 3.dp
                val focused = i == focusedIndex
                val p = slot.programme
                val airing = p?.isAiringAt(now) == true
                // The highlight fades from cell to cell instead of snapping.
                val ended = p != null && p.stopMillis <= now
                // Aired, but in the channel's archive: can still be watched, so it is not greyed out.
                val replayable = ended && com.magstrem.core.playback.Catchup.available(c.catchupDays, p.startMillis, now)
                // Read while drawing, not composing: the fade repaints the cell without recomposing the row.
                // Every theme keeps the focused cell dark (no light fill box): an opaque, brighter surface, a 2 dp
                // primary ring, a shadow and a slight lift. Unfocused cells are a 40 % surface over the page.
                val fill = animateColorAsState(
                    if (focused) androidx.compose.ui.graphics.lerp(MagColors.S2, MagColors.Text, 0.07f) else MagColors.S2.copy(alpha = 0.4f), MagMotion.quick(), label = "cell",
                )
                // The focused cell lifts by 2 % (a row-sized element: more would cover the neighbours), 120 ms ease-out;
                // the value is read while drawing, so its frames only repaint.
                val lift = androidx.compose.animation.core.animateFloatAsState(
                    if (focused) CELL_FOCUS_SCALE else 1f,
                    androidx.compose.animation.core.tween(com.magstrem.core.designsystem.FocusSpec.ANIM_MS, easing = androidx.compose.animation.core.EaseOut), label = "lift",
                )
                // Ended programmes (not in the archive) fade by the theme's dim alpha, not by recolouring the text.
                val dimmed = !focused && p != null && ended && look.dimEnded && !replayable
                Row(
                    Modifier.offset(x = x).width(w.coerceAtLeast(2.dp)).fillMaxHeight()
                        .then(if (focused) Modifier.zIndex(1f) else Modifier)
                        // A soft blue glow around the focused cell (outside its clip), fading in with the lift.
                        .drawBehind {
                            val k = ((lift.value - 1f) / (CELL_FOCUS_SCALE - 1f)).coerceIn(0f, 1f)
                            if (k > 0f) {
                                val r = 8.dp.toPx()
                                for ((spread, a) in GLOW_BANDS) {
                                    val g = spread.dp.toPx()
                                    drawRoundRect(MagColors.Sky.copy(alpha = a * k), topLeft = Offset(-g, -g), size = Size(size.width + 2 * g, size.height + 2 * g), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r + g))
                                }
                            }
                        }
                        .graphicsLayer {
                            val l = lift.value
                            scaleX = l; scaleY = l
                            // Elevation 8 at full lift, growing with it, so the shadow fades in with the focus.
                            shadowElevation = ((l - 1f) / (CELL_FOCUS_SCALE - 1f)).coerceIn(0f, 1f) * 8.dp.toPx()
                            shape = CELL_SHAPE; clip = true
                            alpha = if (dimmed) com.magstrem.core.designsystem.ActiveTheme.tokens.pastProgramDim else 1f
                        }
                        .drawBehind {
                            drawRect(fill.value)
                            // The programme on now: a 2 dp primary bar along the bottom of its cell, up to the NOW line
                            // (measured over the part of the programme on screen, so the bar ends exactly under it).
                            if (airing && p != null) {
                                val from = maxOf(p.startMillis, viewStart); val to = minOf(p.stopMillis, viewEnd)
                                val f = ((now - from).toFloat() / (to - from).coerceAtLeast(1)).coerceIn(0f, 1f)
                                val h = 2.dp.toPx()
                                drawRect(MagColors.Sky, topLeft = Offset(0f, size.height - h), size = Size(size.width * f, h))
                            }
                        }
                        .then(if (focused) Modifier.border(2.dp, MagColors.Sky, CELL_SHAPE) else Modifier)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (look.sportDots && p != null && p.isSport() && airing && game == null) Box(Modifier.size(5.dp).clip(CircleShape).background(MagColors.Live))
                    // The score of the game this channel shows, on the programme airing now.
                    // Wide enough cells also show both teams' crests.
                    if (airing && game != null && w > 110.dp) com.magstrem.core.designsystem.LiveScorePill(game, logos = w > 230.dp)
                    if (replayable && w > 40.dp) Icon(MagIcons.History, contentDescription = "Catch-up", tint = MagColors.Sky, modifier = Modifier.size(12.dp))
                    // Colours are produced at draw time (ColorProducer): a theme change repaints the cell, it does not recompose it.
                    if (look.startTimes && p != null && w > 70.dp) androidx.compose.foundation.text.BasicText(
                        timeFmt.format(Date(p.startMillis)), style = MaterialTheme.typography.bodyMedium.copy(fontSize = MagType.atLeast(12.sp * scale)),
                        color = { MagColors.Mute }, maxLines = 1, softWrap = false,
                    )
                    // Placeholder blocks (no guide data for the channel) read as such: italic and quiet.
                    androidx.compose.foundation.text.BasicText(
                        p?.title ?: if (loaded) "No information" else "…",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = MagType.atLeast(13.5.sp * scale), fontWeight = if (p?.synthetic == true) FontWeight.Medium else FontWeight.Bold,
                            fontStyle = if (p?.synthetic == true) androidx.compose.ui.text.font.FontStyle.Italic else null,
                        ),
                        maxLines = look.titleLines, overflow = TextOverflow.Ellipsis, softWrap = look.titleLines > 1,
                        color = { when { focused && p != null && !p.synthetic -> Color.White; p == null -> MagColors.Dim; p.synthetic -> MagColors.Mute; else -> MagColors.Text } },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (p != null && w > 140.dp) {
                        // What the guide says about the programme: live broadcast, new episode, and a 4K channel.
                        if (p.isLive && airing && game == null) CellBadge("LIVE", MagColors.Live)
                        if (p.isNew) CellBadge("NEW", MagColors.Sky)
                        if (airing && c.quality == com.magstrem.core.model.StreamQuality.UHD) CellBadge("4K", MagColors.TextSecondary)
                    }
                    if (p != null && w > 60.dp) {
                        if (p.startMillis in reminderStarts) Text("⏰", fontSize = 12.sp)
                        if (p.startMillis in recordStarts) Text("● REC", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Live)
                    }
                }
                }
            }
        }
    }
}

/** What the old Live TV screen's channel menu offered: favourite, hide, and matching the channel to guide data. */
@Composable
private fun ChannelActions(row: LogicalChannel, onFavorite: () -> Unit, onHide: () -> Unit, onAssignGuide: () -> Unit) {
    MagButton(if (row.primary.isFavorite) "Remove from Favourites" else "Add to Favourites", onFavorite)
    MagButton("Assign guide data", onAssignGuide)
    MagButton("Hide channel", onHide)
    LocalChannelLock.current?.let { (label, onLock) -> MagButton(label, onLock) }
}

/** The lock button for the channel in the details panel ("Lock channel" / "Unlock channel"); null when locks cannot be set. */
private val LocalChannelLock = androidx.compose.runtime.staticCompositionLocalOf<Pair<String, () -> Unit>?> { null }

@Composable
private fun ProgrammeDetails(
    slot: GuideSlot,
    row: LogicalChannel,
    hasReminder: Boolean,
    focus: FocusRequester,
    fmt: DateFormat,
    recording: Recording?,
    onWatch: () -> Unit,
    onFromStart: (() -> Unit)? = null,
    onReminder: () -> Unit,
    onRecord: () -> Unit,
    onRecordSeries: () -> Unit,
    onFavorite: () -> Unit,
    onHide: () -> Unit,
    onAssignGuide: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
    onGuideSource: () -> Unit = {},
    onEarlier: (() -> Unit)? = null,
    onCatchupGuide: (() -> Unit)? = null,
) {
    val p = slot.programme
    val now = System.currentTimeMillis()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onReminder() }
    GlassPanel(modifier.fillMaxHeight().width(380.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (p == null || p.synthetic) {
                // No guide data for this channel: only the channel and what can be done with it. A placeholder block
                // has times but no programme, so no reminder or recording by title; its archive can still be played.
                Text(row.primary.name, style = MaterialTheme.typography.headlineLarge)
                if (p != null) Text("${fmt.format(Date(p.startMillis))} – ${fmt.format(Date(p.stopMillis))} · placeholder", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                Text(
                    "No programme information for this channel. The guide shows placeholder blocks so the grid stays complete. " +
                        "Check the guide source, or assign guide data to match this channel to a guide.",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                )
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 6.dp)) {
                    if (p != null && p.stopMillis <= now && onFromStart != null) MagButton("Watch (catch-up)", onFromStart, Modifier.focusRequester(focus))
                    else MagButton("Watch channel", onWatch, Modifier.focusRequester(focus))
                    onEarlier?.let { MagButton("Earlier programmes", { it() }) }
                    onCatchupGuide?.let { MagButton("Catch-up guide", { it() }, icon = MagIcons.History) }
                    MagButton("Guide source", onGuideSource)
                    ChannelActions(row, onFavorite, onHide, onAssignGuide)
                    MagButton("Close", onClose)
                }
                return@Column
            }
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
                    p.stopMillis <= now && onFromStart != null -> MagButton("Watch (catch-up)", onFromStart, Modifier.focusRequester(focus))
                    p.isAiringAt(now) -> MagButton("Watch now", onWatch, Modifier.focusRequester(focus))
                    p.startMillis > now -> MagButton(if (hasReminder) "Cancel reminder" else "Remind me", {
                        val needsPermission = Build.VERSION.SDK_INT >= 33 && !hasReminder &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        // Reminders work in-app either way; the permission only adds a system notification.
                        if (needsPermission) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else onReminder()
                    }, Modifier.focusRequester(focus))
                    else -> MagButton("Watch channel", onWatch, Modifier.focusRequester(focus))
                }
                if (p.isAiringAt(now) && onFromStart != null) MagButton("Watch from the start", onFromStart)
                onEarlier?.let { MagButton("Earlier programmes", { it() }) }
                    onCatchupGuide?.let { MagButton("Catch-up guide", { it() }, icon = MagIcons.History) }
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
                ChannelActions(row, onFavorite, onHide, onAssignGuide)
                MagButton("Close", onClose)
            }
            recording?.let { Text(if (it.state == RecordingState.RECORDING) "● Recording now" else "● Recording scheduled", color = MagColors.Live, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** A small label inside a guide cell: LIVE, NEW, 4K. */
@Composable
private fun CellBadge(text: String, color: Color) {
    Text(
        text, maxLines = 1, softWrap = false,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color,
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
    )
}
