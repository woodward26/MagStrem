package com.magstrem.feature.details

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.model.MediaDetails
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DetailsUiState(
    val item: MediaItem? = null,
    val details: MediaDetails? = null,
    /** The title is on the profile's My list. */
    val onMyList: Boolean = false,
    val seasons: List<MediaItem> = emptyList(),
    val season: MediaItem? = null,
    val episodes: List<MediaItem> = emptyList(),
    /** First episode not yet finished, for the series "Play" button. */
    val upNext: MediaItem? = null,
    /** Other titles from the same source, closest in genre first. */
    val related: List<MediaItem> = emptyList(),
    val error: String? = null,
    /** Episode navigator: search text, order and unwatched-only filter. */
    val episodeQuery: String = "",
    val episodeSort: com.magstrem.core.playback.EpisodeNavigator.Sort = com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST,
    val unwatchedOnly: Boolean = false,
    /** Every way to play the title (movies), best first; null while the first answers are awaited. */
    val sources: List<com.magstrem.core.data.media.VodSource>? = null,
    /** The episode whose sources the drawer shows, and those sources (null while loading). */
    val sourcesFor: MediaItem? = null,
    val drawerSources: List<com.magstrem.core.data.media.VodSource>? = null,
    /** Why add-ons were not asked for the film's / the drawer episode's links (no IMDb id), or null. */
    val addonNote: String? = null,
    val drawerNote: String? = null,
    /** What each add-on said for the film / the drawer episode, and where its IMDb id came from (null before asking). */
    val addonReport: com.magstrem.core.data.media.AddonReport? = null,
    val drawerReport: com.magstrem.core.data.media.AddonReport? = null,
    /** The viewer set a debrid key, so torrent links play here too. */
    val debridSet: Boolean = false,
    /** Sources list: only streams that play here (remembered between visits). */
    val onlyPlayable: Boolean = true,
    /** Which links play (Settings → Add-ons): provider, add-ons, or both and which first. */
    val links: com.magstrem.core.model.VodLinks = com.magstrem.core.model.VodLinks.PROVIDER_FIRST,
    /** "Test stream" on one source: which, and what it found (null while it runs). */
    val check: SourceCheck? = null,
    /** Trailers for the title: files that play here first, then YouTube ones. */
    val trailers: List<com.magstrem.core.model.Trailer> = emptyList(),
    /** The trailer in the panel (collapsed behind the title, or expanded); null when none is open. */
    val trailer: com.magstrem.core.model.Trailer? = null,
    val trailerAudio: com.magstrem.core.playback.TrailerAudio.State = com.magstrem.core.playback.TrailerAudio.State(),
) {
    val visibleEpisodes: List<MediaItem> get() = com.magstrem.core.playback.EpisodeNavigator.apply(episodes, episodeQuery, episodeSort, unwatchedOnly)
}

/** A source being tested, or tested: [result] null while the test runs. */
data class SourceCheck(val sourceId: String, val result: com.magstrem.core.data.media.StreamCheck? = null)

@HiltViewModel
class DetailsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val metadata: MetadataRepository,
    private val progress: ProgressRepository,
    private val resolver: com.magstrem.core.data.media.SourceResolver,
    private val settings: com.magstrem.core.datastore.SettingsRepository,
    private val tester: com.magstrem.core.data.media.SourceTester,
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    private val customTv: com.magstrem.core.data.customtv.CustomTvRepository,
    private val myList: com.magstrem.core.data.media.MyListRepository,
) : ViewModel() {
    private lateinit var trailerAudio: com.magstrem.core.playback.TrailerAudio
    private var autoUnmute = true

    private val key = savedState.get<String>("key")?.let(MediaKey::decode)
    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    /** Reads of this title so far, and the newest one shown: an earlier one that arrives late must not undo it. */
    private var reads = 0
    private var shownRead = 0

    private var sourcesJob: kotlinx.coroutines.Job? = null
    private var drawerJob: kotlinx.coroutines.Job? = null

    private var checkJob: kotlinx.coroutines.Job? = null

    init {
        trailerAudio = com.magstrem.core.playback.TrailerAudio(com.magstrem.core.player.AndroidTrailerFocus(context) { trailerAudio.onFocusLost() })
        reload()
        viewModelScope.launch { settings.onlyPlayable.collect { on -> _state.update { it.copy(onlyPlayable = on) } } }
        viewModelScope.launch { settings.vodLinks.collect { l -> _state.update { it.copy(links = l) } } }
        viewModelScope.launch { settings.trailerAutoUnmute.collect { autoUnmute = it } }
        key?.let { k -> viewModelScope.launch { myList.observeSaved(k).collect { saved -> _state.update { it.copy(onMyList = saved) } } } }
        viewModelScope.launch { trailerAudio.state.collect { a -> _state.update { it.copy(trailerAudio = a) } } }
    }

    /** The Trailer button: opens [trailer] expanded (its sound per the setting); pressed again, expands the open one. */
    fun openTrailer(trailer: com.magstrem.core.model.Trailer) {
        _state.update { it.copy(trailer = trailer) }
        trailerAudio.expand(autoUnmute)
    }

    /** Back on the expanded trailer: it keeps playing silently behind the title; other playback is back to normal. */
    fun collapseTrailer() = trailerAudio.collapse()

    fun toggleTrailerMute() = trailerAudio.toggleMute()

    /** Close, or the trailer ended or failed: the panel goes away. */
    fun closeTrailer() {
        trailerAudio.collapse()
        _state.update { it.copy(trailer = null) }
    }

    override fun onCleared() { trailerAudio.collapse() }

    fun toggleOnlyPlayable() { viewModelScope.launch { settings.setOnlyPlayable(!_state.value.onlyPlayable) } }

    /** Tests one source (the movie's, or the open episode's); a new test replaces the one running. */
    fun testSource(src: com.magstrem.core.data.media.VodSource) {
        val owner = _state.value.sourcesFor ?: _state.value.item ?: return
        checkJob?.cancel()
        _state.update { it.copy(check = SourceCheck(src.id)) }
        checkJob = viewModelScope.launch {
            val result = runCatching { tester.test(src, owner) }.getOrElse { com.magstrem.core.data.media.StreamCheck(false, "The test could not run") }
            _state.update { st -> if (st.check?.sourceId == src.id) st.copy(check = SourceCheck(src.id, result)) else st }
        }
    }

    fun clearCheck() { checkJob?.cancel(); _state.update { it.copy(check = null) } }

    /** Called on (re)entry so progress from a playback session shows immediately. */
    fun reload() {
        val k = key ?: run { _state.update { it.copy(error = "Unknown item") }; return }
        val read = ++reads
        viewModelScope.launch {
            val item = runCatching { library.item(k) }.getOrElse { e -> _state.update { it.copy(error = e.message ?: "Unavailable") }; return@launch }
            if (read < shownRead) return@launch
            shownRead = read
            _state.update { it.copy(item = item, error = null, debridSet = resolver.debridService() != null) }
            launch {
                metadata.refreshKeyState()
                val details = metadata.details(item)
                // The details carry the item as it was when this read began, with where it was watched to.
                if (read == shownRead) _state.update { it.copy(details = details) }
                // Trailers: the source's own files and the metadata provider's YouTube ones.
                if (_state.value.trailers.isEmpty()) launch {
                    val found = runCatching { library.trailers(item, details.trailers) }.getOrDefault(details.trailers)
                    _state.update { it.copy(trailers = found) }
                }
                // Movies list their sources beside the details. Add-ons find streams by IMDb id, which the metadata
                // provider may know when the source does not; resolving waits for it (or for its absence).
                if (item.type == MediaType.MOVIE && sourcesJob == null) sourcesJob = launch {
                    // The id is the source's own when it has one, otherwise TMDB's (details() fills it in from TMDB).
                    val from = if (item.imdbId == null && details.metadataSource == "TMDB") com.magstrem.core.data.media.ImdbFrom.METADATA else com.magstrem.core.data.media.ImdbFrom.SOURCE
                    resolver.resolve(item, details.item.imdbId, currentLinks(), onNote = { n -> _state.update { it.copy(addonNote = n) } },
                        overrideFrom = from, onReport = { r -> _state.update { it.copy(addonReport = r) } })
                        .collect { list -> _state.update { it.copy(sources = list) } }
                }
            }
            if (_state.value.related.isEmpty() && (item.type == MediaType.MOVIE || item.type == MediaType.SERIES)) launch {
                _state.update { it.copy(related = library.related(item)) }
            }
            if (item.type == MediaType.SERIES) {
                val seasons = runCatching { library.children(item) }.getOrDefault(emptyList()).sortedBy { it.seasonNumber ?: 0 }
                _state.update { it.copy(seasons = seasons) }
                val current = _state.value.season?.let { s -> seasons.firstOrNull { it.key == s.key } } ?: seasons.firstOrNull()
                current?.let { selectSeason(it) }
            }
        }
    }

    /** The link choice as stored now (read once per search, so a title page never searches with a stale default). */
    private suspend fun currentLinks(): com.magstrem.core.model.VodLinks =
        runCatching { settings.vodLinks.first() }.getOrDefault(com.magstrem.core.model.VodLinks.PROVIDER_FIRST)

    /** Opens the sources drawer for [item] (an episode, or the movie itself). */
    fun showSources(item: MediaItem) {
        drawerJob?.cancel()
        _state.update {
            val same = item.key == it.item?.key
            it.copy(sourcesFor = item, drawerSources = if (same) it.sources else null, drawerNote = if (same) it.addonNote else null, drawerReport = if (same) it.addonReport else null)
        }
        if (item.key == _state.value.item?.key && _state.value.sources != null) return
        drawerJob = viewModelScope.launch {
            val seriesDetails = _state.value.details
            val seriesImdb = seriesDetails?.item?.imdbId.takeIf { item.type == MediaType.EPISODE }
            val from = if (_state.value.item?.imdbId == null && seriesDetails?.metadataSource == "TMDB") com.magstrem.core.data.media.ImdbFrom.METADATA else com.magstrem.core.data.media.ImdbFrom.SOURCE
            val note = { n: String? -> _state.update { st -> if (st.sourcesFor?.key == item.key) st.copy(drawerNote = n) else st } }
            val report = { r: com.magstrem.core.data.media.AddonReport -> _state.update { st -> if (st.sourcesFor?.key == item.key) st.copy(drawerReport = r) else st } }
            resolver.resolve(item, seriesImdb, currentLinks(), onNote = note, overrideFrom = from, onReport = report).collect { list -> _state.update { st -> if (st.sourcesFor?.key == item.key) st.copy(drawerSources = list) else st } }
        }
    }

    fun hideSources() {
        drawerJob?.cancel()
        _state.update { it.copy(sourcesFor = null, drawerSources = null, drawerReport = null) }
    }

    fun setEpisodeQuery(q: String) = _state.update { it.copy(episodeQuery = q) }
    fun toggleEpisodeSort() = _state.update {
        it.copy(episodeSort = if (it.episodeSort == com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST) com.magstrem.core.playback.EpisodeNavigator.Sort.NEWEST else com.magstrem.core.playback.EpisodeNavigator.Sort.OLDEST)
    }
    fun toggleUnwatchedOnly() = _state.update { it.copy(unwatchedOnly = !it.unwatchedOnly) }

    fun selectSeason(season: MediaItem) {
        _state.update { it.copy(season = season, episodes = emptyList()) }
        viewModelScope.launch {
            val eps = runCatching { library.children(season) }.getOrDefault(emptyList()).sortedBy { it.episodeNumber ?: 0 }
            _state.update { st ->
                st.copy(episodes = eps, upNext = eps.firstOrNull { e -> e.progress?.let { !it.completed && it.positionMs > 0 } == true }
                    ?: eps.firstOrNull { it.progress?.completed != true } ?: eps.firstOrNull())
            }
        }
    }

    /** Puts the title on My list, or takes it off. */
    fun toggleMyList(item: MediaItem) = viewModelScope.launch { myList.toggle(item) }

    fun toggleWatched(item: MediaItem) = viewModelScope.launch {
        progress.markWatched(item, watched = item.progress?.completed != true)
        reload()
    }

    /** The viewer's debrid service for torrent streams, or null when none is set. */
    fun debridService(): com.magstrem.core.data.debrid.DebridProvider? = resolver.debridService()

    /**
     * Makes a 24/7 channel of this series (in order from S1 E1, or [shuffled]) and reports the new channel's id with
     * what it shows now; a null id when the source listed no episodes (then no channel is kept).
     */
    fun makeSeriesChannel(shuffled: Boolean, done: (Long?, String) -> Unit) = viewModelScope.launch {
        val show = (_state.value.details?.item ?: _state.value.item)?.takeIf { it.type == MediaType.SERIES } ?: return@launch
        val recipe = com.magstrem.core.data.customtv.ChannelRecipe.Series(show.key.sourceId, show.key.itemId, show.title, shuffled)
        val id = customTv.create("${show.title} 24/7", recipe)
        val on = runCatching { customTv.channel(id)?.let { customTv.onNow(it) } }.getOrNull()
        if (on == null) {
            customTv.delete(id)
            done(null, "No episodes of ${show.title} could be listed from its source, so no channel was made.")
        } else {
            done(id, "${show.title} 24/7 is in My channels (Guide → My channels). On now: ${on.item.displayTitle}" + if (on.slot.entry.estimated) " (times approximate)" else "")
        }
    }
}
