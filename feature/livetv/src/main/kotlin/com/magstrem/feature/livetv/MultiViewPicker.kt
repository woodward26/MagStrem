package com.magstrem.feature.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.playback.MultiViewTitles
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.model.metaLine

/** The picker's tabs, as chips above its lists: three of channels, then films and series, then one search for both. */
enum class PickerFilter(val label: String, val channels: Boolean) {
    RECENT("Recent", true), SPORTS("Sports", true), ALL("All channels", true), TITLES("Movies & series", false), SEARCH("Search", false),
}

/** Pure rules of the MultiView channel picker (unit-tested). */
object MultiViewPicking {
    /** Opens on Sports while games are on, else on every channel. */
    fun defaultFilter(liveSportIds: Set<Long>): PickerFilter = if (liveSportIds.isEmpty()) PickerFilter.ALL else PickerFilter.SPORTS

    /**
     * The channels a filter shows: Recent in the order they were watched (most recent first, at most 15), Sports the
     * channels with a live game on now, All in the provider's order.
     */
    fun filtered(channels: List<Channel>, filter: PickerFilter, recentIds: List<Long>, liveSportIds: Set<Long>): List<Channel> = when (filter) {
        PickerFilter.ALL -> channels
        PickerFilter.TITLES, PickerFilter.SEARCH -> emptyList()
        PickerFilter.SPORTS -> channels.filter { it.id in liveSportIds }
        PickerFilter.RECENT -> {
            val byId = channels.associateBy { it.id }
            recentIds.mapNotNull { byId[it] }.take(15)
        }
    }

    /** "All" first, then the channels' groups in the order they first appear; null id = All. */
    fun categories(channels: List<Channel>): List<Pair<String?, String>> =
        listOf<Pair<String?, String>>(null to "All") + channels.mapNotNull { it.categoryName?.takeIf { n -> n.isNotBlank() } }.distinct().map { it to it }

    fun channelsIn(channels: List<Channel>, category: String?): List<Channel> =
        if (category == null) channels else channels.filter { it.categoryName == category }

    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")
    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(marks, "")

    /**
     * The channel search bar: every word typed appears in the name (any case, accents ignored), or a number typed
     * starts the channel's number. Blank shows them all.
     */
    fun matching(channels: List<Channel>, query: String): List<Channel> {
        val q = norm(query.trim())
        if (q.isEmpty()) return channels
        if (q.all { it.isDigit() }) return channels.filter { it.number.toString().startsWith(q) || norm(it.name).contains(q) }
        val words = q.split(spaces)
        return channels.filter { ch -> norm(ch.name).let { n -> words.all { w -> n.contains(w) } } }
    }

    /** What the picker lists from a search: what plays (films, episodes, videos) and what opens to episodes (series, seasons). */
    fun offered(item: MediaItem): Boolean = item.isPlayable || opens(item)

    /** Series and seasons open to their seasons and episodes instead of playing. */
    fun opens(item: MediaItem): Boolean = item.type == MediaType.SERIES || item.type == MediaType.SEASON

    /** A title as one line: "Show  S2 E5  Episode", "Film (2019)", "Season 2". */
    fun titleLine(item: MediaItem): String = when (item.type) {
        MediaType.EPISODE -> listOfNotNull(item.seriesTitle?.takeIf { it.isNotBlank() }, item.displayTitle).metaLine()
        MediaType.SEASON, MediaType.SERIES -> item.title
        else -> item.title + (item.year?.let { " ($it)" } ?: "")
    }

    fun titleLine(e: ResumeEntry): String {
        val episode = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber}\u2003" else ""
        return e.seriesTitle?.takeIf { it.isNotBlank() }?.let { "$it\u2003$episode${e.title}" } ?: e.title
    }

    fun kind(item: MediaItem): String = when (item.type) {
        MediaType.MOVIE -> "Film"
        MediaType.SERIES -> "Series"
        MediaType.SEASON -> "Season"
        MediaType.EPISODE -> "Episode"
        else -> "Video"
    }

    /** A series' seasons and a season's episodes in number order; items without numbers keep the source's order. */
    fun ordered(children: List<MediaItem>): List<MediaItem> =
        children.sortedWith(compareBy<MediaItem> { it.seasonNumber ?: 0 }.thenBy { it.episodeNumber ?: 0 })

    /** Quality badges read from the channel's name (providers put them there): 4K/UHD, HDR. */
    fun badges(name: String): List<String> {
        val words = name.uppercase().split(Regex("[^A-Z0-9+]+")).toSet()
        return buildList {
            if ("UHD" in words || "4K" in words || "2160P" in words) add("UHD")
            if ("HDR" in words || "HDR10" in words || "HDR10+" in words || "DV" in words) add("HDR")
        }
    }
}

/**
 * The picker for a MultiView window: a glass panel on the right of the screen, so the windows keep playing beside it.
 * Tabs: Recent, Sports and All channels (groups in a narrow rail, the group's channels next to it, a search bar over
 * them), Movies & series (what is in progress, picked up where it was left), and Search (channels, films and series
 * from one search). A series opens to its seasons, a season to its episodes.
 *
 * Focus: Left in the channels goes to the groups; Right in the groups goes to the channels; Left in the groups, or
 * Back anywhere, closes the picker. In films and series, Left (or Back) goes up out of an opened series, then closes.
 * Up at the top reaches the search bar and the tabs; Down at the bottom stays in its list.
 */
@Composable
internal fun MultiViewPicker(
    allChannels: List<Channel>, onPick: (Channel) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    recentIds: List<Long> = emptyList(), liveSportIds: Set<Long> = emptySet(),
    titles: PickerTitles = PickerTitles(),
    onPickTitle: (MediaItem) -> Unit = {}, onResume: (ResumeEntry) -> Unit = {},
    onOpen: (MediaItem) -> Unit = {}, onUp: () -> Unit = {}, onSearch: (String) -> Unit = {},
) {
    var filter by remember { mutableStateOf(MultiViewPicking.defaultFilter(liveSportIds)) }
    var find by remember { mutableStateOf("") }
    val channels = remember(allChannels, filter, recentIds, liveSportIds, find) {
        MultiViewPicking.matching(MultiViewPicking.filtered(allChannels, filter, recentIds, liveSportIds), find)
    }
    val categories = remember(channels) { MultiViewPicking.categories(channels) }
    var category by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(filter) { category = null }
    val shown = remember(channels, category) { MultiViewPicking.channelsIn(channels, category) }
    val railFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(category) { listState.scrollToItem(0) }
    // Opens on the first channel; the Search tab on its field. Changing tabs leaves focus on the tab.
    LaunchedEffect(Unit) { runCatching { if (filter == PickerFilter.SEARCH) searchFocus.requestFocus() else listFocus.requestFocus() } }
    // Down at the bottom stays in its list; Up at the top reaches the search bar and the tabs.
    val stay = Modifier.focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }

    Box(
        modifier.fillMaxHeight().fillMaxWidth(0.46f)
            .background(Brush.horizontalGradient(listOf(MagColors.scrim(0.35f), MagColors.Glass)))
            .border(1.dp, MagColors.Line, RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp))
            .padding(top = 24.dp, bottom = 24.dp, start = 16.dp, end = 32.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Add to MultiView", style = MaterialTheme.typography.titleLarge, color = MagColors.Text, modifier = Modifier.weight(1f))
                Text("Back: cancel", style = MaterialTheme.typography.bodySmall, color = MagColors.Mute)
            }
            // Tabs: OK on one changes the lists below at once; Down goes on into them.
            Row(Modifier.tvRowGroup().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerFilter.entries.forEach { f ->
                    com.magstrem.core.designsystem.MagChip(f.label, selected = f == filter, onClick = { filter = f })
                }
            }
            when {
                filter.channels -> {
                    TvTextField(find, { find = it }, "Find a channel", Modifier.fillMaxWidth(), placeholder = "Name or number", imeAction = ImeAction.Search)
                    if (shown.isEmpty()) Text(
                        when {
                            find.isNotBlank() -> "No channel matches \"${find.trim()}\"."
                            filter == PickerFilter.SPORTS -> "No live games on your channels right now."
                            filter == PickerFilter.RECENT -> "No channels watched yet."
                            else -> "No channels."
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute,
                    )
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // ---- Groups ----
                        LazyColumn(
                            Modifier.width(112.dp).fillMaxHeight().then(stay)
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (e.key) {
                                        Key.DirectionLeft -> { onClose(); true }
                                        Key.DirectionRight -> { runCatching { listFocus.requestFocus() }; true }
                                        else -> false
                                    }
                                },
                            verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(4.dp),
                        ) {
                            items(categories, key = { it.first ?: "\u0000all" }) { (id, name) ->
                                PickerGroup(
                                    name, selected = id == category, onClick = { runCatching { listFocus.requestFocus() } },
                                    modifier = (if (id == category) Modifier.focusRequester(railFocus) else Modifier)
                                        .onFocusChanged { if (it.isFocused) category = id },
                                )
                            }
                        }
                        // ---- Channels ----
                        LazyColumn(
                            Modifier.weight(1f).fillMaxHeight().then(stay)
                                .onPreviewKeyEvent { e ->
                                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) { runCatching { railFocus.requestFocus() }; true }
                                    else if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) true
                                    else false
                                },
                            state = listState, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp),
                        ) {
                            items(shown, key = { it.id }) { ch ->
                                PickerChannel(ch, modifier = if (ch == shown.first()) Modifier.focusRequester(listFocus) else Modifier, onClick = { onPick(ch) })
                            }
                        }
                    }
                }
                else -> {
                    val browsing = titles.path.isNotEmpty()
                    if (filter == PickerFilter.SEARCH && !browsing) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvTextField(
                            titles.query, onSearch, "Search channels, films and series", Modifier.weight(1f).focusRequester(searchFocus),
                            placeholder = "e.g. news, a film's name", imeAction = ImeAction.Search,
                        )
                        if (titles.searching) com.magstrem.core.designsystem.LoadingSpinner(size = 24.dp)
                    }
                    if (browsing) Text(
                        titles.path.joinToString(" › ") { it.title } + ". Left: back",
                        style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    TitleList(filter, titles, listFocus, stay, onPick, onPickTitle, onResume, onOpen, onUp)
                }
            }
        }
    }
}

/** The films-and-series side of the picker: in progress, search results, or an opened series' seasons and episodes. */
@Composable
private fun TitleList(
    filter: PickerFilter, titles: PickerTitles, listFocus: FocusRequester, stay: Modifier,
    onPick: (Channel) -> Unit, onPickTitle: (MediaItem) -> Unit, onResume: (ResumeEntry) -> Unit, onOpen: (MediaItem) -> Unit, onUp: () -> Unit,
) {
    val browsing = titles.path.isNotEmpty()
    val note = when {
        browsing && titles.loading -> "Loading…"
        browsing && titles.children.isEmpty() -> "Nothing to play in here."
        browsing -> null
        filter == PickerFilter.TITLES && titles.inProgress.isEmpty() -> "Nothing in progress. Find a film or series in Search."
        filter == PickerFilter.SEARCH && titles.query.trim().length < 2 -> "Type at least two letters."
        filter == PickerFilter.SEARCH && !titles.searching && titles.channelHits.isEmpty() && titles.titleHits.isEmpty() -> "Nothing found for \"${titles.query.trim()}\"."
        else -> null
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute) }
    val state = rememberLazyListState()
    LaunchedEffect(titles.path.size, filter) { state.scrollToItem(0) }
    // Opening a series (or going back up) puts the cursor on the first row of the new list.
    LaunchedEffect(titles.path.size, titles.children.size) { if (browsing && titles.children.isNotEmpty()) runCatching { listFocus.requestFocus() } }
    LazyColumn(
        Modifier.fillMaxSize().then(stay).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) false
            else when (e.key) {
                Key.DirectionLeft -> { onUp(); true }
                Key.DirectionRight -> true
                else -> false
            }
        },
        state = state, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp),
    ) {
        // The first row takes the list's focus requester (decided by position, so it holds through recomposition).
        val first = Modifier.focusRequester(listFocus)
        when {
            browsing -> itemsIndexed(titles.children, key = { _, it -> "c" + it.key.encode() }) { i, item ->
                val row = if (i == 0) first else Modifier
                PickerTitle(
                    MultiViewPicking.titleLine(item), titleSubline(item), item.progress?.takeIf { !it.completed && it.positionMs > 0 }?.fraction,
                    opens = MultiViewPicking.opens(item), modifier = row,
                    onClick = { if (MultiViewPicking.opens(item)) onOpen(item) else onPickTitle(item) },
                )
            }
            filter == PickerFilter.TITLES -> itemsIndexed(titles.inProgress, key = { _, it -> "r" + it.key.encode() }) { i, entry ->
                val row = if (i == 0) first else Modifier
                PickerTitle(
                    MultiViewPicking.titleLine(entry), "Resumes at ${MultiViewTitles.clock(entry.progress.positionMs)}", entry.progress.fraction,
                    opens = false, modifier = row, onClick = { onResume(entry) },
                )
            }
            else -> {
                if (titles.channelHits.isNotEmpty()) item(key = "hdr-ch") { PickerHeading("Channels") }
                itemsIndexed(titles.channelHits, key = { _, it -> "h" + it.id }) { i, ch ->
                    val row = if (i == 0) first else Modifier
                    PickerChannel(ch, modifier = row, onClick = { onPick(ch) })
                }
                if (titles.titleHits.isNotEmpty()) item(key = "hdr-t") { PickerHeading("Films & series") }
                itemsIndexed(titles.titleHits, key = { _, it -> "t" + it.key.encode() }) { i, item ->
                    val row = if (i == 0 && titles.channelHits.isEmpty()) first else Modifier
                    PickerTitle(
                        MultiViewPicking.titleLine(item), titleSubline(item), item.progress?.takeIf { !it.completed && it.positionMs > 0 }?.fraction,
                        opens = MultiViewPicking.opens(item), modifier = row,
                        onClick = { if (MultiViewPicking.opens(item)) onOpen(item) else onPickTitle(item) },
                    )
                }
            }
        }
    }
}

private fun titleSubline(item: MediaItem): String {
    val p = item.progress?.takeIf { !it.completed && it.positionMs > 0 }
    return MultiViewPicking.kind(item) + when {
        p != null -> "\u2003Resumes at ${MultiViewTitles.clock(p.positionMs)}"
        MultiViewPicking.opens(item) -> ". OK: open"
        else -> ""
    }
}

@Composable
private fun PickerHeading(text: String) =
    Text(text, style = MaterialTheme.typography.labelLarge, color = MagColors.Mute, modifier = Modifier.padding(top = 6.dp, start = 4.dp))

@Composable
private fun PickerTitle(line: String, subline: String, fraction: Float?, opens: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(3.dp), border = androidx.compose.ui.graphics.Color.Transparent, focusedScale = 1.02f,
        container = if (focused) MagColors.S2.copy(alpha = 0.8f) else MagColors.S2.copy(alpha = 0.4f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(line, style = MaterialTheme.typography.titleMedium, color = if (focused) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subline, style = MaterialTheme.typography.bodySmall, color = if (focused) MagColors.FocusText.copy(alpha = 0.8f) else MagColors.TextSecondary, maxLines = 1)
                fraction?.let { com.magstrem.core.designsystem.ProgressLine(it, Modifier.padding(top = 4.dp)) }
            }
            if (opens) Text("›", style = MaterialTheme.typography.titleLarge, color = if (focused) MagColors.FocusText else MagColors.Mute, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun PickerGroup(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(4.dp), border = null, focusedScale = 1.05f,
        container = when { focused -> MagColors.S2; selected -> MagColors.Sky.copy(alpha = 0.12f); else -> androidx.compose.ui.graphics.Color.Transparent },
        modifier = modifier.fillMaxWidth().height(40.dp).semantics { this.selected = selected },
    ) {
        Text(
            name, Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge, color = when { focused -> MagColors.FocusText; selected -> MagColors.Text; else -> MagColors.Mute },
        )
    }
}

@Composable
private fun PickerChannel(ch: Channel, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    MagFocusSurface(
        onClick = onClick, interactionSource = source, shape = RoundedCornerShape(3.dp), border = androidx.compose.ui.graphics.Color.Transparent, focusedScale = 1.02f,
        container = if (focused) MagColors.S2.copy(alpha = 0.8f) else MagColors.S2.copy(alpha = 0.4f),
        modifier = modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                ch.number.toString(),
                Modifier.widthIn(min = 38.dp).background(MagColors.panel(0.7f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
                textAlign = TextAlign.Center, maxLines = 1, color = MagColors.Text,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
            )
            Box(Modifier.size(28.dp).background(MagColors.panel(0.6f), RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) { ChannelLogo(ch.logoUrl, ch.name, size = 24.dp) }
            Text(ch.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, color = if (focused) MagColors.FocusText else MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MultiViewPicking.badges(ch.name).forEach { b ->
                Text(
                    b, style = MaterialTheme.typography.labelSmall, color = MagColors.OnSky,
                    modifier = Modifier.background(MagColors.Sky, RoundedCornerShape(2.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
