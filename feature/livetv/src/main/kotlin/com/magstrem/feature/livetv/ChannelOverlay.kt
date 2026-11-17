package com.magstrem.feature.livetv

import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import com.magstrem.core.designsystem.BackLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.ProvideTvScroll
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TvScroll
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.StreamQuality
import kotlinx.coroutines.launch
import java.text.DateFormat

/** One line of the group list: a shortcut (Favourites, Recent, All channels) or a playlist group. */
@Immutable
data class ChannelGroupRow(val id: Long, val name: String, val count: Int?)

/**
 * The channels the list shows and the group they belong to (so the screen never mistakes one group's list for
 * another's). Each entry is one row: a channel with its versions (HD, FHD, 4K, backup) when there are several.
 */
@Immutable
data class ChannelPage(val group: Long, val entries: List<com.magstrem.core.model.LogicalChannel>) {
    val ids: List<Long> get() = entries.map { it.primary.id }
}

/** Pure rules of the channel list, kept apart from the UI so they are unit-tested. */
object ChannelListFocus {
    /**
     * Live sport first while there is any (games on now, then the viewer's teams), then the shortcuts, then the
     * playlist's groups. Recent has no count (it is a moving list).
     */
    fun groupRows(groups: List<ChannelCategory>, favourites: Int, liveGames: Int = 0, myTeams: Int = 0): List<ChannelGroupRow> = buildList {
        if (liveGames > 0) add(ChannelGroupRow(PlayerViewModel.LIVE_GAMES, "Live games", liveGames))
        if (myTeams > 0) add(ChannelGroupRow(PlayerViewModel.MY_TEAMS, "My teams", myTeams))
        add(ChannelGroupRow(PlayerViewModel.FAVOURITES, "Favourites", favourites))
        add(ChannelGroupRow(PlayerViewModel.RECENT, "Recent", null))
        add(ChannelGroupRow(PlayerViewModel.ALL_CHANNELS, "All channels", groups.sumOf { it.channelCount }))
        groups.forEach { add(ChannelGroupRow(it.id, it.name, it.channelCount)) }
    }

    /** Where the cursor lands in a group's list: where it was left, else the channel playing, else the first. */
    fun landing(ids: List<Long>, remembered: Long?, playing: Long?): Long? = when {
        remembered != null && remembered in ids -> remembered
        playing != null && playing in ids -> playing
        else -> ids.firstOrNull()
    }

    /** The channel a page key (CH+/CH−, Page up/down) moves to: a screenful on, stopping at either end. */
    fun page(ids: List<Long>, from: Long?, delta: Int): Long? {
        if (ids.isEmpty()) return null
        val i = ids.indexOf(from).takeIf { it >= 0 } ?: 0
        return ids[(i + delta).coerceIn(0, ids.lastIndex)]
    }

    /** Rows above the cursor when the list opens on a channel, matching the anchored scrolling. */
    const val ROWS_ABOVE = 3
    /** Channels per page key. */
    const val PAGE = 8
}

/** Long-press actions on a channel in the list. */
enum class QuickAction(val label: String) { FAVOURITE("Add to Favourites"), UNFAVOURITE("Remove from Favourites"), RECORD("Record what's on"), MULTIVIEW("Watch in MultiView"), HIDE("Hide channel") }

/**
 * The channel list over the picture: groups on the left, the highlighted group's channels beside them, and the
 * picture still playing on the right with what is on the focused channel.
 *
 * Focus rules (each by channel and group id, never by list position):
 *  - opening lands on the channel playing, in its group;
 *  - resting on a group shows its channels after a short pause; Right or OK enters them on the channel last
 *    visited there, else the channel playing, else the first;
 *  - Left from any channel returns to the group that list belongs to, wherever it is in the group list;
 *  - Left on the groups does what the viewer chose (open the guide, or close);
 *  - Up at the top and Down at the bottom of either list stay put; nothing can wander out of the panes;
 *  - CH+/CH− and Page up/down in the channels jump eight at a time.
 */
@Composable
internal fun ChannelOverlay(
    groups: List<ChannelGroupRow>,
    page: ChannelPage,
    now: Map<String, EpgProgramme>,
    /** Live games by the channel showing each. */
    games: Map<Long, Fixture>,
    playingId: Long?,
    playingGroup: Long,
    /** Changes every time the list opens: focus then goes to the channel playing. */
    openToken: Int,
    /** Games MultiView may show at once from this list (0: not offered; the account's connections are unknown or 1). */
    multiViewSlots: Int,
    landing: (group: Long, entries: List<LogicalChannel>) -> Long?,
    onHighlightGroup: (Long) -> Unit,
    onCommitGroup: (Long) -> Unit,
    onChannelFocused: (group: Long, channelId: Long) -> Unit,
    onOk: (LogicalChannel) -> Unit,
    onVersion: (Channel) -> Unit,
    onAction: (QuickAction, Channel) -> Unit,
    onMultiView: (List<Long>) -> Unit,
    onLeftFromGroups: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val groupList = rememberLazyListState()
    val channelList = rememberLazyListState()
    val groupFocus = remember { FocusRequester() }
    val channelFocus = remember { FocusRequester() }
    // The row that carries [channelFocus]; moving it and requesting focus is how the cursor is placed.
    var target by remember { mutableStateOf<Long?>(null) }
    // Set when the cursor should go into the channel list once the list of [enterGroup] is on screen.
    var enterGroup by remember { mutableStateOf<Long?>(null) }
    var focused by remember { mutableStateOf<LogicalChannel?>(null) }
    var actionsFor by remember { mutableStateOf<Channel?>(null) }
    var versionsFor by remember { mutableStateOf<LogicalChannel?>(null) }
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    // The live progress bars read this clock in the draw phase: a minute tick repaints them without recomposing rows.
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); clock.longValue = System.currentTimeMillis() } }
    val sportsGroup = page.group == PlayerViewModel.LIVE_GAMES || page.group == PlayerViewModel.MY_TEAMS
    val showMultiView = sportsGroup && multiViewSlots >= 2 && page.entries.size >= 2
    // The MultiView row sits above the channels; list indexes shift by one when it is there.
    val offset = if (showMultiView) 1 else 0

    fun focusChannel(id: Long?) {
        if (id == null) return
        target = id
        val index = page.entries.indexOfFirst { it.primary.id == id }
        scope.launch {
            if (index >= 0) channelList.scrollToItem((index + offset - ChannelListFocus.ROWS_ABOVE).coerceAtLeast(0))
            channelFocus.requestWhenReady()
        }
    }

    fun focusGroups() {
        val index = groups.indexOfFirst { it.id == page.group }
        scope.launch {
            if (index >= 0) groupList.scrollToItem((index - ChannelListFocus.ROWS_ABOVE).coerceAtLeast(0))
            groupFocus.requestWhenReady()
        }
    }

    LaunchedEffect(openToken) { enterGroup = playingGroup }
    // Enter the channel list once it shows the group asked for (the list follows the database a moment later).
    LaunchedEffect(enterGroup, page) {
        val g = enterGroup ?: return@LaunchedEffect
        if (page.group != g) return@LaunchedEffect
        enterGroup = null
        if (page.entries.isEmpty()) focusGroups() else focusChannel(landing(g, page.entries))
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val groupsWidth = maxWidth * 0.28f
        val channelsWidth = maxWidth * 0.42f
        Row(Modifier.fillMaxHeight()) {
            // ---- Groups ----
            Column(
                Modifier.width(groupsWidth).fillMaxHeight()
                    .background(Brush.horizontalGradient(0f to MagColors.panel(0.96f), 1f to MagColors.panel(0.92f)))
                    .padding(top = 26.dp, start = 22.dp, end = 10.dp),
            ) {
                Tag("Groups", Modifier.padding(start = 8.dp, bottom = 8.dp))
                LazyColumn(
                    state = groupList,
                    modifier = Modifier.fillMaxSize()
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.DirectionLeft -> { onLeftFromGroups(); true }
                                else -> false
                            }
                        }
                        // Up at the top and Down at the bottom stay in the list; Right goes only to the channels.
                        .focusProperties {
                            onExit = {
                                when (requestedFocusDirection) {
                                    FocusDirection.Up, FocusDirection.Down -> cancelFocusChange()
                                    else -> Unit
                                }
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(groups, key = { it.id }, contentType = { "group" }) { g ->
                        GroupLine(
                            g, shown = g.id == page.group, playing = g.id == playingGroup,
                            modifier = (if (g.id == page.group) Modifier.focusRequester(groupFocus) else Modifier)
                                .onFocusChanged { if (it.isFocused) onHighlightGroup(g.id) }
                                .onPreviewKeyEvent { e ->
                                    // Right (like OK) enters this group's channels at once, never the list shown a moment before.
                                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onCommitGroup(g.id); enterGroup = g.id; true } else false
                                },
                            onClick = { onCommitGroup(g.id); enterGroup = g.id },
                        )
                    }
                }
            }
            // ---- Channels ----
            Column(
                Modifier.width(channelsWidth).fillMaxHeight()
                    .background(Brush.horizontalGradient(0f to MagColors.panel(0.92f), 1f to MagColors.panel(0.85f)))
                    .padding(top = 26.dp, start = 10.dp, end = 18.dp),
            ) {
                Tag(groups.firstOrNull { it.id == page.group }?.name ?: "Channels", Modifier.padding(start = 8.dp, bottom = 8.dp))
                if (page.entries.isEmpty()) {
                    Text(
                        when (page.group) {
                            PlayerViewModel.FAVOURITES -> "No favourites yet. Hold OK on a channel to add it."
                            PlayerViewModel.LIVE_GAMES, PlayerViewModel.MY_TEAMS -> "No live games on your channels right now."
                            else -> "No channels here."
                        },
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(8.dp),
                    )
                } else ProvideTvScroll(remember { TvScroll.anchored(0.35f) }) {
                    LazyColumn(
                        state = channelList,
                        modifier = Modifier.fillMaxSize()
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val ids = page.ids
                                when (e.key) {
                                    Key.DirectionLeft -> { focusGroups(); true }
                                    // Right on a channel with several versions lists them; otherwise nothing is to the right: stay.
                                    Key.DirectionRight -> { focused?.takeIf { it.variants.size > 1 }?.let { versionsFor = it }; true }
                                    Key.ChannelUp, Key.PageUp -> { focusChannel(ChannelListFocus.page(ids, focused?.primary?.id, -ChannelListFocus.PAGE)); true }
                                    Key.ChannelDown, Key.PageDown -> { focusChannel(ChannelListFocus.page(ids, focused?.primary?.id, ChannelListFocus.PAGE)); true }
                                    else -> false
                                }
                            }
                            .focusProperties {
                                onExit = {
                                    when (requestedFocusDirection) {
                                        FocusDirection.Up, FocusDirection.Down -> cancelFocusChange()
                                        else -> Unit
                                    }
                                }
                            },
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        if (showMultiView) item(key = "multiview", contentType = "action") {
                            val n = minOf(multiViewSlots, page.entries.size)
                            MagFocusSurface(
                                onClick = { onMultiView(page.entries.take(n).map { it.primary.id }) }, shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f,
                                container = MagColors.Sky.copy(alpha = 0.10f), modifier = Modifier.fillMaxWidth().height(44.dp),
                            ) {
                                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(MagIcons.MultiView, contentDescription = null, modifier = Modifier.size(14.dp), tint = MagColors.Sky)
                                    Text("Watch the first $n together in MultiView", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                }
                            }
                        }
                        items(page.entries, key = { it.primary.id }, contentType = { "channel" }) { entry ->
                            val ch = entry.primary
                            val playingHere = entry.variants.any { it.id == playingId }
                            ChannelLine(
                                ch, now[ch.remoteId], playing = playingHere, versions = entry.variants.size,
                                game = entry.variants.firstNotNullOfOrNull { games[it.id] }, clock = clock, fmt = fmt,
                                modifier = (if (ch.id == target) Modifier.focusRequester(channelFocus) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) { focused = entry; target = ch.id; onChannelFocused(page.group, ch.id) }
                                    },
                                onClick = { onOk(entry) },
                                onLongClick = { actionsFor = ch },
                            )
                        }
                    }
                }
            }
        }
        // ---- What is on the focused channel, over the picture ----
        val shownEntry = focused
        if (shownEntry != null && versionsFor == null) {
            val ch = shownEntry.primary
            val p = now[ch.remoteId]
            val game = shownEntry.variants.firstNotNullOfOrNull { games[it.id] }
            GlassPanel(Modifier.align(Alignment.TopEnd).padding(top = 26.dp, end = 26.dp).width(maxWidth * 0.27f)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${ch.number}  ${ch.name}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    game?.let { g -> ScorePill(g, large = true) }
                    if (p != null) {
                        Text(p.title, style = MaterialTheme.typography.bodyLarge, color = MagColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${fmt.format(java.util.Date(p.startMillis))} – ${fmt.format(java.util.Date(p.stopMillis))}", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
                    } else Text("No programme information", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
                    Text(
                        listOfNotNull(
                            if (shownEntry.variants.any { it.id == playingId }) "Playing · OK closes the list" else "OK switches",
                            "Right: ${shownEntry.variants.size} versions".takeIf { shownEntry.variants.size > 1 },
                            "hold OK for more",
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MagColors.Mute,
                    )
                }
            }
        }
        // ---- Versions of the focused channel (Right), beside the list ----
        versionsFor?.let { entry ->
            VersionsFlyout(
                entry, playingId,
                onPick = { v -> versionsFor = null; onVersion(v) },
                onClose = { versionsFor = null; focusChannel(entry.primary.id) },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 26.dp, end = 26.dp).width(maxWidth * 0.27f),
            )
        }
        actionsFor?.let { ch ->
            QuickActions(
                ch,
                onPick = { a -> actionsFor = null; onAction(a, ch); focusChannel(focused?.primary?.id ?: ch.id) },
                onDismiss = { actionsFor = null; focusChannel(focused?.primary?.id ?: ch.id) },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/** A channel's versions (Right on its row): quality and name; OK plays one; Left or Back returns to the row. */
@Composable
private fun VersionsFlyout(entry: LogicalChannel, playingId: Long?, onPick: (Channel) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    BackLayer(onBack = onClose)
    GlassPanel(modifier) {
        Column(
            Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) { onClose(); true } else false },
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Tag("Versions of ${entry.primary.name}")
            entry.variants.forEachIndexed { i, v ->
                MagFocusSurface(
                    onClick = { onPick(v) }, shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f,
                    container = if (v.id == playingId) MagColors.Sky.copy(alpha = 0.14f) else MagColors.overlay(0.06f),
                    modifier = Modifier.fillMaxWidth().height(40.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .focusProperties { onExit = { if (requestedFocusDirection != FocusDirection.Up && requestedFocusDirection != FocusDirection.Down) cancelFocusChange() } },
                ) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (v.quality.label.isNotEmpty()) MicroBadge(v.quality.label)
                        Text(v.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (v.id == playingId) Icon(MagIcons.Play, contentDescription = "Playing", modifier = Modifier.size(10.dp), tint = MagColors.Sky)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScorePill(game: Fixture, large: Boolean = false) = com.magstrem.core.designsystem.LiveScorePill(game, large = large)

@Composable
private fun GroupLine(g: ChannelGroupRow, shown: Boolean, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    MagFocusSurface(
        onClick = onClick, shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f,
        container = if (shown) MagColors.Sky.copy(alpha = 0.14f) else Color.Transparent,
        modifier = modifier.fillMaxWidth().height(40.dp).semantics { selected = shown },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val icon = when (g.id) {
                PlayerViewModel.FAVOURITES -> MagIcons.Star
                PlayerViewModel.RECENT -> MagIcons.History
                PlayerViewModel.LIVE_GAMES -> MagIcons.Sports
                PlayerViewModel.MY_TEAMS -> MagIcons.Heart
                else -> MagIcons.Channels
            }
            val live = g.id == PlayerViewModel.LIVE_GAMES || g.id == PlayerViewModel.MY_TEAMS
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = if (shown || live) MagColors.Sky else MagColors.Mute)
            Text(
                g.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = if (shown || live) FontWeight.SemiBold else FontWeight.Medium),
            )
            if (playing) Icon(MagIcons.Play, contentDescription = "Playing", modifier = Modifier.size(10.dp), tint = MagColors.Sky)
            g.count?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = if (live) MagColors.Live else MagColors.Mute) }
        }
    }
}

@Composable
private fun ChannelLine(
    ch: Channel,
    programme: EpgProgramme?,
    playing: Boolean,
    versions: Int,
    game: Fixture?,
    clock: androidx.compose.runtime.LongState,
    fmt: DateFormat,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val density = com.magstrem.core.designsystem.LocalChannelRowDensity.current
    MagFocusSurface(
        onClick = onClick, onLongClick = onLongClick, shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f,
        container = if (playing) MagColors.Sky.copy(alpha = 0.12f) else MagColors.overlay(0.05f),
        modifier = modifier.fillMaxWidth().height(density.heightDp.dp),
    ) {
        // Hierarchy (YouTube TV lineage): number (quiet, tabular), name, what is on, live progress; the logo is
        // small and only where the row has room. The channel playing now gets an accent bar on the left and a dot.
        Row(
            Modifier.fillMaxSize()
                .then(if (playing) Modifier.drawBehind { drawRect(MagColors.Sky, size = Size(2.dp.toPx(), size.height)) } else Modifier)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(ch.number.toString(), Modifier.width(38.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge, color = MagColors.TextSecondary, maxLines = 1)
            if (density != com.magstrem.core.model.ChannelRowDensity.COMPACT) ChannelLogo(ch.logoUrl, ch.name, size = 24.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ch.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (playing) Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MagColors.Live).semantics { contentDescription = "Playing" })
                    if (ch.quality.rank >= StreamQuality.HD.rank) MicroBadge(ch.quality.label)
                    if (versions > 1) MicroBadge("$versions versions ›")
                    if ((ch.catchupDays ?: 0) > 0) MicroBadge("Catch-up")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    game?.let { ScorePill(it) }
                    Text(
                        programme?.title ?: "", Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary,
                        // Two lines where the row is tall enough (Poster), one otherwise.
                        maxLines = if (density == com.magstrem.core.model.ChannelRowDensity.POSTER) 2 else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // The live progress of the programme on now, drawn (not composed) from the shared clock.
                if (programme != null) Spacer(
                    Modifier.padding(top = 4.dp).fillMaxWidth().height(2.dp).drawBehind {
                        val span = (programme.stopMillis - programme.startMillis).coerceAtLeast(1)
                        val f = ((clock.longValue - programme.startMillis).toFloat() / span).coerceIn(0f, 1f)
                        drawRoundRect(MagColors.overlay(0.15f), cornerRadius = CornerRadius(1.dp.toPx()))
                        drawRoundRect(MagColors.Sky, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(1.dp.toPx()), topLeft = Offset.Zero)
                    },
                )
            }
        }
    }
}

@Composable
private fun MicroBadge(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.TextSecondary,
        modifier = Modifier.background(MagColors.overlay(0.12f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** Hold OK on a channel: a short list of actions; Back or a choice returns the cursor to the same channel. */
@Composable
private fun QuickActions(ch: Channel, onPick: (QuickAction) -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    BackLayer(onBack = onDismiss)
    val actions = listOf(if (ch.isFavorite) QuickAction.UNFAVOURITE else QuickAction.FAVOURITE, QuickAction.RECORD, QuickAction.MULTIVIEW, QuickAction.HIDE)
    GlassPanel(modifier.width(380.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ch.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
            actions.forEachIndexed { i, a ->
                MagFocusSurface(
                    onClick = { onPick(a) }, shape = RoundedCornerShape(8.dp), border = null, focusedScale = 1.02f, container = MagColors.overlay(0.06f),
                    modifier = Modifier.fillMaxWidth().height(40.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .focusProperties { onExit = { if (requestedFocusDirection != FocusDirection.Up && requestedFocusDirection != FocusDirection.Down) cancelFocusChange() } },
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) { Text(a.label, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}
