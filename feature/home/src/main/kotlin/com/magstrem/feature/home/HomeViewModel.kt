package com.magstrem.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.data.RecommendationRepository
import com.magstrem.core.data.RecommendedChannel
import com.magstrem.core.data.RecommendedMedia
import com.magstrem.core.data.ReminderRepository
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MediaSourceRepository
import com.magstrem.core.data.media.MyListRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.data.media.TitleAction
import com.magstrem.core.data.media.TitleActions
import com.magstrem.core.data.media.TitleMenu
import com.magstrem.core.model.MediaItem
import com.magstrem.core.player.LivePlayerController
import com.magstrem.core.player.LivePlayerFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.asStateFlow
import com.magstrem.core.data.sports.SportsRepository
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.FavoriteTeam
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.HomeLayoutDefaults
import com.magstrem.core.model.HomeRowSetting
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.Profile
import com.magstrem.core.model.Reminder
import com.magstrem.core.model.ResumeEntry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate
import javax.inject.Inject

data class OnNowItem(val channel: Channel, val programme: EpgProgramme)

/** A fixture and the user's channel most likely showing it (null when no channel matched). */
data class SportsItem(
    val fixture: Fixture,
    val channel: ChannelSuggestion?,
    val favorite: Boolean,
    /** Artwork the guide gives the programme on that channel right now, when it has any. */
    val art: String? = null,
)

/** One slide of the billboard at the top of Home. [channelId] is set when a live picture can play behind it. */
sealed interface HomeHero {
    val id: String
    val channelId: Long? get() = null

    data class Match(val item: SportsItem, val programme: EpgProgramme?) : HomeHero {
        override val id get() = "m:" + item.fixture.id
        override val channelId get() = item.channel?.channelId
    }
    data class OnNow(val item: OnNowItem) : HomeHero {
        override val id get() = "n:" + item.channel.id
        override val channelId get() = item.channel.id
    }
    data class Resume(val entry: ResumeEntry) : HomeHero {
        override val id get() = "r:" + entry.key.encode()
    }
    data class Title(val item: MediaItem, val kicker: String) : HomeHero {
        override val id get() = "t:" + item.key.encode()
    }
}

data class HomeUiState(
    val loading: Boolean = true,
    val profile: Profile? = null,
    val layout: List<HomeRowSetting> = HomeLayoutDefaults.rows,
    val playlists: List<Playlist> = emptyList(),
    val recent: List<Channel> = emptyList(),
    val favorites: List<Channel> = emptyList(),
    val onNow: List<OnNowItem> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val categories: List<ChannelCategory> = emptyList(),
    val refreshing: Boolean = false,
    val resume: List<ResumeEntry> = emptyList(),
    val forYouNow: List<RecommendedChannel> = emptyList(),
    val forYouMedia: List<RecommendedMedia> = emptyList(),
    val posterDepth: Boolean = false,
    val liveSports: List<SportsItem> = emptyList(),
    val teamGames: List<SportsItem> = emptyList(),
    /** Recently added titles from the user's media sources, artwork first. */
    val newTitles: List<MediaItem> = emptyList(),
    /** Newest films and series across the viewer's media sources, for the "Recently added" rows. */
    val newMovies: List<MediaItem> = emptyList(),
    val newSeries: List<MediaItem> = emptyList(),
    /** The profile's My list, last added first. */
    val myList: List<MediaItem> = emptyList(),
    val livePreviews: Boolean = true,
    /** Channel currently playing behind the billboard (null when nothing is tuned). */
    val previewChannelId: Long? = null,
) {
    /** Billboard slides: live games on the user's channels, what they were watching, new titles, what is on now. */
    val featured: List<HomeHero> get() {
        val matches = liveSports.filter { it.channel != null }.take(3)
            .map { m -> HomeHero.Match(m, onNow.firstOrNull { it.channel.id == m.channel?.channelId }?.programme) }
        val taken = matches.mapNotNull { it.channelId }.toSet()
        return (matches +
            listOfNotNull(resume.firstOrNull()?.let { HomeHero.Resume(it) }) +
            newTitles.take(4).map { HomeHero.Title(it, if (it.type == com.magstrem.core.model.MediaType.SERIES) "New series in your library" else "New film in your library") } +
            onNow.filter { it.channel.id !in taken }.take(if (matches.isEmpty()) 3 else 1).map { HomeHero.OnNow(it) }
        ).distinctBy { it.id }.take(8)
    }
    val hero: HomeHero? get() = featured.firstOrNull()
}

private data class Lists(val recent: List<Channel>, val favorites: List<Channel>, val categories: List<ChannelCategory>, val reminders: List<Reminder>)

@HiltViewModel
class HomeViewModel @Inject constructor(
    playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val profiles: ProfileRepository,
    reminders: ReminderRepository,
    private val settings: SettingsRepository,
    private val epg: EpgRepository,
    scheduler: RefreshScheduler,
    progress: ProgressRepository,
    private val recommendations: RecommendationRepository,
    private val sports: SportsRepository,
    private val library: LibraryRepository,
    mediaSources: MediaSourceRepository,
    private val playerFactory: LivePlayerFactory,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
    myList: MyListRepository,
    private val titleMenu: TitleMenu,
) : ViewModel() {
    /** The quick menu of a title card (hold OK or the Menu key), or null when closed. */
    private val _actions = MutableStateFlow<TitleActions?>(null)
    val actions: StateFlow<TitleActions?> = _actions.asStateFlow()

    fun openActions(rowId: String, item: MediaItem) {
        viewModelScope.launch { _actions.value = titleMenu.open(rowId, item) }
    }

    fun closeActions() { _actions.value = null }

    /** Does [action]; the rows follow on their own (My list and Continue watching are observed). */
    fun act(action: TitleAction) {
        val a = _actions.value ?: return
        _actions.value = null
        viewModelScope.launch { titleMenu.act(a, action) }
    }

    private val saved = myList.observe()

    private val newTitles = MutableStateFlow<List<MediaItem>>(emptyList())
    private val newByType = MutableStateFlow<Pair<List<MediaItem>, List<MediaItem>>>(emptyList<MediaItem>() to emptyList())

    // Live picture behind the billboard: one muted player, tuned after the slide has rested for a moment and
    // stopped before any full-screen playback, so one-stream accounts never need two connections.
    private val _preview = MutableStateFlow<LivePlayerController?>(null)
    val preview: StateFlow<LivePlayerController?> = _preview.asStateFlow()
    private val previewChannel = MutableStateFlow<Long?>(null)
    private var previewJob: Job? = null
    private val recs = MutableStateFlow<Pair<List<RecommendedChannel>, List<RecommendedMedia>>>(emptyList<RecommendedChannel>() to emptyList())
    private val resume = progress.observeContinueWatching()
    private val playlistFlow = playlists.observe()
    private val categories = playlistFlow.map { it.firstOrNull()?.id }.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else channels.observeCategories(id)
    }
    private val layout = profiles.activeProfileId.flatMapLatest { settings.homeLayout(it) }
    private val lists = combine(channels.observeRecent(15), channels.observeFavorites(), categories, reminders.observeUpcoming()) { r, f, c, rem -> Lists(r, f, c, rem) }
    private val onNow = MutableStateFlow<List<OnNowItem>>(emptyList())
    private val sportsState = MutableStateFlow<Pair<List<SportsItem>, List<SportsItem>>>(emptyList<SportsItem>() to emptyList())

    init {
        // New titles for the billboard, from up to three media sources; refreshed every half hour.
        viewModelScope.launch {
            // Only a different set of sources starts over: a source's status (last error) changing must not, or
            // every fetch, which updates that status, would restart the next one.
            mediaSources.observe().map { list -> list.map { it.id } }.distinctUntilChanged().collectLatest { ids ->
                while (true) {
                    // Newest films and series per source, then together (sources interleaved, so one big
                    // library does not hide the others). The billboard takes a few with artwork from them.
                    val some = ids.take(4)
                    fun mix(lists: List<List<MediaItem>>) = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
                    // A failed source counts as nothing new; a cancelled fetch is not a failure and keeps the rows.
                    suspend fun fetch(id: Long, type: com.magstrem.core.model.MediaType): List<MediaItem> = try {
                        library.recentlyAdded(id, 20, type)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                    val movies = mix(some.map { fetch(it, com.magstrem.core.model.MediaType.MOVIE) })
                    val series = mix(some.map { fetch(it, com.magstrem.core.model.MediaType.SERIES) })
                    // Nothing at all usually means the sources could not be reached: keep what is shown.
                    if (movies.isNotEmpty() || series.isNotEmpty() || newByType.value.let { it.first.isEmpty() && it.second.isEmpty() }) {
                        newByType.value = movies.distinctBy { it.key } to series.distinctBy { it.key }
                        newTitles.value = (movies.take(6) + series.take(6)).sortedByDescending { it.backdropUrl != null }.take(8)
                    }
                    delay(30 * 60_000L)
                }
            }
        }
        // Local recommendations; time-of-day ones change with the clock, so refresh every 15 minutes.
        viewModelScope.launch {
            profiles.activeProfileId.collectLatest {
                while (true) {
                    val ch = runCatching { recommendations.channelsForNow() }.getOrDefault(emptyList())
                    val media = runCatching { recommendations.media() }.getOrDefault(emptyList())
                    recs.value = ch to media
                    delay(15 * 60_000L)
                }
            }
        }
        // "On now" across every channel: favourites and recently watched first, then the rest by number.
        viewModelScope.launch {
            combine(lists, playlistFlow) { l, p -> l to p }.collectLatest { (l, pls) ->
                val preferred = (l.favorites + l.recent).map { it.id }
                while (true) {
                    val now = System.currentTimeMillis()
                    val items = pls.flatMap { pl ->
                        val playing = runCatching { epg.nowPlaying(pl.id, now) }.getOrDefault(emptyMap())
                        if (playing.isEmpty()) emptyList()
                        else runCatching { channels.zapList(pl.id) }.getOrDefault(emptyList()).mapNotNull { ch -> playing[ch.remoteId]?.let { OnNowItem(ch, it) } }
                    }.distinctBy { it.channel.id }
                    val sorted = items.sortedWith(compareBy<OnNowItem>({ preferred.indexOf(it.channel.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.channel.number })).take(40)
                    // The bulk query carries titles and times only. The first cards and the billboard also show the
                    // description, categories and artwork, so those few get the full programme.
                    onNow.value = sorted.mapIndexed { i, it ->
                        if (i >= 12) it else it.copy(programme = runCatching { epg.nowNext(it.channel.playlistId, it.channel.remoteId, now).now }.getOrNull() ?: it.programme)
                    }
                    delay(60_000)
                }
            }
        }
        // Live games and favourite teams' games today, matched to the user's channels. Refreshed every minute
        // (the repository caches provider calls, so this does not hit the network every time).
        viewModelScope.launch {
            sports.observeFavorites().collectLatest { favs ->
                while (true) {
                    sportsState.value = runCatching { loadSports(favs) }.getOrDefault(sportsState.value)
                    // Every minute, or at once when a guide update finishes (games then find their channels).
                    kotlinx.coroutines.withTimeoutOrNull(60_000) {
                        epg.updates.distinctUntilChanged().drop(1).first()
                    }
                }
            }
        }
    }

    private suspend fun loadSports(favs: List<FavoriteTeam>): Pair<List<SportsItem>, List<SportsItem>> {
        if (!sports.isConfigured()) return emptyList<SportsItem>() to emptyList()
        val live = sports.live()
        val today = runCatching { sports.fixtures(LocalDate.now()) }.getOrDefault(emptyList())
        fun fav(f: Fixture) = sports.isFavorite(f.home, favs) || sports.isFavorite(f.away, favs)
        val teamFixtures = (live + today).distinctBy { it.id }.filter(::fav)
        val watch = sports.watchable((live + teamFixtures).distinctBy { it.id })
        fun item(f: Fixture) = SportsItem(f, watch[f.id].orEmpty().firstOrNull { it.evidence != MatchEvidence.POSSIBLE }, fav(f))
        val liveItems = live.map(::item).sortedWith(compareBy({ !it.favorite }, { it.channel == null }, { it.fixture.league.name })).take(16)
            .map { it.copy(art = it.channel?.let { c -> guideArt(c.channelId) }) }
        val teamItems = teamFixtures.map(::item).sortedWith(compareBy({ it.fixture.status != MatchStatus.LIVE && it.fixture.status != MatchStatus.HALFTIME }, { it.fixture.startMillis }))
        return liveItems to teamItems
    }

    /** The guide's picture for what is on [channelId] now (programme artwork), if it has one. */
    private suspend fun guideArt(channelId: Long): String? = runCatching {
        val ch = channels.channel(channelId) ?: return null
        epg.nowNext(ch.playlistId, ch.remoteId, System.currentTimeMillis()).now?.iconUrl
    }.getOrNull()

    val state: StateFlow<HomeUiState> = combine(playlistFlow, lists, layout, profiles.activeProfile, scheduler.isRefreshing) { pl, l, lay, prof, refreshing ->
        HomeUiState(false, prof, lay, pl, l.recent, l.favorites, emptyList(), l.reminders, l.categories, refreshing)
    }.combine(onNow) { s, n -> s.copy(onNow = n) }
        .combine(resume) { s, r -> s.copy(resume = r) }
        .combine(recs) { s, r -> s.copy(forYouNow = r.first, forYouMedia = r.second) }
        .combine(settings.settings) { s, a -> s.copy(posterDepth = a.posterDepth, livePreviews = a.livePreviews) }
        .combine(sportsState) { s, sp -> s.copy(liveSports = sp.first, teamGames = sp.second) }
        .combine(newTitles) { s, t -> s.copy(newTitles = t) }
        .combine(newByType) { s, n -> s.copy(newMovies = n.first, newSeries = n.second) }
        .combine(saved) { s, m -> s.copy(myList = m) }
        .combine(previewChannel) { s, c -> s.copy(previewChannelId = c) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** Tunes [channelId] behind the billboard after a pause, or stops the preview when it is null. */
    fun previewChannel(channelId: Long?) {
        previewJob?.cancel()
        if (channelId == null) { stopPreview(); return }
        if (channelId == previewChannel.value) return
        previewJob = viewModelScope.launch {
            delay(PREVIEW_DELAY_MS)
            if (!settings.current().livePreviews) return@launch
            val request = runCatching { channels.playbackRequest(channelId) }.getOrNull() ?: return@launch
            val player = _preview.value ?: playerFactory.createPreview(settings.current().bufferProfile, maxVideoHeight = 720, audible = false)
                .also { it.setMuted(true); _preview.value = it }
            player.play(request)
            previewChannel.value = channelId
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        _preview.value?.release()
        _preview.value = null
        previewChannel.value = null
    }

    /** Before opening [channelId] full screen: hand over the picture behind the billboard when it is that channel. */
    fun handOffPreview(channelId: Long) {
        val p = _preview.value
        if (p != null && previewChannel.value == channelId) {
            previewJob?.cancel()
            _preview.value = null
            previewChannel.value = null
            handoff.park(p)
        } else stopPreview()
    }

    override fun onCleared() { stopPreview() }

    private companion object { const val PREVIEW_DELAY_MS = 2_500L }

}
