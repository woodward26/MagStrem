package com.magstrem.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ProgrammeHit
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaType
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.designsystem.PosterCard
import androidx.lifecycle.SavedStateHandle
import com.magstrem.core.designsystem.TvLazyRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

/** [voice]: start listening as soon as the screen opens (the remote's search or mic button). */
@Serializable data class SearchRoute(val query: String = "", val voice: Boolean = false)

fun NavGraphBuilder.searchScreen(onPlay: (Long) -> Unit, onOpenMedia: (MediaItem) -> Unit, onPlayCatchup: (String) -> Unit = {}) {
    composable<SearchRoute> { entry -> SearchScreen(onPlay, onOpenMedia, listenOnOpen = entry.savedStateHandle.get<Boolean>("voice") == true, onPlayCatchup = onPlayCatchup) }
}

/** Programme results split the way they are listed: on now, then catch-up, then still to come. */
internal object ProgrammeSections {
    data class Split(val onNow: List<ProgrammeHit>, val upcoming: List<ProgrammeHit>)

    /**
     * [hits] from the upcoming search, split at [now]; each part in start order. One that ended since the search ran
     * (the list stays on screen a while) is left out of both.
     */
    fun split(hits: List<ProgrammeHit>, now: Long): Split {
        val sorted = hits.sortedBy { it.programme.startMillis }
        return Split(
            onNow = sorted.filter { it.programme.startMillis <= now && it.programme.stopMillis > now },
            upcoming = sorted.filter { it.programme.startMillis > now },
        )
    }
}

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    val channels: List<Channel> = emptyList(),
    val programmes: List<ProgrammeHit> = emptyList(),
    /** Programmes already shown that the channel's catch-up archive still holds (newest first). */
    val catchup: List<ProgrammeHit> = emptyList(),
    /** Every on-demand result (both types); [shownMedia] is what the chosen chip lets through. */
    val media: List<MediaItem> = emptyList(),
    val mediaFilter: MediaFilter = MediaFilter.ALL,
    /** Nothing matched as typed; these are close spellings (typo-tolerant pass). */
    val closeMatches: Boolean = false,
) {
    val shownMedia: List<MediaItem> get() = media.filter(mediaFilter::keeps)
}

/** The chips over on-demand results. One search feeds all three: a chip only filters what came back. */
enum class MediaFilter(val label: String) {
    ALL("All"), MOVIES("Movies"), SHOWS("TV Shows");

    fun keeps(item: MediaItem): Boolean = when (this) {
        ALL -> true
        MOVIES -> item.contentType == com.magstrem.core.model.VodContentType.MOVIE
        SHOWS -> item.contentType == com.magstrem.core.model.VodContentType.SERIES
    }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private val query = MutableStateFlow("")

    init {
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            // collectLatest cancels a running search when the user keeps typing.
            query.debounce(350).collectLatest { q ->
                if (q.trim().length < 2) {
                    _state.update { it.copy(searching = false, channels = emptyList(), programmes = emptyList(), catchup = emptyList(), media = emptyList()) }
                    return@collectLatest
                }
                _state.update { it.copy(searching = true) }
                val ch = runCatching { channels.search(q) }.getOrDefault(emptyList())
                val pr = runCatching { epg.searchProgrammes(q) }.getOrDefault(emptyList())
                val past = runCatching { epg.searchCatchup(q) }.getOrDefault(emptyList())
                _state.update { it.copy(channels = ch, programmes = pr, catchup = past) }
                // Media servers can be slow; show live results first, then add on-demand titles.
                val media = runCatching { library.search(q) }.getOrDefault(emptyList()).filter { it.type != MediaType.SEASON }
                if (ch.isEmpty() && pr.isEmpty() && past.isEmpty() && media.isEmpty()) {
                    // Nothing as typed: try close spellings ("Avatr" → Avatar). Candidates come from the same searches run on
                    // the query's first and last three letters, then are ranked by edit distance on the whole title.
                    val close = closeMatches(q)
                    _state.update { it.copy(searching = false, channels = close.first, programmes = close.second, media = close.third, closeMatches = close.first.isNotEmpty() || close.second.isNotEmpty() || close.third.isNotEmpty()) }
                } else _state.update { it.copy(searching = false, media = media, closeMatches = false) }
            }
        }
        savedState.get<String>("query")?.takeIf { it.isNotBlank() }?.let(::setQuery)
    }

    private suspend fun closeMatches(q: String): Triple<List<Channel>, List<ProgrammeHit>, List<MediaItem>> {
        val letters = q.trim().filter { it.isLetterOrDigit() }
        if (com.magstrem.core.model.TypoMatch.allowedEdits(com.magstrem.core.model.TypoMatch.normalize(q).length) == 0) return Triple(emptyList(), emptyList(), emptyList())
        val seeds = listOf(letters.take(3), letters.takeLast(3)).distinct()
        val ch = seeds.flatMap { s -> runCatching { channels.search(s) }.getOrDefault(emptyList()) }.distinctBy { it.id }.take(CANDIDATES)
        val pr = seeds.flatMap { s -> runCatching { epg.searchProgrammes(s) }.getOrDefault(emptyList()) }.distinct().take(CANDIDATES)
        val md = seeds.flatMap { s -> runCatching { library.search(s) }.getOrDefault(emptyList()) }.filter { it.type != MediaType.SEASON }.distinctBy { it.key }.take(CANDIDATES)
        return Triple(
            com.magstrem.core.model.TypoMatch.rank(q, ch) { it.name }.take(30),
            com.magstrem.core.model.TypoMatch.rank(q, pr) { it.programme.title }.take(30),
            com.magstrem.core.model.TypoMatch.rank(q, md) { it.title }.take(30),
        )
    }

    private companion object { const val CANDIDATES = 1_000 }

    fun setMediaFilter(f: MediaFilter) = _state.update { it.copy(mediaFilter = f) }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
    }
}

@Composable
fun SearchScreen(
    onPlay: (Long) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    listenOnOpen: Boolean = false,
    onPlayCatchup: (String) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    // Voice: the transcript fills the field and the search runs at once; nothing heard leaves the field alone.
    var voiceNote by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val listen = com.magstrem.core.designsystem.rememberVoiceLauncher("Say what to search for") { said ->
        if (said != null) { voiceNote = null; viewModel.setQuery(said) } else voiceNote = "Didn't catch that. Try again, or type instead."
    }
    var listenedOnOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(listen) { if (listenOnOpen && !listenedOnOpen && listen != null) { listenedOnOpen = true; listen() } }
    LaunchedEffect(voiceNote) { if (voiceNote != null) { kotlinx.coroutines.delay(4_000); voiceNote = null } }
    val fieldFocus = remember { FocusRequester() }
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val dayFmt = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
    AmbientBackground {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TvTextField(
                        s.query, viewModel::setQuery, "Search channels and programmes",
                        Modifier.width(720.dp).focusRequester(fieldFocus), placeholder = "e.g. news, premier league", imeAction = ImeAction.Search,
                    )
                    // Only on a TV with a speech recogniser: never a button that cannot work.
                    listen?.let { MagButton("Voice", it, icon = com.magstrem.core.designsystem.MagIcons.Mic) }
                    if (s.searching) LoadingSpinner(size = 28.dp)
                }
            }
            voiceNote?.let { note -> item { Text(note, color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyMedium) } }
            if (s.closeMatches) item { Text("Nothing matched \"${s.query.trim()}\" exactly. Close spellings:", color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyLarge) }
            if (s.query.trim().length >= 2 && !s.searching && s.channels.isEmpty() && s.programmes.isEmpty() && s.catchup.isEmpty() && s.media.isEmpty()) {
                item { Text("Nothing found for \"${s.query.trim()}\".", color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyLarge) }
            }
            // Channels showing a match right now come first: "family" finds the channel airing Family Guy, not only titles
            // and channel names with the word in them. A row of live cards, so a long list never pushes the rest away.
            val sections = ProgrammeSections.split(s.programmes, System.currentTimeMillis())
            if (sections.onNow.isNotEmpty()) {
                item(key = "h-now") { SectionTitle("On now (${sections.onNow.size})", Modifier.padding(top = 16.dp), note = "Channels showing it right now") }
                item(key = "now-row") {
                    TvLazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(sections.onNow, key = { "n${it.channelId}:${it.programme.startMillis}" }) { hit ->
                            val p = hit.programme
                            val now = System.currentTimeMillis()
                            com.magstrem.core.designsystem.WideCard(
                                title = p.title, subtitle = "${hit.channelName}\u2003until ${fmt.format(Date(p.stopMillis))}",
                                onClick = { onPlay(hit.channelId) }, live = true, source = hit.channelNumber.takeIf { it > 0 }?.toString(),
                                logoUrl = hit.logoUrl,
                                progress = ((now - p.startMillis).toFloat() / (p.stopMillis - p.startMillis).coerceAtLeast(1)).coerceIn(0f, 1f),
                            )
                        }
                    }
                }
            }
            if (s.media.isNotEmpty()) {
                item { SectionTitle("Movies & TV shows (${s.media.size})", Modifier.padding(top = 16.dp)) }
                item(key = "media-chips") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MediaFilter.entries.forEach { f ->
                            com.magstrem.core.designsystem.MagChip("${f.label} (${s.media.count(f::keeps)})", s.mediaFilter == f, onClick = { viewModel.setMediaFilter(f) })
                        }
                    }
                }
                val shown = s.shownMedia
                item {
                    if (shown.isEmpty()) Text(
                        if (s.mediaFilter == MediaFilter.SHOWS) "No TV shows match \"${s.query.trim()}\"." else "No movies match \"${s.query.trim()}\".",
                        color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyLarge,
                    )
                    else TvLazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(shown, key = { it.key.encode() }) { m ->
                            PosterCard(m.displayTitle, m.posterUrl, onClick = { onOpenMedia(m) }, subtitle = m.seriesTitle ?: m.year?.toString(), width = 150.dp, art = m.posterRef(),
                                progress = m.progress?.takeIf { !it.completed }?.fraction)
                        }
                    }
                }
            }
            if (s.channels.isNotEmpty()) {
                item { SectionTitle("Channels (${s.channels.size})", Modifier.padding(top = 16.dp)) }
                items(s.channels, key = { "c${it.id}" }) { c ->
                    ResultRow(onClick = { onPlay(c.id) }) {
                        Text(c.number.toString(), Modifier.width(64.dp), color = MagColors.TextSecondary)
                        ChannelLogo(c.logoUrl, c.name, size = 44.dp)
                        Text(c.name, Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        c.categoryName?.let { Badge(it) }
                    }
                }
            }
            // Programmes already shown (OK plays it from the archive), then still to come; on now is at the top.
            fun whenOn(p: com.magstrem.core.model.EpgProgramme) =
                "${dayFmt.format(Date(p.startMillis))} ${fmt.format(Date(p.startMillis))}–${fmt.format(Date(p.stopMillis))}"
            if (s.catchup.isNotEmpty()) {
                item(key = "h-catchup") { SectionTitle("Catch-up (${s.catchup.size})", Modifier.padding(top = 16.dp)) }
                items(s.catchup, key = { "a${it.channelId}:${it.programme.startMillis}" }) { hit ->
                    ProgrammeRow(hit, whenOn(hit.programme), onClick = { hit.catchupKey?.let(onPlayCatchup) ?: onPlay(hit.channelId) }) { Badge("Catch-up") }
                }
            }
            if (sections.upcoming.isNotEmpty()) {
                item(key = "h-upcoming") { SectionTitle("Upcoming (${sections.upcoming.size})", Modifier.padding(top = 16.dp)) }
                items(sections.upcoming, key = { "u${it.channelId}:${it.programme.startMillis}" }) { hit ->
                    ProgrammeRow(hit, whenOn(hit.programme), onClick = { onPlay(hit.channelId) })
                }
            }
        }
    }
}

@Composable
private fun ProgrammeRow(hit: ProgrammeHit, time: String, onClick: () -> Unit, badge: @Composable () -> Unit = {}) {
    ResultRow(onClick = onClick) {
        ChannelLogo(hit.logoUrl, hit.channelName, size = 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(hit.programme.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${hit.channelName}\u2003$time",
                style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        badge()
    }
}

@Composable
private fun ResultRow(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    MagFocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}
