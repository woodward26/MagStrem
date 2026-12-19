package com.magstrem.feature.epg

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.MediaKey
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/** The catch-up guide; [channelId] (-1: the first) is the channel it opens on. */
@Serializable data class CatchupGuideRoute(val channelId: Long = -1)

data class CatchupGuideUi(
    val loading: Boolean = true,
    /** Channels with an archive (any of their versions), across the viewer's playlists. */
    val channels: List<LogicalChannel> = emptyList(),
    val channel: Int = 0,
    /** Start of each day on the rail, oldest first; the last is today. */
    val days: List<Long> = emptyList(),
    val day: Int = 0,
    val entries: List<CatchupEntry> = emptyList(),
    val entriesLoading: Boolean = false,
    /** Where the cursor lands in [entries] (the programme on now, else the last aired). */
    val landing: Int = 0,
    /** The programme under the cursor in the middle pane, for the info card. */
    val focused: EpgProgramme? = null,
    val message: String? = null,
)

@HiltViewModel
class CatchupGuideViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
) : ViewModel() {
    private val zone: ZoneId = ZoneId.systemDefault()
    private val _ui = MutableStateFlow(CatchupGuideUi())
    val ui: StateFlow<CatchupGuideUi> = _ui.asStateFlow()
    private var entriesJob: Job? = null

    init {
        val wanted = savedState.get<Long>("channelId")?.takeIf { it >= 0 }
        viewModelScope.launch {
            // Only the channels with an archive are read (on a background thread): a playlist of thousands opens this at once.
            val list = runCatching {
                playlists.observe().first().flatMap { pl -> channels.catchupLogical(pl.id) }.filter { lc -> archiveDays(lc) > 0 }
            }.getOrDefault(emptyList())
            val start = wanted?.let { id -> list.indexOfFirst { lc -> lc.primary.id == id || lc.variants.any { it.id == id } } }?.takeIf { it >= 0 } ?: 0
            val days = CatchupDay.days(System.currentTimeMillis(), zone)
            _ui.update { it.copy(loading = false, channels = list, channel = start, days = days, day = days.lastIndex) }
            loadEntries()
        }
    }

    /** The longest archive among a channel's versions (providers sometimes record only one of them). */
    private fun archiveDays(lc: LogicalChannel): Int = (listOf(lc.primary) + lc.variants).maxOf { it.catchupDays ?: 0 }

    fun selectChannel(index: Int) {
        if (index == _ui.value.channel) return
        _ui.update { it.copy(channel = index) }
        loadEntries()
    }

    fun selectDay(index: Int) {
        if (index == _ui.value.day) return
        _ui.update { it.copy(day = index) }
        loadEntries()
    }

    fun focus(p: EpgProgramme?) = _ui.update { it.copy(focused = p) }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    private fun loadEntries() {
        val s = _ui.value
        val lc = s.channels.getOrNull(s.channel) ?: return
        val dayStart = s.days.getOrNull(s.day) ?: return
        entriesJob?.cancel()
        _ui.update { it.copy(entriesLoading = true) }
        entriesJob = viewModelScope.launch {
            val now = System.currentTimeMillis()
            // The stored guide, and for days it no longer lists, the provider's own archive listing for the version of
            // the channel that keeps the archive.
            val archived = (listOf(lc.primary) + lc.variants).filter { it.playlistId == lc.primary.playlistId }.maxByOrNull { it.catchupDays ?: 0 } ?: lc.primary
            val end = CatchupDay.lookupEnd(dayStart, now, zone)
            suspend fun listing(panel: Boolean) = runCatching {
                epg.catchupListing(lc.primary.playlistId, lc.primary.remoteId, archived.remoteId, dayStart, end, panel)
            }.getOrDefault(emptyList()).filterNot { it.synthetic }
            // The stored guide shows at once; the panel is asked only when that leaves the start of the day unlisted, and
            // its programmes are added when they arrive, the cursor staying on the programme it was on.
            val stored = listing(panel = false)
            val ask = epg.needsArchive(stored, dayStart, end, now)
            // An empty day keeps the spinner while the panel is asked, rather than flashing "No programmes".
            if (!ask || stored.isNotEmpty()) show(stored, dayStart, now, lc, keepFocus = false, loading = ask)
            if (ask) show(listing(panel = true), dayStart, now, lc, keepFocus = stored.isNotEmpty(), loading = false)
        }
    }

    private fun show(listing: List<EpgProgramme>, dayStart: Long, now: Long, lc: LogicalChannel, keepFocus: Boolean, loading: Boolean) {
        val entries = CatchupDay.entries(listing, dayStart, now, zone, archiveDays(lc))
        val held = _ui.value.focused?.takeIf { keepFocus }
        val landing = held?.let { f -> entries.indexOfFirst { it is CatchupEntry.Item && it.programme.startMillis == f.startMillis } }?.takeIf { it >= 0 }
            ?: CatchupDay.landing(entries)
        _ui.update { it.copy(entries = entries, entriesLoading = loading, landing = landing, focused = (entries.getOrNull(landing) as? CatchupEntry.Item)?.programme) }
    }

    /** What OK on [item] does: the archive key to play, the live channel, or why neither. */
    fun pick(item: CatchupEntry.Item): Pick {
        val lc = _ui.value.channels.getOrNull(_ui.value.channel) ?: return Pick.None
        val p = item.programme
        val now = System.currentTimeMillis()
        return when (item.state) {
            CatchupEntry.State.REPLAY -> {
                val ch = (listOf(lc.primary) + lc.variants).firstOrNull { com.magstrem.core.playback.Catchup.available(it.catchupDays, p.startMillis, now) }
                if (ch == null) Pick.None.also { say("This programme is no longer in the archive") }
                else Pick.Archive(MediaKey.catchup(ch.playlistId, ch.remoteId, p.startMillis, p.stopMillis).encode())
            }
            CatchupEntry.State.LIVE -> Pick.Live(lc.primary.id)
            CatchupEntry.State.UPCOMING -> Pick.None.also { say("This programme has not started yet") }
            CatchupEntry.State.GONE -> Pick.None.also { say(com.magstrem.core.playback.Catchup.check(archiveDays(lc), p.startMillis, now).message ?: "Not in the archive") }
        }
    }

    private fun say(m: String) = _ui.update { it.copy(message = m) }

    sealed interface Pick {
        data class Archive(val key: String) : Pick
        data class Live(val channelId: Long) : Pick
        data object None : Pick
    }
}

/**
 * Catch-up as three panes: channels with an archive (30 %), the chosen day's programmes (45 %), and the last seven days
 * with the focused programme's card (25 %). Right and Left move between the panes; moving along the channels or the
 * days changes what the middle shows while the cursor stays where it is. OK on an aired programme plays it from the
 * archive, on the one airing now plays the channel live.
 */
@Composable
fun CatchupGuideScreen(onPlay: (Long) -> Unit, onPlayCatchup: (String) -> Unit, onBack: () -> Unit, viewModel: CatchupGuideViewModel = hiltViewModel()) {
    val s by viewModel.ui.collectAsStateWithLifecycle()
    fun ui() = viewModel.ui.value
    val channelFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    val railFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val channelState = rememberLazyListState()
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    LaunchedEffect(s.loading) { if (!s.loading && s.channels.isNotEmpty()) { channelState.scrollToItem(s.channel); channelFocus.requestWhenReady() } }
    LaunchedEffect(s.entries) { if (s.entries.isNotEmpty()) listState.scrollToItem((s.landing - 2).coerceAtLeast(0)) }
    LaunchedEffect(s.message) { if (s.message != null) { kotlinx.coroutines.delay(3_000); viewModel.clearMessage() } }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Into a pane: its remembered row (the channel or day chosen, the programme to land on). A row scrolled out of the
    // list is not attached, so the list is scrolled to it first and then focused.
    fun enter(target: FocusRequester): Boolean {
        if (runCatching { target.requestFocus() }.getOrDefault(false)) return true
        scope.launch {
            when (target) {
                listFocus -> listState.scrollToItem((ui().landing - 2).coerceAtLeast(0))
                channelFocus -> channelState.scrollToItem(ui().channel)
            }
            target.requestWhenReady()
        }
        return true
    }
    fun paneKeys(left: FocusRequester?, right: FocusRequester?) = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key.nativeKeyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> right?.let(::enter) ?: true
            KeyEvent.KEYCODE_DPAD_LEFT -> left?.let(::enter) ?: false
            else -> false
        }
    }

    Box(Modifier.fillMaxSize().background(MagColors.Night).onBackKey { onBack(); true }) {
        when {
            s.loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            s.channels.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No catch-up channels", style = MaterialTheme.typography.headlineSmall)
                Text("None of your channels keeps an archive of past programmes.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
            }
            else -> Row(Modifier.fillMaxSize().padding(start = if (com.magstrem.core.designsystem.ScreenEdges.fullWidth) com.magstrem.core.designsystem.Spacing.SafeHorizontal else 24.dp, end = com.magstrem.core.designsystem.Spacing.SafeHorizontal, top = 28.dp, bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // ---- Channels (30 %) ----
                Column(Modifier.weight(0.30f).fillMaxHeight().pane(0.9f).then(paneKeys(null, listFocus))) {
                    PaneTitle("Catch-up channels")
                    LazyColumn(state = channelState, contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(s.channels, key = { _, lc -> lc.primary.id }) { i, lc ->
                            val days = (listOf(lc.primary) + lc.variants).maxOf { it.catchupDays ?: 0 }
                            MagFocusSurface(
                                onClick = { enter(listFocus) },
                                modifier = Modifier.fillMaxWidth().height(56.dp)
                                    .then(if (i == s.channel) Modifier.focusRequester(channelFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) viewModel.selectChannel(i) },
                                selected = i == s.channel, focusedScale = 1.02f,
                            ) {
                                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ChannelLogo(lc.primary.logoUrl, lc.primary.name, size = 32.dp, alternates = lc.logoAlternates)
                                    Text(lc.primary.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text("${days}d", style = MagType.Badge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
                // ---- The day's programmes (45 %) ----
                Column(Modifier.weight(0.45f).fillMaxHeight().pane(0.8f).then(paneKeys(channelFocus, railFocus))) {
                    val lc = s.channels.getOrNull(s.channel)
                    PaneTitle((lc?.primary?.name ?: "") + "\u2003" + dayLabel(s.days.getOrNull(s.day), s.days.lastOrNull()))
                    if (s.entriesLoading && s.entries.isEmpty()) LoadingSpinner(Modifier.align(Alignment.CenterHorizontally).padding(top = 40.dp))
                    else if (s.entries.isEmpty()) Text("No programmes listed for this day.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.padding(16.dp))
                    LazyColumn(state = listState, contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(s.entries, key = { _, e -> when (e) { is CatchupEntry.Divider -> "d${e.dayStartMs}"; is CatchupEntry.Item -> "p${e.programme.startMillis}" } }) { i, e ->
                            when (e) {
                                is CatchupEntry.Divider -> Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(e.label, style = MagType.Tag.copy(fontWeight = FontWeight.Bold), color = MagColors.Sky)
                                    Box(Modifier.weight(1f).height(1.dp).background(MagColors.Line))
                                }
                                is CatchupEntry.Item -> ProgrammeLine(
                                    e, time,
                                    Modifier.then(if (i == s.landing) Modifier.focusRequester(listFocus) else Modifier)
                                        .onFocusChanged { if (it.isFocused) viewModel.focus(e.programme) },
                                ) {
                                    when (val pick = viewModel.pick(e)) {
                                        is CatchupGuideViewModel.Pick.Archive -> onPlayCatchup(pick.key)
                                        is CatchupGuideViewModel.Pick.Live -> onPlay(pick.channelId)
                                        CatchupGuideViewModel.Pick.None -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
                // ---- Days and the programme card (25 %) ----
                Column(Modifier.weight(0.25f).fillMaxHeight().pane(0.9f).then(paneKeys(listFocus, null)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        s.days.asReversed().forEachIndexed { r, start ->
                            val i = s.days.lastIndex - r
                            MagFocusSurface(
                                onClick = { enter(listFocus) },
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                                    .then(if (i == s.day) Modifier.focusRequester(railFocus) else Modifier)
                                    // Moving along the days changes the list; the cursor stays on the rail.
                                    .onFocusChanged { if (it.isFocused) viewModel.selectDay(i) },
                                selected = i == s.day, focusedScale = 1.02f,
                            ) {
                                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(dayLabel(start, s.days.last()), style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                        color = if (i == s.days.lastIndex) MagColors.Sky else MagColors.TextPrimary, modifier = Modifier.weight(1f))
                                    Text(dateText(start), style = MagType.Badge.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
                                }
                            }
                        }
                    }
                    InfoCard(s.focused, time)
                }
            }
        }
        s.message?.let {
            Text(
                it, style = MaterialTheme.typography.bodyLarge, color = MagColors.Text,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp).clip(RoundedCornerShape(4.dp)).background(MagColors.S2).padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun ProgrammeLine(e: CatchupEntry.Item, time: DateFormat, modifier: Modifier, onClick: () -> Unit) {
    val p = e.programme
    val dim = e.state == CatchupEntry.State.GONE || e.state == CatchupEntry.State.UPCOMING
    MagFocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth().height(52.dp), focusedScale = 1.02f) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(time.format(Date(p.startMillis)), style = MagType.Score.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"),
                color = if (dim) MagColors.TextSecondary else MagColors.TextPrimary, modifier = Modifier.width(78.dp))
            Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (dim) MagColors.TextSecondary else MagColors.TextPrimary, modifier = Modifier.weight(1f))
            when (e.state) {
                CatchupEntry.State.REPLAY -> Icon(MagIcons.History, contentDescription = "Replay", tint = MagColors.Sky, modifier = Modifier.size(18.dp))
                CatchupEntry.State.LIVE -> Badge("Live", color = MagColors.Live, textColor = androidx.compose.ui.graphics.Color.White)
                else -> Unit
            }
        }
    }
}

@Composable
private fun InfoCard(p: EpgProgramme?, time: DateFormat) {
    if (p == null) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(MagColors.Glass).border(1.dp, MagColors.Line, RoundedCornerShape(5.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(p.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val minutes = ((p.stopMillis - p.startMillis) / 60_000).coerceAtLeast(1)
        Text("${time.format(Date(p.startMillis))} – ${time.format(Date(p.stopMillis))}\u2003$minutes min", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MagColors.TextSecondary)
        p.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        if (p.categories.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { p.categories.take(3).forEach { Badge(it) } }
    }
}

@Composable
private fun PaneTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 12.dp, bottom = 4.dp))
}

/** A pane's glass: side panes nearly opaque, the middle a little lighter. */
private fun Modifier.pane(alpha: Float): Modifier =
    clip(RoundedCornerShape(5.dp)).background(MagColors.Glass.copy(alpha = alpha)).border(1.dp, MagColors.Line, RoundedCornerShape(5.dp))

/** "Today", "Yesterday", else the weekday ("Monday"). */
private fun dayLabel(start: Long?, today: Long?): String {
    if (start == null || today == null) return ""
    val zone = ZoneId.systemDefault()
    val d = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    val t = Instant.ofEpochMilli(today).atZone(zone).toLocalDate()
    return when (d) {
        t -> "Today"
        t.minusDays(1) -> "Yesterday"
        else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
}

private fun dateText(start: Long): String = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
