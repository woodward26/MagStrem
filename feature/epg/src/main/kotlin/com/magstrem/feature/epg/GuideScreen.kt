package com.magstrem.feature.epg

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.items
import com.magstrem.core.designsystem.hairlineDivider
import androidx.compose.ui.text.drawText
import com.magstrem.core.designsystem.ScreenEdges
import com.magstrem.core.designsystem.Spacing
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.LocalMagFocused
import com.magstrem.core.designsystem.LiveBadge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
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
import java.text.DateFormat
import java.util.Date
import com.magstrem.core.model.metaLine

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
            if (look.channelNames) width += (104 * scale).dp
            // Rows sit edge to edge, split by a hairline drawn in the row itself.
            return GuideGeometry(row, 0.dp, logo, number, width.coerceAtLeast(64.dp))
        }
    }
}
/** The guide's measures for the rows inside it: rows read their height from here, not from a constant. */
internal val LocalGuideGeometry = androidx.compose.runtime.staticCompositionLocalOf { GuideGeometry.of(com.magstrem.core.model.GuideLook()) }


/** Group names that make the header a scoreboard. */
private val SPORTS_GROUP = Regex("(?i)sport|football|soccer|\\bnba\\b|\\bnfl\\b|\\bnhl\\b|\\bmlb\\b|\\bufc\\b|rugby|cricket|tennis|golf|boxing|racing|motorsport|\\bf1\\b|basketball|hockey|baseball")

/** The remote's OK keys. */
private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

/** The digit a number key types, or null. */
internal fun digitOf(keyCode: Int): Int? = when (keyCode) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

/**
 * OK pressed or held in the grid. A press acts when OK is released; held long enough for the remote to repeat the
 * key, it opens the options instead. Only a press that started here counts (OK pressed on the menu and released in
 * the guide does nothing), and if the release never arrives the press still acts after [HOLD_MS].
 */
internal class OkPress(private val scope: kotlinx.coroutines.CoroutineScope) {
    private var pending = false
    private var job: kotlinx.coroutines.Job? = null

    fun on(e: androidx.compose.ui.input.key.KeyEvent, onShort: () -> Unit, onLong: () -> Unit): Boolean {
        val repeat = e.nativeKeyEvent.repeatCount
        when (e.type) {
            KeyEventType.KeyDown -> if (repeat == 0) {
                swallowUp = false
                pending = true
                job?.cancel()
                job = scope.launch { kotlinx.coroutines.delay(HOLD_MS); if (pending) { pending = false; onShort() } }
            } else if (pending) { pending = false; job?.cancel(); swallowUp = true; onLong() }
            KeyEventType.KeyUp -> if (pending) { pending = false; job?.cancel(); onShort() }
        }
        return true
    }

    fun cancel() { pending = false; job?.cancel() }

    /**
     * Seen before any other key handling in the guide: the release of an OK that was held to open the options goes
     * to the options panel, which now has focus, and must not press its first button.
     */
    fun swallowsRelease(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (!swallowUp || e.key.nativeKeyCode !in OK_KEYS) return false
        if (e.type == KeyEventType.KeyUp) { swallowUp = false; return true }
        return e.nativeKeyEvent.repeatCount > 0 // further repeats while still held
    }

    private var swallowUp = false

    companion object { const val HOLD_MS = 900L }
}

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
    val handedOff by viewModel.handedOff.collectAsStateWithLifecycle()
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
    val categoryFocus = remember { FocusRequester() }
    val categoryList = rememberLazyListState()
    val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val look = s.look
    // The grid runs the full width under the picture and the programme, so its rows show number, logo and name.
    val rowLook = look
    // Group names by id: with programme colours on, a programme the guide gives no fitting category takes its kind from
    // the channel's group ("UK | Sports").
    val groupNames = remember(s.categories) { s.categories.associate { it.id to it.name } }
    val geometry = remember(rowLook) { GuideGeometry.of(rowLook) }
    // Moving in time slides the grid to its new start (a quarter of a second) instead of jumping there.
    val slide = remember { androidx.compose.animation.core.Animatable(0f) }
    val lastStart = remember { longArrayOf(0L) }
    LaunchedEffect(s.viewStart) {
        val d = s.viewStart - lastStart[0]
        val first = lastStart[0] == 0L
        lastStart[0] = s.viewStart
        if (!first && d != 0L && kotlin.math.abs(d) <= SLIDE_MAX_MS) {
            slide.snapTo(d.toFloat())
            slide.animateTo(0f, androidx.compose.animation.core.tween(240, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        } else slide.snapTo(0f)
    }
    val drawnStart = s.viewStart - slide.value.toLong()
    // The groups column folds away while the viewer browses the grid and slides back with Left, so choosing a
    // group and reading the guide each get the room they need. "Always shown" keeps it open.
    var categoriesFocused by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    LaunchedEffect(categoriesFocused) { if (categoriesFocused) opening = false }
    // The guide's two planes, grid and categories, with the menu to their left. The guide remembers which plane focus
    // last left from, so Right from the menu walks back into that plane (Left from the categories, Right returns to
    // them), and the categories stay open while the menu has focus instead of folding under it.
    var guideFocused by remember { mutableStateOf(false) }
    var lastPlaneCategories by remember { mutableStateOf(false) }
    LaunchedEffect(categoriesFocused, gridFocused) {
        if (categoriesFocused) lastPlaneCategories = true else if (gridFocused) lastPlaneCategories = false
    }
    val categoriesOpen = look.categories == com.magstrem.core.model.GuideCategoryMode.ALWAYS || categoriesFocused || opening ||
        (!guideFocused && lastPlaneCategories)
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
        Box(Modifier.fillMaxSize().background(Color.Black)) { preview?.let { c -> com.magstrem.core.player.StageVideo(c.player, Modifier.fillMaxSize()) } }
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
        // Closing a group's options goes back to the groups list (on the group shown), where it was opened.
        s.groupOptions != null -> { viewModel.closeGroupOptions(); focusCategories(); true }
        sourcePanel != null -> { viewModel.closeSourcePanel(); scope.launch { gridFocus.requestWhenReady() }; true }
        s.timed != null -> { viewModel.closeTimed(); scope.launch { gridFocus.requestWhenReady() }; true }
        searchPanel != null -> { viewModel.closeSearch(); scope.launch { gridFocus.requestWhenReady() }; true }
        s.details != null -> { viewModel.hideDetails(); true }
        // Back while the cursor is on another time (later today, tomorrow, or back in the archive) returns it to now.
        gridFocused && viewModel.awayFromNow() -> { viewModel.jumpToNow(); true }
        gridFocused && s.rows.isNotEmpty() -> { focusCategories(); true }
        // On the categories Back leaves the guide, here and explicitly (not left to the back dispatcher, whose callback
        // order is not fixed).
        categoriesFocused && onExit != null -> { viewModel.commitCategoryPreview(); onExit(); true }
        else -> false
    }
    BackHandler(enabled = s.groupOptions != null || sourcePanel != null || searchPanel != null || s.timed != null || s.details != null || (gridFocused && s.rows.isNotEmpty())) { guideBack() }

    // OK on the programme under the cursor. On a channel airing now, with "play in the guide window first" on (and the
    // window shown), the first OK plays it in the window and the viewer stays in the guide; OK on the channel already
    // in the window goes full screen with that player, without reconnecting.
    val okPress = remember { OkPress(scope) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    fun okAction() {
        // The guide is still on screen while it changes to full screen. A second OK (a quick double press) must not start
        // its window again: that player would take the sound and the connection, and full screen would stand still, silent.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val row = s.rows.getOrNull(s.focusRow) ?: return
        val slot = viewModel.focusedSlot()
        val now = System.currentTimeMillis()
        val p = slot?.programme
        // A programme that has ended plays from the channel's archive, when it has one.
        val catchup = if (p != null && p.stopMillis <= now) s.catchupKey(row, p) else null
        when {
            catchup != null -> { viewModel.stopPreview(); onPlayCatchup(catchup) }
            p == null || p.isAiringAt(now) -> {
                val inWindow = look.okPreviewFirst && look.header == com.magstrem.core.model.GuideHeaderMode.FULL && viewModel.previewInWindow(row)
                if (!inWindow) play(row.primary.id)
            }
            else -> {
                // An aired programme the archive does not reach: say why, then show its details.
                if (p.stopMillis <= now) s.archiveProblem(row, p)?.let(viewModel::showMessage)
                viewModel.showDetails()
            }
        }
    }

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

    AmbientBackground(Modifier.onBackKey(::guideBack).onPreviewKeyEvent { okPress.swallowsRelease(it) }) {
        when {
            s.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            s.playlists.isEmpty() -> StateMessage("No playlists", "Add a playlist and a guide source in Sources & settings.", Modifier.align(Alignment.Center))
            // One column, as on a TV's own live guide: the "Live TV · group" line and clock, the programme under the
            // cursor, then the channels. The groups slide in on the left with Left. The grid stops short of the right
            // and bottom edges (TV safe area), or runs to the sides with the whole screen width in use. Focus coming
            // into the guide from the menu lands in the grid.
            else -> Column(
                Modifier.fillMaxSize().padding(start = if (ScreenEdges.fullWidth) 0.dp else 14.dp, top = 10.dp, end = ScreenEdges.panel, bottom = Spacing.SafeVertical)
                    .onFocusChanged { guideFocused = it.hasFocus }
                    // Coming in from the menu: back into the plane focus left from (the categories, on the group shown,
                    // or the grid, on its row).
                    .focusProperties {
                        onEnter = {
                            if (s.rows.isNotEmpty()) {
                                val back = lastPlaneCategories && runCatching { categoryFocus.requestFocus() }.getOrDefault(false)
                                if (!back) runCatching { gridFocus.requestFocus() }
                            }
                        }
                    }.focusGroup(),
            ) {
                val row = s.rows.getOrNull(s.focusRow)
                // A sports group (or the Live sport filter) turns the header into a scoreboard beside the programme.
                val sportsContext = s.sportsOnly || SPORTS_GROUP.containsMatchIn(s.categories.firstOrNull { it.id == s.categoryId }?.name.orEmpty())
                val upcoming by viewModel.upcomingGames.collectAsStateWithLifecycle()
                LaunchedEffect(sportsContext) { if (sportsContext) viewModel.loadUpcomingGames() }
                val sportsHeader = if (!sportsContext) null else remember(liveBoard, s.rows, upcoming) {
                    val names = s.rows.flatMap { lc -> lc.variants.map { it.id to lc.primary.name } }.toMap()
                    SportsHeader(liveBoard.byChannel.entries.mapNotNull { (id, f) -> names[id]?.let { f to it } }.distinctBy { it.first.id }, upcoming)
                }
                // The header stays put, picture and all, wherever the cursor is (it no longer folds while browsing),
                // so the channel playing in the window is always in view. The group shown sits in its top-right corner.
                val groupName = if (s.favouritesOnly) "Favourites" else s.categories.firstOrNull { it.id == s.categoryId }?.let { s.displayGroupName(it) } ?: "All channels"
                val full = look.header == com.magstrem.core.model.GuideHeaderMode.FULL
                val headerProgramme = viewModel.focusedSlot()?.programme?.takeUnless { it.synthetic }
                // Day tabs over the guide: the days it holds, two back into the catch-up archive and four ahead.
                val days = remember(gridFrom, s.to) { GuideDays.days(gridFrom, s.to) }
                val today = GuideDays.dayOf(System.currentTimeMillis())
                val shownDays = remember(days, today) {
                    val i = days.indexOf(today).coerceAtLeast(0)
                    days.subList((i - 2).coerceAtLeast(0), minOf(days.size, i + 5))
                }
                // The top of the full guide: the picture (the channel playing in the guide) on the left, the programme
                // under the cursor beside it.
                if (full) GuideTop(
                    row, headerProgramme, previewing = handedOff != null || preview != null && s.previewChannelId == row?.primary?.id,
                    video = {
                        (preview ?: handedOff)?.let { c ->
                            com.magstrem.core.player.StageVideo(c.player, Modifier.fillMaxSize())
                            PreviewStatus(c)
                        }
                    },
                    okHint = look.okPreviewFirst, fmt = timeFmt, look = look, sports = sportsHeader,
                )
                GuideDayBar(
                    groupName, shownDays, selected = GuideDays.dayOf(s.focusAnchor), clock = look.clock, fmt = timeFmt,
                    onDay = { d -> viewModel.jumpToDay(d); scope.launch { gridFocus.requestWhenReady() } },
                )
                if (look.header == com.magstrem.core.model.GuideHeaderMode.COMPACT) CompactHeader(row, headerProgramme, timeFmt, clock = false)
                Row(Modifier.weight(1f)) {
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
                    onGroupOptions = viewModel::openGroupOptions,
                    onFavourites = viewModel::selectFavourites,
                    onGroupQuery = viewModel::setGroupQuery,
                )
                    Column(Modifier.weight(1f).clip(GuideGlassShape).background(GuideGlass).border(1.dp, MagColors.Line, GuideGlassShape)) {
                        if (s.placeholderWarning) FallbackStrip(s.guideProblem, onSource = viewModel::openSourcePanel)
                        else s.staleNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Amber, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
                        TimeHeader(
                            drawnStart, s.span, timeFmt, geometry, onNow = viewModel::jumpToNow,
                            group = null, nowPill = look.nowLine,
                        )
                        if (s.rows.isEmpty()) {
                            StateMessage("No channels", if (s.sportsOnly || s.hdOnly) "Nothing matches these filters." else "No channels in this group.")
                        } else {
                            Box(Modifier.weight(1f)) {
                                LazyColumn(
                                    state = listState,
                                    userScrollEnabled = false,
                                    verticalArrangement = Arrangement.spacedBy(geometry.rowGap),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .focusRequester(gridFocus)
                                        .onFocusChanged { gridFocused = it.isFocused }
                                        .onFocusChanged { if (!it.isFocused) okPress.cancel() }
                                        .onKeyEvent { e ->
                                            // OK: a press acts when it is released; held, it opens the options (see [OkPress]).
                                            if (e.key.nativeKeyCode in OK_KEYS) return@onKeyEvent okPress.on(e, onShort = { okAction() }, onLong = { viewModel.showDetails() })
                                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                            // Number keys: jump to that channel number.
                                            digitOf(e.key.nativeKeyCode)?.let { d -> viewModel.typeDigit(d); return@onKeyEvent true }
                                            when (e.key.nativeKeyCode) {
                                                KeyEvent.KEYCODE_DPAD_UP -> viewModel.moveVertical(-1)
                                                KeyEvent.KEYCODE_DPAD_DOWN -> viewModel.moveVertical(+1)
                                                // Channel Up/Down turns a whole screen of channels.
                                                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { viewModel.page(-GuidePaging.visibleRows(listState.layoutInfo)); true }
                                                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { viewModel.page(GuidePaging.visibleRows(listState.layoutInfo)); true }
                                                // Left from the programme on now (never back through a catch-up archive) goes to the
                                                // categories, on the one shown; Left again reaches the menu.
                                                // A held Left stops on now; the groups take a fresh press.
                                                KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.moveHorizontal(-1) || run { if (e.nativeKeyEvent.repeatCount == 0) focusCategories(); true }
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
                                            viewStart = drawnStart,
                                            rowFocused = index == s.focusRow && gridFocused,
                                            playing = preview != null && s.previewChannelId == lc.primary.id,
                                            focusedAnchor = if (index == s.focusRow && gridFocused) s.focusAnchor else null,
                                            game = lc.variants.firstNotNullOfOrNull { liveBoard.byChannel[it.id] },
                                            reminderStarts = reminderIndex[rowKey] ?: emptySet(),
                                            recordStarts = recordIndex[rowKey] ?: emptySet(),
                                            timeFmt = timeFmt,
                                            span = s.span,
                                            look = rowLook,
                                            geometry = geometry,
                                            locked = locks.isLocked(lc.primary),
                                            groupName = lc.primary.categoryId?.let { groupNames[it] },
                                        )
                                        }
                                    }
                                }
                                if (look.nowLine) NowLine(drawnStart, s.span, geometry)
                            }
                        }
                    }
                }
                // What the remote's keys do here, along the bottom.
                GuideKeyHints(catchup = (row?.primary?.catchupDays ?: 0) > 0)
            }
        }
        s.details?.let { slot ->
            val row = s.rows.getOrNull(s.focusRow)
            if (row != null) {
                val p = slot.programme
                val lockAction = if (locks.canLock) (if (locks.isMarked(row.primary)) "Unlock channel" else "Lock channel") to { viewModel.toggleChannelLock(row); Unit } else null
                val guideTime = GuideTimeAction(
                    minutes = s.fixes.offsetMinutes(row.primary.playlistId, row.primary.remoteId),
                    ownSetting = s.fixes.channelOffsets.containsKey(com.magstrem.core.model.GuideFixes.channelKey(row.primary.playlistId, row.primary.remoteId)),
                    shift = { d -> viewModel.shiftChannelGuide(row, d) }, reset = { viewModel.resetChannelGuide(row) },
                )
                androidx.compose.runtime.CompositionLocalProvider(LocalChannelLock provides lockAction, LocalGuideTime provides guideTime) {
                ProgrammeDetails(slot, row, p != null && viewModel.reminderFor(p, row.primary.remoteId) != null, detailsFocus, timeFmt,
                    recording = p?.let { viewModel.recordingFor(it, row.primary.remoteId) },
                    onWatch = { play(row.primary.id) },
                    // From the start: an aired programme, or the one on now, from the channel's archive.
                    onFromStart = p?.let { prog -> s.catchupKey(row, prog) }?.let { key -> { viewModel.stopPreview(); onPlayCatchup(key) } },
                    onReminder = { p?.let { viewModel.toggleReminder(row, it) } },
                    onRecord = { p?.let { viewModel.toggleRecording(row, it) } },
                    onRecordSeries = { p?.let { viewModel.recordSeries(row, it) } },
                    onRecordAt = { viewModel.openTimedRecording(row, slot) },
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
        // A channel number being typed on the remote.
        s.numberEntry?.let { typed ->
            Text(
                typed + "_", Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 48.dp).background(MagColors.S2).padding(horizontal = 18.dp, vertical = 8.dp),
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"), color = MagColors.Text,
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
        s.groupOptions?.let { target ->
            GroupOptionsPanel(
                target, s,
                onRename = { c, name -> viewModel.renameGroup(c, name) },
                onCycleSort = { viewModel.cycleGroupSort(target.category) },
                onShiftGuide = viewModel::shiftPlaylistGuide,
                // Hiding closes the panel too: put focus back on the groups, as Back does, instead of wherever it falls.
                onHidden = { c, hidden -> viewModel.setGroupHidden(c, hidden); if (hidden) focusCategories() },
                onClose = { viewModel.closeGroupOptions(); focusCategories() },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        s.timed?.let { t ->
            TimedRecordingPanel(
                t.channel.name, t.pick, timeFmt, onChange = viewModel::changeTimed,
                onRecord = { viewModel.recordTimed(); scope.launch { gridFocus.requestWhenReady() } },
                onClose = { viewModel.closeTimed(); scope.launch { gridFocus.requestWhenReady() } },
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
                    subtitle = "${hit.channelName}\u2003${fmt.format(java.util.Date(hit.programme.startMillis))}",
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
    // A slim translucent pill at the right above the grid, out of the way of the listings: OK on it opens the guide source panel.
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 18.dp, top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.End) {
        MagFocusSurface(
            onClick = onSource, shape = RoundedCornerShape(2.dp), border = null, focusedScale = 1.03f,
            container = MagColors.Warning.copy(alpha = 0.14f), modifier = Modifier.height(32.dp),
        ) {
            Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val focused = LocalMagFocused.current
                Text("⚠", style = MaterialTheme.typography.labelLarge, color = if (focused) MagColors.FocusText else MagColors.Warning)
                Text(
                    (problem ?: "Placeholder guide") + ". Check guide source",
                    style = MaterialTheme.typography.labelLarge, color = if (focused) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A group's options (OK held on it in the groups column): its name, how its channels are ordered, the guide time of
 * the playlist, and hiding it. On All channels: the order of the whole list, the guide time, and the hidden groups
 * to show again.
 */
@Composable
private fun GroupOptionsPanel(
    target: GroupTarget,
    s: GuideUiState,
    onRename: (com.magstrem.core.model.ChannelCategory, String) -> Unit,
    onCycleSort: () -> Unit,
    onShiftGuide: (Int) -> Unit,
    onHidden: (com.magstrem.core.model.ChannelCategory, Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    val pid = s.playlistId ?: return
    val c = target.category
    val key = c?.name ?: ALL_GROUP
    val prefs = s.fixes.group(pid, key)
    val playlistName = s.playlists.firstOrNull { it.id == pid }?.name ?: "this playlist"
    val step = com.magstrem.core.model.GuideFixes.OFFSET_STEP_MINUTES
    GlassPanel(modifier.fillMaxHeight().width(520.dp).padding(vertical = 16.dp, horizontal = 12.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(c?.let { s.displayGroupName(it) } ?: "All channels", style = MaterialTheme.typography.headlineSmall)
                Text(playlistName, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            }
            item {
                com.magstrem.core.designsystem.SettingRow(
                    "Channel order", prefs.sort?.label ?: "Guide default (${s.look.channelSort.label})", onCycleSort, Modifier.focusRequester(first),
                    subtitle = "OK to change. Recently watched first follows what you watch.",
                )
            }
            item {
                Text("Guide time for $playlistName", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                Text(
                    "${com.magstrem.core.model.GuideFixes.offsetLabel(s.fixes.playlistOffsets[pid] ?: 0)}. For a guide that shows programmes too early or too late; catch-up, reminders and recordings follow it.",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                )
                Row(Modifier.tvRowGroup().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MagButton("−30 min", { onShiftGuide(-step) }, compact = true)
                    MagButton("+30 min", { onShiftGuide(step) }, compact = true)
                    if ((s.fixes.playlistOffsets[pid] ?: 0) != 0) MagButton("No change", { onShiftGuide(-(s.fixes.playlistOffsets[pid] ?: 0)) }, compact = true)
                }
            }
            if (c != null) {
                item {
                    var draft by remember(c.id) { mutableStateOf(prefs.name ?: "") }
                    TvTextField(draft, { draft = it; onRename(c, it) }, "Name shown", Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = c.name)
                    Text("Leave empty for the playlist's own name (${c.name}).", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
                }
                item { com.magstrem.core.designsystem.SettingRow("Hide this group", null, { onHidden(c, true) }, subtitle = "It goes to Hidden groups at the end of the list, where you can show it again.") }
            } else if (s.hiddenCategories.isNotEmpty()) {
                item { Text("Hidden groups", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
                items(s.hiddenCategories, key = { "h${it.id}" }) { h ->
                    com.magstrem.core.designsystem.SettingRow(s.displayGroupName(h), "Show", { onHidden(h, false) })
                }
            }
            item { MagButton("Close", onClose, Modifier.padding(top = 8.dp)) }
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
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.S1).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(src.name + if (src.enabled) "" else " (off)", style = MaterialTheme.typography.titleMedium)
                    Text(src.url, style = MaterialTheme.typography.bodySmall, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val status = when {
                        src.lastError != null -> "Failed: ${src.lastError}"
                        src.lastRefreshedAt == null -> "Not downloaded yet"
                        else -> "Updated ${fmt.format(Date(src.lastRefreshedAt!!))}\u2003${"%,d".format(src.programmes ?: 0)} programmes" +
                            (src.playlistChannels?.let { total -> "\u2003${src.matchedChannels ?: 0} of $total channels matched" } ?: "")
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
/** Scores of the games on now (on the viewer's channels) and the next kick-offs, for a sports group. */
@Composable
private fun SportsPanel(s: SportsHeader, fmt: DateFormat, modifier: Modifier) {
    Column(modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val liveRows = if (s.upcoming.isEmpty()) 3 else 2
        Text("Live now", style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Live)
        if (s.live.isEmpty()) Text("No games on your channels right now", style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1)
        s.live.take(liveRows).forEach { (game, channel) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.magstrem.core.designsystem.LiveScorePill(game, logos = true)
                Text(channel, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (s.upcoming.isNotEmpty()) {
            Text("Up next", style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Sky, modifier = Modifier.padding(top = 4.dp))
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
 * What is under the cursor. First line: number, channel and its group, LIVE and the channel's badges. Then the
 * programme in large type (kept when the header folds); its day and times, time left, episode and genre; a progress
 * bar while it airs; the description. A placeholder block shows the channel alone.
 */
@Composable
private fun HeaderInfo(
    row: LogicalChannel?, programme: EpgProgramme?, fmt: DateFormat, look: com.magstrem.core.model.GuideLook,
    star: @Composable () -> Unit, groupLabel: @Composable () -> Unit, descriptionLines: Int = 3,
    titleSize: androidx.compose.ui.unit.TextUnit = 26.sp,
) {
    val now = System.currentTimeMillis()
    val airing = programme?.isAiringAt(now) == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // What is on, large; then its times, how far in it is and how long it runs; then what it is about.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                programme?.title ?: row?.primary?.name?.let(look::displayName) ?: "", style = MaterialTheme.typography.headlineMedium.copy(fontSize = titleSize, fontWeight = FontWeight.Bold),
                color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("guide-header-title"),
            )
            star()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (programme != null) {
                val day = dayLabel(programme.startMillis, now).takeIf { it != "Today" }?.let { "$it  " }.orEmpty()
                Text(
                    day + fmt.format(Date(programme.startMillis)) + " – " + fmt.format(Date(programme.stopMillis)),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"), color = MagColors.TextSecondary, maxLines = 1,
                )
                if (airing) Box(Modifier.width(150.dp).height(3.dp).background(MagColors.overlay(0.18f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(programme.progressAt(now)).background(MagColors.Sky))
                }
                val minutes = ((programme.stopMillis - programme.startMillis) / 60_000).coerceAtLeast(1)
                val left = ((programme.stopMillis - now) / 60_000).coerceAtLeast(1)
                Text(
                    if (airing) "~$left min left" else "$minutes min",
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"), color = MagColors.Mute, maxLines = 1,
                )
            }
        }
            groupLabel()
        }
        // The channel, then what the guide says about the programme (live, new, in the archive), on one full-width line.
        if (row != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                listOfNotNull(row.primary.number.toString() + "  " + look.displayName(row.primary.name), programme?.episodeNumber ?: programme?.subTitle, programme?.categories?.firstOrNull { it.isNotBlank() }).metaLine(),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (airing) LiveBadge()
            if (programme?.isNew == true) OutlineBadge("New")
            if ((row.primary.catchupDays ?: 0) > 0) OutlineBadge("Catch-up", color = MagColors.Sky)
        }
        Text(
            programme?.description ?: if (programme == null && row != null) "No guide information for this channel. The guide shows placeholder blocks for it; check the guide source to get listings." else "",
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp), color = MagColors.TextSecondary, maxLines = descriptionLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "Today", "Tomorrow", "Yesterday", or the weekday and date. */
internal fun dayLabel(at: Long, now: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val d = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (d) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault()))
    }
}


/** Index of the shown group in the category list: All channels first, then the groups. */
private fun selectedCategoryIndex(s: GuideUiState): Int {
    // Above the groups: the More section with its heading (Find a programme, Catch-up guide, My channels, Customise
    // guide), the Groups heading, "Find a group" (on long lists), All channels, and Favourites (when there are some).
    val top = MORE_ITEMS + (if (s.visibleCategories.size >= FIND_GROUP_FROM) 1 else 0) + 1 + (if (s.favouriteCount > 0) 1 else 0)
    return when {
        s.favouritesOnly -> top - 1
        s.categoryId == null -> top - 1 - (if (s.favouriteCount > 0) 1 else 0)
        else -> s.listedCategories.indexOfFirst { it.id == s.categoryId }.let { if (it < 0) 0 else it + top }
    }
}

/** Items at the top of the groups column before the groups: the More heading, its four entries, the Groups heading. */
private const val MORE_ITEMS = 6

/** "Find a group" is offered from this many groups up. */
private const val FIND_GROUP_FROM = 12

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
    onGroupOptions: (com.magstrem.core.model.ChannelCategory?) -> Unit = {},
    onFavourites: () -> Unit = {},
    onGroupQuery: (String) -> Unit = {},
) {
    // The list keeps its full width while the column around it folds, so it slides out instead of squashing.
    Box(modifier.fillMaxHeight()) {
    LazyColumn(
        state = list,
        modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true).width(CATEGORY_COLUMN).fillMaxHeight()
            .padding(end = 10.dp).clip(GuideGlassShape).background(GuideGlass).border(1.dp, MagColors.Line, GuideGlassShape)
            // Right goes to the channels; held, it stays here (leaving the groups takes a fresh press).
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.DirectionRight) { if (!com.magstrem.core.designsystem.HeldKeys.repeating) onRight(); true } else false }
            // Up at the top and Down at the bottom stay in the list, and so does a held Left (no menu).
            .focusProperties {
                onExit = {
                    val d = requestedFocusDirection
                    if (d == androidx.compose.ui.focus.FocusDirection.Up || d == androidx.compose.ui.focus.FocusDirection.Down || com.magstrem.core.designsystem.HeldKeys.holdsSideways(d)) cancelFocusChange()
                }
            },
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // A long list of groups: type part of a name to narrow it (the playlist's name or the one given here).
        item(key = "h-tools") { CategoryHeading("More") }
        item(key = "find") { CategoryItem(MagIcons.Search, "Find a programme", null, false, onClick = onSearch) }
        item(key = "catchup") { CategoryItem(MagIcons.History, "Catch-up guide", null, false, onClick = onCatchupGuide) }
        item(key = "custom") { CategoryItem(MagIcons.Channels, "My channels", null, false, onClick = onCustomTv) }
        item(key = "look") { CategoryItem(MagIcons.Settings, "Customise guide", null, false, onClick = onCustomize) }
        item(key = "h-groups") { CategoryHeading("Groups") }
        if (s.visibleCategories.size >= FIND_GROUP_FROM) item(key = "find-group") {
            TvTextField(s.groupQuery, onGroupQuery, "Find a group", Modifier.fillMaxWidth().padding(bottom = 4.dp), placeholder = "Find a group")
        }
        val allSelected = s.categoryId == null && !s.favouritesOnly
        item(key = "all") {
            CategoryItem(null, "All channels", s.playlists.firstOrNull { it.id == s.playlistId }?.channelCount, allSelected, onClick = { onCategory(null) }, onLongClick = { onGroupOptions(null) },
                modifier = (if (allSelected) Modifier.focusRequester(selectedFocus) else Modifier).onFocusChanged { if (it.isFocused) onCategoryFocused(null) })
        }
        // The viewer's favourite channels, as a group of their own.
        if (s.favouriteCount > 0) item(key = "favourites") {
            CategoryItem(MagIcons.Star, "Favourites", s.favouriteCount, s.favouritesOnly, onClick = onFavourites,
                modifier = (if (s.favouritesOnly) Modifier.focusRequester(selectedFocus) else Modifier).onFocusChanged { if (it.isFocused) onFavourites() })
        }
        if (s.groupQuery.isNotBlank() && s.listedCategories.isEmpty()) item(key = "no-group") {
            Text("No group has \"${s.groupQuery.trim()}\" in its name", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, modifier = Modifier.padding(8.dp))
        }
        items(s.listedCategories, key = { "c${it.id}" }) { c ->
            // Resting on a group shows its channels in the grid; OK (or Right) then goes into them; held, its options.
            CategoryItem(null, s.displayGroupName(c), c.channelCount, c.id == s.categoryId, onClick = { onCategory(c.id) }, onLongClick = { onGroupOptions(c) },
                modifier = (if (c.id == s.categoryId) Modifier.focusRequester(selectedFocus) else Modifier).onFocusChanged { if (it.isFocused) onCategoryFocused(c.id) })
        }
        item(key = "h-filters") { CategoryHeading("Filters") }
        item(key = "f-sport") { CategoryItem(MagIcons.Sports, "Live sport", null, s.sportsOnly, onClick = onSportsOnly, toggle = true) }
        item(key = "f-hd") { CategoryItem(MagIcons.Guide, "HD only", null, s.hdOnly, onClick = onHdOnly, toggle = true) }
        if (s.playlists.size > 1) {
            item(key = "h-pl") { CategoryHeading("Providers") }
            items(s.playlists, key = { "pl${it.id}" }) { pl -> CategoryItem(null, pl.name, pl.channelCount, pl.id == s.playlistId, onClick = { onPlaylist(pl.id) }) }
        }
        if (s.hiddenCategories.isNotEmpty()) item(key = "hidden") { CategoryItem(MagIcons.Channels, "Hidden groups (${s.hiddenCategories.size})", null, false, onClick = { onGroupOptions(null) }) }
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
private fun CategoryItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector?, name: String, count: Int?, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, toggle: Boolean = false, onLongClick: (() -> Unit)? = null,
) {
    val chosen = selected && !toggle
    MagFocusSurface(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier.fillMaxWidth().height(40.dp), shape = RoundedCornerShape(3.dp),
        border = null, focusedScale = 1.02f, container = Color.Transparent,
    ) {
        val focused = LocalMagFocused.current
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = when { focused -> MagColors.FocusText; selected -> MagColors.Sky; else -> MagColors.Mute })
            // A long group name scrolls while focused instead of staying cut off.
            Text(name, Modifier.weight(1f).then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
                // The group shown is named in the selection colour, as a plain list does (no box around it).
                color = when { focused -> MagColors.FocusText; chosen -> MagColors.Sky; else -> MagColors.TextPrimary }, maxLines = 1,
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
private fun TimeHeader(viewStart: Long, span: Long, fmt: DateFormat, geometry: GuideGeometry, onNow: () -> Unit, group: String?, nowPill: Boolean = true) {
    val now by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(30_000); value = System.currentTimeMillis() } }
    // One band across the guide: the date and time over the channels, then the half-hour marks, and a small marker
    // where now is (the line under it runs down the grid).
    Row(Modifier.fillMaxWidth().height(34.dp).background(MagColors.overlay(0.05f)), verticalAlignment = Alignment.CenterVertically) {
        val today = dayLabel(viewStart, now) == "Today"
        Text(
            group ?: dayLabel(viewStart, now),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = MagColors.Sky, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(geometry.channelColumn).padding(start = 12.dp),
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val dpPerMs = maxWidth.value / span
            val nowX = if (now in viewStart..(viewStart + span)) ((now - viewStart) * dpPerMs).dp else null
            val step = if (span > 3 * 3_600_000L) 2 * GuideLayout.HALF_HOUR else GuideLayout.HALF_HOUR
            var t = GuideLayout.floorToHalfHour(viewStart)
            while (t < viewStart + span) {
                val x = ((t - viewStart) * dpPerMs).dp
                // A mark the now pill would cover is left out.
                val underPill = nowPill && nowX != null && x + 8.dp > nowX - 96.dp && x + 8.dp < nowX + 34.dp
                if (t >= viewStart && !underPill) Text(
                    fmt.format(Date(t)), Modifier.align(Alignment.CenterStart).offset(x = x + 8.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextPrimary, maxLines = 1,
                )
                t += step
            }
            if (nowPill && nowX != null) Text(
                fmt.format(Date(now)),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = Color.White, maxLines = 1,
                modifier = Modifier.align(Alignment.CenterStart).offset(x = nowX - 30.dp).width(60.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.Live)
                    .padding(vertical = 3.dp).wrapContentWidth(Alignment.CenterHorizontally),
            )
        }
    }
}

/** "Sat 30 Nov, 5:30 PM": the date and the time now, over the channel column. */
internal fun dateTimeLabel(now: Long, fmt: DateFormat): String {
    val day = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault()))
    return "$day, ${fmt.format(Date(now))}"
}

@Composable
private fun NowLine(viewStart: Long, span: Long, geometry: GuideGeometry) {
    // The clock is read in the draw phase: the line moves once a minute by redrawing, without recomposing the guide.
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); clock.longValue = System.currentTimeMillis() } }
    val column = geometry.channelColumn
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val left = column.toPx()
            val w = 2.dp.toPx()
            val line = Size(w, size.height)
            onDrawBehind {
                val now = clock.longValue
                if (now < viewStart || now > viewStart + span) return@onDrawBehind
                val x = left + (size.width - left) * ((now - viewStart).toFloat() / span)
                drawRect(MagColors.Live.copy(alpha = 0.9f), topLeft = Offset(x - w / 2, 0f), size = line)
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
    /** The channel's group, for programme colours when the guide data gives no fitting category. */
    groupName: String? = null,
) {
    val c = lc.primary
    val now = System.currentTimeMillis()
    val scale = look.textSize.scale
    val rowHeight = LocalGuideGeometry.current.rowHeight
    // The title alone, as a printed guide does; the large rows add its times under it, very tall rows a second title line.
    val timesLine = rowHeight >= 46.dp
    val titleLines = if (rowHeight >= 58.dp) 2 else 1
    // The cursor's row is "selected" for accessibility services (and tests): the grid itself holds the focus.
    // Flat rows with a hairline between them; the cursor's row is lifted a shade, the channel playing is named in blue.
    Row(
        Modifier.fillMaxWidth().height(rowHeight).semantics { selected = rowFocused }
            .drawBehind { val h = 1.dp.toPx(); drawRect(MagColors.Line, topLeft = Offset(0f, size.height - h), size = Size(size.width, h)) },
    ) {
        Row(
            Modifier.width(geometry.channelColumn).fillMaxHeight().background(if (rowFocused) MagColors.overlay(0.07f) else Color.Transparent)
                // Read out by name even when the row shows only its number and logo.
                .semantics { contentDescription = look.displayName(c.name) }
                .padding(start = 8.dp, end = 8.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (look.channelNumbers) Text(
                c.number.toString(), Modifier.width(geometry.numberWidth), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = MagType.atLeast(14.sp * scale)), color = MagColors.TextSecondary, maxLines = 1,
            )
            if (look.channelLogos) ChannelLogo(c.logoUrl, c.name, size = geometry.logoSize, alternates = remember(lc) { lc.logoAlternates })
            if (look.channelNames) Text(
                look.displayName(c.name), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall.copy(fontSize = MagType.atLeast(13.5.sp * scale), fontWeight = FontWeight.SemiBold),
                color = if (playing) MagColors.Sky else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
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
                val w: Dp = ((minOf(slot.stop, viewEnd) - maxOf(slot.start, viewStart)) * dpPerMs).dp - 1.dp
                val focused = i == focusedIndex
                val p = slot.programme
                val airing = p?.isAiringAt(now) == true
                val ended = p != null && p.stopMillis <= now
                // Aired, but in the channel's archive: can still be watched, so it is not greyed out.
                val replayable = ended && com.magstrem.core.playback.Catchup.available(c.catchupDays, p.startMillis, now)
                // A hairline grid of open cells; the cursor's programme is a solid block in the focus fill with dark text
                // (fill themes), or outlined by the ring over a light wash (ring themes). The fill fades from cell to cell and
                // is read while drawing, so a move repaints without recomposing.
                val solid = com.magstrem.core.designsystem.ActiveTheme.tokens.focusStyle == com.magstrem.core.designsystem.FocusStyle.FILL
                val fill = animateColorAsState(
                    when { !focused -> Color.Transparent; solid -> MagColors.FocusFill; else -> MagColors.overlay(0.10f) }, MagMotion.quick(), label = "cell",
                )
                // Optional soft colour for the kind of programme (from its guide categories, else the channel's group):
                // a faint tint behind the text and a thin stronger edge. The cursor's cell keeps the focus fill and the
                // edge. Placeholders and empty slots are never coloured.
                val kind = if (look.typeColours && p != null && !p.synthetic) remember(p, groupName) { com.magstrem.core.model.ProgrammeTypes.of(p.categories, groupName) } else null
                val hue = kind?.let { com.magstrem.core.designsystem.ProgrammeTypePalette.of(it) }
                val coloured = hue != null && !focused
                // In a coloured cell the theme's grey secondary text is too faint on the lighter colours; the title colour at
                // reduced alpha replaces it, and badges get a dark backing (both held to their contrast in ThemeRulesTest).
                val quiet = androidx.compose.ui.graphics.ColorProducer { if (focused) MagColors.FocusMute else if (hue != null) MagColors.Text.copy(alpha = com.magstrem.core.designsystem.ProgrammeTypePalette.SECONDARY_TEXT_ALPHA) else MagColors.Mute }
                val badgeBacking = if (coloured) MagColors.scrim(com.magstrem.core.designsystem.ProgrammeTypePalette.BADGE_BACKING) else null
                // Ended programmes (not in the archive) fade by the theme's dim alpha, not by recolouring the text.
                val dimmed = !focused && p != null && ended && look.dimEnded && !replayable
                Box(
                    Modifier.offset(x = x).width(w.coerceAtLeast(2.dp)).fillMaxHeight()
                        // A coloured programme says its kind to accessibility services too ("Sport"), not by colour alone.
                        .then(if (kind != null) Modifier.semantics { stateDescription = kind.label } else Modifier)
                        .padding(bottom = 1.dp)
                        .graphicsLayer {
                            clip = true
                            alpha = if (dimmed) com.magstrem.core.designsystem.ActiveTheme.tokens.pastProgramDim else 1f
                        }
                        .drawBehind {
                            val gx = 1.dp.toPx(); val gy = 1.5.dp.toPx()
                            val tile = Size((size.width - 2 * gx).coerceAtLeast(0f), (size.height - 2 * gy).coerceAtLeast(0f))
                            val corner = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
                            // The grid: a fine line at the start of every programme, as thin as the line under each row.
                            drawRect(MagColors.Line, topLeft = Offset(0f, 0f), size = Size(1.dp.toPx(), size.height))
                            drawRoundRect(fill.value, topLeft = Offset(gx, gy), size = tile, cornerRadius = corner)
                            if (hue != null) {
                                if (!focused) drawRoundRect(hue.copy(alpha = com.magstrem.core.designsystem.ProgrammeTypePalette.TINT), topLeft = Offset(gx, gy), size = tile, cornerRadius = corner)
                                val edge = 3.dp.toPx()
                                drawRoundRect(
                                    hue.copy(alpha = com.magstrem.core.designsystem.ProgrammeTypePalette.EDGE), topLeft = Offset(gx + 2.dp.toPx(), gy + 3.dp.toPx()),
                                    size = Size(edge, (tile.height - 6.dp.toPx()).coerceAtLeast(0f)), cornerRadius = androidx.compose.ui.geometry.CornerRadius(edge / 2),
                                )
                            }
                            if (focused && !solid) drawRoundRect(
                                MagColors.Ring, topLeft = Offset(gx, gy), size = tile, cornerRadius = corner,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(com.magstrem.core.designsystem.ActiveTheme.tokens.focusRingWidth.toPx()),
                            )
                        }
                        .padding(horizontal = 10.dp),
                ) {
                    Column(Modifier.align(Alignment.CenterStart), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (look.sportDots && p != null && p.isSport() && airing && game == null) Box(
                                (if (badgeBacking != null) Modifier.background(badgeBacking, CircleShape).padding(2.dp) else Modifier).size(5.dp).clip(CircleShape).background(MagColors.Live),
                            )
                            // The score of the game this channel shows, on the programme airing now.
                            // Wide enough cells also show both teams' crests.
                            if (airing && game != null && w > 110.dp) com.magstrem.core.designsystem.LiveScorePill(game, logos = w > 230.dp)
                            if (replayable && w > 40.dp) Icon(MagIcons.History, contentDescription = "Catch-up", tint = if (focused) MagColors.FocusText else if (coloured) MagColors.Text else MagColors.Sky, modifier = Modifier.size(12.dp))
                            // Colours are produced at draw time (ColorProducer): a theme change repaints the cell, it does not recompose it.
                            if (look.startTimes && !timesLine && p != null && w > 70.dp) androidx.compose.foundation.text.BasicText(
                                timeFmt.format(Date(p.startMillis)), style = MaterialTheme.typography.bodyMedium.copy(fontSize = MagType.atLeast(12.sp * scale)),
                                color = { if (focused) MagColors.FocusMute else if (hue != null) quiet() else MagColors.Mute }, maxLines = 1, softWrap = false,
                            )
                            // Placeholder blocks (no guide data for the channel) read as such: italic and quiet.
                            androidx.compose.foundation.text.BasicText(
                                p?.title ?: if (loaded) "No information" else "…",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = MagType.atLeast(14.sp * scale), fontWeight = if (p?.synthetic == true) FontWeight.Medium else FontWeight.SemiBold,
                                    fontStyle = if (p?.synthetic == true) androidx.compose.ui.text.font.FontStyle.Italic else null,
                                ),
                                maxLines = titleLines, overflow = TextOverflow.Ellipsis, softWrap = titleLines > 1,
                                color = { when { focused -> MagColors.FocusText; p == null -> MagColors.Dim; p.synthetic -> MagColors.Mute; else -> MagColors.Text } },
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (p != null && w > 140.dp) {
                                // What the guide says about the programme: live broadcast, new episode, and a 4K channel.
                                if (p.isLive && airing && game == null) CellBadge("Live", MagColors.Live, badgeBacking)
                                if (p.isNew) CellBadge("New", if (focused) MagColors.FocusText else MagColors.Sky, badgeBacking)
                                if (airing && c.quality == com.magstrem.core.model.StreamQuality.UHD) CellBadge("4K", if (focused) MagColors.FocusText else if (coloured) MagColors.Text else MagColors.TextSecondary, badgeBacking)
                            }
                        }
                        // Its times, quieter, under the title.
                        if (timesLine && p != null && !p.synthetic && w > 70.dp) androidx.compose.foundation.text.BasicText(
                            timeFmt.format(Date(p.startMillis)) + " – " + timeFmt.format(Date(p.stopMillis)),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = MagType.atLeast(11.5.sp * scale), fontFeatureSettings = "tnum"),
                            color = quiet, maxLines = 1, softWrap = false,
                        )
                    }
                    // Reminder and recording marks in the cell's top corner.
                    if (p != null && w > 60.dp && (p.startMillis in reminderStarts || p.startMillis in recordStarts)) Row(
                        Modifier.align(Alignment.TopEnd).padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (p.startMillis in reminderStarts) Icon(MagIcons.Bell, contentDescription = "Reminder set", tint = if (focused) MagColors.FocusText else MagColors.Text, modifier = Modifier.size(13.dp))
                        if (p.startMillis in recordStarts) Text(
                            "● REC", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Live,
                            modifier = if (badgeBacking != null) Modifier.background(badgeBacking, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp) else Modifier,
                        )
                    }
                }
                }
            }
        }
    }
}

/** What the old Live TV screen's channel menu offered: favourite, hide, and matching the channel to guide data. */
@Composable
private fun ChannelActions(row: LogicalChannel, onFavorite: () -> Unit, onHide: () -> Unit, onAssignGuide: () -> Unit, onRecordAt: () -> Unit) {
    MagButton("Record at a set time", onRecordAt)
    MagButton(if (row.primary.isFavorite) "Remove from Favourites" else "Add to Favourites", onFavorite)
    MagButton("Assign guide data", onAssignGuide)
    MagButton("Hide channel", onHide)
    LocalChannelLock.current?.let { (label, onLock) -> MagButton(label, onLock) }
    // A guide that runs early or late for this channel: move it in half hours (its own setting wins over the playlist's).
    LocalGuideTime.current?.let { g ->
        MagButton("Guide −30 min", { g.shift(-com.magstrem.core.model.GuideFixes.OFFSET_STEP_MINUTES) })
        MagButton("Guide +30 min", { g.shift(com.magstrem.core.model.GuideFixes.OFFSET_STEP_MINUTES) })
        if (g.ownSetting) MagButton("Reset guide time (${com.magstrem.core.model.GuideFixes.offsetLabel(g.minutes)})", g.reset)
        else if (g.minutes != 0) Text("Guide time ${com.magstrem.core.model.GuideFixes.offsetLabel(g.minutes)} (playlist)", style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary)
    }
}

/** The lock button for the channel in the details panel ("Lock channel" / "Unlock channel"); null when locks cannot be set. */
private val LocalChannelLock = androidx.compose.runtime.staticCompositionLocalOf<Pair<String, () -> Unit>?> { null }

/** The channel's guide time correction in its options: the minutes now, move by a half hour, back to the playlist's. */
private data class GuideTimeAction(val minutes: Int, val ownSetting: Boolean, val shift: (Int) -> Unit, val reset: () -> Unit)
private val LocalGuideTime = androidx.compose.runtime.staticCompositionLocalOf<GuideTimeAction?> { null }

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
    onRecordAt: () -> Unit,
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
                if (p != null) Text("${fmt.format(Date(p.startMillis))} – ${fmt.format(Date(p.stopMillis))}\u2003placeholder", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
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
                    ChannelActions(row, onFavorite, onHide, onAssignGuide, onRecordAt)
                    MagButton("Close", onClose)
                }
                return@Column
            }
            Text(p.title, style = MaterialTheme.typography.headlineLarge)
            p.subTitle?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary) }
            Text(
                "${row.primary.name}\u2003${fmt.format(Date(p.startMillis))} – ${fmt.format(Date(p.stopMillis))}" + (p.episodeNumber?.let { "\u2003$it" } ?: ""),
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
                ChannelActions(row, onFavorite, onHide, onAssignGuide, onRecordAt)
                MagButton("Close", onClose)
            }
            recording?.let { Text(if (it.state == RecordingState.RECORDING) "● Recording now" else "● Recording scheduled", color = MagColors.Live, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** A small label inside a guide cell: LIVE, NEW, 4K. */
@Composable
private fun CellBadge(text: String, color: Color, backing: Color? = null) {
    Text(
        text, maxLines = 1, softWrap = false,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color,
        modifier = (if (backing != null) Modifier.background(backing, RoundedCornerShape(2.dp)) else Modifier)
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(2.dp)).padding(horizontal = 3.dp),
    )
}

/** The guide's glass panels (the player's glass), a little lighter so the screen behind reads through. */
private val GuideGlassShape = RoundedCornerShape(6.dp)
private val GuideGlass get() = MagColors.Glass.copy(alpha = 0.78f)

/** The top of the full guide (picture and programme), and its height with a sports group's scores. */
private val TOP_HEIGHT = 168.dp
private val TOP_SPORTS = 204.dp
/** Moves in time further than this jump straight there (a day tab, a search result) instead of sliding. */
private const val SLIDE_MAX_MS = 6 * 3_600_000L

/** The bar over the guide: the group shown, the day tabs (OK jumps the grid to that day), and the clock. */
@Composable
private fun GuideDayBar(group: String, days: List<Long>, selected: Long, clock: Boolean, fmt: DateFormat, onDay: (Long) -> Unit) {
    val now by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(15_000); value = System.currentTimeMillis() } }
    // With the whole width in use the panels reach the sides; the words above them keep the small edge.
    val edge = if (ScreenEdges.fullWidth) ScreenEdges.EDGE else 0.dp
    Row(Modifier.fillMaxWidth().height(46.dp).padding(start = edge, end = edge, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Live TV", style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = MagColors.Text, modifier = Modifier.padding(start = 4.dp))
        Text(
            "\u2003$group", style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp), color = MagColors.TextSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp).padding(end = 18.dp),
        )
        Row(Modifier.weight(1f).focusGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            days.forEach { d ->
                val on = d == selected
                MagFocusSurface(
                    onClick = { onDay(d) }, shape = RoundedCornerShape(2.dp), border = null, focusedScale = 1.06f,
                    container = if (on) MagColors.Sky.copy(alpha = 0.2f) else Color.Transparent,
                ) {
                    val focused = LocalMagFocused.current
                    Text(
                        GuideDays.label(d, now), maxLines = 1,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        color = when { focused -> MagColors.FocusText; on -> MagColors.Sky; else -> MagColors.TextSecondary },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (clock) Text(
            fmt.format(Date(now)), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = MagColors.Text,
            modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(GuideGlass).border(1.dp, MagColors.Line, RoundedCornerShape(2.dp)).padding(horizontal = 14.dp, vertical = 5.dp),
        )
    }
}

/**
 * What the channel in the guide's picture is doing when it is not simply playing: a failure, a reconnect, or a wait
 * that lasts. Without it a channel that will not play looks like a black box until it is opened full screen.
 */
@Composable
private fun PreviewStatus(controller: com.magstrem.core.player.LivePlayerController) {
    val state by controller.state.collectAsStateWithLifecycle()
    // A short wait is normal on every channel change: only one that lasts is worth a word.
    val waitedLong by produceState(false, state.phase, state.channelId) {
        value = false
        if (state.phase == com.magstrem.core.player.PlaybackPhase.BUFFERING || state.phase == com.magstrem.core.player.PlaybackPhase.LOADING) {
            kotlinx.coroutines.delay(PreviewNote.LONG_WAIT_MS)
            value = true
        }
    }
    val note = PreviewNote.of(state.phase, state.error, state.recoveryNote, state.retryAttempt, waitedLong, state.reconnectInSec) ?: return
    Box(Modifier.fillMaxSize()) {
        Text(
            note, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(4.dp))
                .background(MagColors.scrim(0.75f)).padding(horizontal = 10.dp, vertical = 4.dp).testTag("guide-preview-status"),
        )
    }
}

/** The words for [PreviewStatus] (pure, unit-tested). */
internal object PreviewNote {
    const val LONG_WAIT_MS = 2_500L

    fun of(
        phase: com.magstrem.core.player.PlaybackPhase, error: String?, recovery: String?, attempt: Int, waitedLong: Boolean,
        reconnectInSec: Int? = null,
    ): String? = when (phase) {
        com.magstrem.core.player.PlaybackPhase.ERROR -> {
            val why = error?.takeIf { it.isNotBlank() } ?: "This channel did not play"
            // The countdown first: the pill has two lines, and a long reason is the part that may be cut.
            if (reconnectInSec != null) "Trying again in ${com.magstrem.core.player.AutoReconnect.waitLabel(reconnectInSec)}. $why" else why
        }
        com.magstrem.core.player.PlaybackPhase.RECOVERING -> recovery ?: "Reconnecting (attempt $attempt)…"
        com.magstrem.core.player.PlaybackPhase.BUFFERING, com.magstrem.core.player.PlaybackPhase.LOADING ->
            if (waitedLong) recovery ?: "Still loading…" else null
        else -> null
    }
}

/**
 * The top of the full guide. Left, the picture: the channel playing in the guide, or until then the programme's
 * artwork or the channel's logo, with what OK does. Right, the programme under the cursor: its title, the channel,
 * times and time left with a progress bar, and the plot; a sports group adds the scores of the games on now.
 */
@Composable
private fun GuideTop(
    row: LogicalChannel?, programme: EpgProgramme?, previewing: Boolean, video: @Composable () -> Unit, okHint: Boolean,
    fmt: DateFormat, look: com.magstrem.core.model.GuideLook, sports: SportsHeader?,
) {
    val shape = RoundedCornerShape(5.dp)
    Row(Modifier.fillMaxWidth().height(if (sports != null) TOP_SPORTS else TOP_HEIGHT).padding(bottom = 8.dp)) {
        Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(shape).background(MagColors.Night).border(1.dp, MagColors.Line, shape).testTag("guide-picture")) {
            Crossfade(programme?.iconUrl, animationSpec = MagMotion.standard(), label = "picture") { key ->
                if (key != null) AsyncImage(model = key, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else if (!previewing && row != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ChannelLogo(row.primary.logoUrl, row.primary.name, size = 52.dp, alternates = row.logoAlternates)
                }
            }
            video()
            if (!previewing && row != null) Text(
                if (okHint) "OK to watch here" else "OK to watch",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = MagColors.Text, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.scrim(0.7f)).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.weight(1f).fillMaxHeight().clip(shape).background(GuideGlass).border(1.dp, MagColors.Line, shape)
                // An accent edge on the left, as the cursor's colour.
                .drawBehind { drawRect(MagColors.Sky, size = Size(3.dp.toPx(), size.height)) }
                .padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                val star: @Composable () -> Unit = {
                    Icon(
                        MagIcons.Star, contentDescription = if (row?.primary?.isFavorite == true) "Favourite" else null,
                        tint = if (row?.primary?.isFavorite == true) MagColors.Amber else MagColors.Mute, modifier = Modifier.padding(start = 12.dp).size(18.dp),
                    )
                }
                Crossfade(targetState = row to programme, animationSpec = MagMotion.quick(), label = "info", modifier = Modifier.fillMaxWidth()) { (r, p) ->
                    HeaderInfo(r, p, fmt, look, star, groupLabel = {}, descriptionLines = if (sports != null) 1 else 2, titleSize = 22.sp)
                }
                if (sports != null) SportsPanel(sports, fmt, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/** The remote's keys in the guide and what they do, in one quiet line along the bottom. */
@Composable
private fun GuideKeyHints(catchup: Boolean) {
    val hints = buildList {
        add("OK" to "Play")
        add("Hold OK" to "Options")
        add("LEFT" to "Groups")
        add("PLAY" to "Back to now")
        add("CH +/−" to "Page")
        if (catchup) add("REW" to "Earlier")
        add("0–9" to "Channel number")
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, end = if (ScreenEdges.fullWidth) ScreenEdges.EDGE else 0.dp).height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
    ) {
        hints.forEach { (key, action) ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(key, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.TextSecondary, maxLines = 1)
                Text(action, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1)
            }
        }
    }
}
