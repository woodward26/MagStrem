package com.magstrem.feature.sports

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.sports.SportsRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.FavoriteTeam
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FixtureDetail
import com.magstrem.core.model.Sport
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.SportsSettings
import com.magstrem.core.model.StandingRow
import com.magstrem.core.model.Team
import com.magstrem.core.player.awaitPicture
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class HubUiState(
    val configured: Boolean? = null,
    val date: LocalDate = LocalDate.now(),
    val sport: Sport? = null,
    val fixtures: List<Fixture> = emptyList(),
    val favorites: List<FavoriteTeam> = emptyList(),
    val reminders: Set<String> = emptySet(),
    val loading: Boolean = false,
    val error: String? = null,
    val liveOnly: Boolean = false,
    /** The Highlights chip is chosen: highlight cards instead of the day's games. */
    val highlightsMode: Boolean = false,
    /**
     * The viewer's channels showing each fixture, best first: those whose guide shows the game, then a listed
     * broadcaster on a channel without guide data at that time. Never a channel whose guide shows something else.
     */
    val channels: Map<String, List<ChannelSuggestion>> = emptyMap(),
    /** What the guide update is doing ("Reading … programmes"), while one runs; null otherwise. */
    val guideStatus: String? = null,
    /** The game the viewer chose for the window at the top; null: the first live game with a channel. */
    val chosenId: String? = null,
    /** The channel playing in the window; null when nothing plays there. */
    val windowChannelId: Long? = null,
    /** Why the window shows no picture ("locked", "can't be played"); null otherwise. */
    val windowNote: String? = null,
) {
    /**
     * The game in the window, among the games the filter shows (a sport, or live only): the one chosen, else a live
     * game with a channel showing it (a favourite team's first), else the first live game, else null.
     */
    fun featured(isFavourite: (Fixture) -> Boolean = { false }): Fixture? = visible.let { shown ->
        shown.firstOrNull { it.id == chosenId }
            ?: shown.filter { it.status.isLive && channels[it.id].orEmpty().isNotEmpty() }.let { l -> l.firstOrNull(isFavourite) ?: l.firstOrNull() }
            ?: shown.firstOrNull { it.status.isLive }
    }

    /** Games live now, by kick-off. */
    val liveNow: List<Fixture> get() = visible.filter { it.status.isLive }

    /** Games the filter shows starting within the next three hours. */
    val startingSoon: Int get() = System.currentTimeMillis().let { now -> visible.count { !it.status.isLive && it.status != com.magstrem.core.model.MatchStatus.FINISHED && it.startMillis in now..(now + 3 * 3_600_000L) } }

    /** The rest of the day's games in league rows (league order as the source lists them), live ones left to [liveNow]. */
    val byLeague: List<Pair<String, List<Fixture>>> get() = visible.filter { !it.status.isLive }.groupBy { it.league.name }.toList()

    val sports: List<Sport> get() = fixtures.map { it.sport }.distinct().sortedBy { it.ordinal }
    val liveCount: Int get() = fixtures.count { it.status.isLive }
    /** Live first, then upcoming by kick-off, then finished. */
    val visible: List<Fixture> get() = fixtures
        .filter { (sport == null || it.sport == sport) && (!liveOnly || it.status.isLive) }
        .sortedWith(compareBy({ if (it.status.isLive) 0 else if (it.status == com.magstrem.core.model.MatchStatus.FINISHED) 2 else 1 }, { it.startMillis }))
}

@HiltViewModel
class SportsHubViewModel @Inject constructor(
    private val sports: SportsRepository,
    private val highlightsRepo: com.magstrem.core.data.highlights.HighlightsRepository,
    private val epg: com.magstrem.core.data.EpgRepository,
    private val scheduler: com.magstrem.core.data.work.RefreshScheduler,
    private val channelRepo: com.magstrem.core.data.ChannelRepository,
    private val settingsRepo: SettingsRepository,
    private val playerFactory: com.magstrem.core.player.LivePlayerFactory,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
) : ViewModel() {
    private val base = MutableStateFlow(HubUiState())
    val state: StateFlow<HubUiState> = combine(base, sports.observeFavorites(), sports.observeReminderIds(), sports.lastError) { s, fav, rem, err ->
        s.copy(favorites = fav, reminders = rem, error = err)
    }.combine(scheduler.epgStatus) { s, g -> s.copy(guideStatus = g) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HubUiState())

    init {
        // The guide is how games are matched to channels: an old or missing guide is updated on opening, and
        // the channels are worked out again the moment an update finishes.
        scheduler.refreshEpgIfStale(epg)
        viewModelScope.launch { epg.updates.distinctUntilChanged().drop(1).collect { matchChannels() } }
    }
    private var job: Job? = null

    init { load() }

    fun shiftDay(delta: Long) { base.update { it.copy(date = it.date.plusDays(delta)) }; load() }
    fun today() { base.update { it.copy(date = LocalDate.now()) }; load() }
    fun selectSport(s: Sport?) { base.update { it.copy(sport = s, liveOnly = false, highlightsMode = false) }; followFilter() }
    fun showLiveOnly() { base.update { it.copy(liveOnly = true, sport = null, highlightsMode = false) }; followFilter() }

    /**
     * After the filter changes, the window follows the featured game: a game the filter hides stops being chosen, and
     * the window plays the new featured game's first channel (or stops when that game has none of the viewer's).
     */
    private fun followFilter() {
        val st = base.value
        if (st.chosenId != null && st.visible.none { it.id == st.chosenId }) base.update { it.copy(chosenId = null) }
        val f = featured()
        val channels = f?.let { base.value.channels[it.id] }.orEmpty()
        if (channels.any { it.channelId == base.value.windowChannelId }) return
        val first = channels.firstOrNull()
        if (first != null) playInWindow(first.channelId)
        else { windowJob?.cancel(); _window.value?.release(); _window.value = null; base.update { it.copy(windowChannelId = null, windowNote = null) } }
    }

    /** Highlights from YouTube (the viewer's key) and the add-ons' sports catalogs, one list; loaded when first shown. */
    private val _highlights = MutableStateFlow<List<com.magstrem.core.data.highlights.HighlightItem>?>(null)
    val highlights: StateFlow<List<com.magstrem.core.data.highlights.HighlightItem>?> = _highlights.asStateFlow()
    val hasYouTubeKey: Boolean get() = highlightsRepo.hasYouTubeKey()

    fun showHighlights() {
        base.update { it.copy(highlightsMode = true, liveOnly = false, sport = null) }
        if (_highlights.value == null) viewModelScope.launch { _highlights.value = runCatching { highlightsRepo.highlights() }.getOrDefault(emptyList()) }
    }

    fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            sports.refreshKeys()
            val configured = sports.isConfigured()
            base.update { it.copy(configured = configured, loading = configured) }
            if (!configured) return@launch
            // Today's list refreshes every minute so live scores move; the repository caches under the hood.
            do {
                val list = sports.fixtures(base.value.date, ZoneId.systemDefault())
                base.update { it.copy(fixtures = list, loading = false) }
                matchChannels()
                if (base.value.date != LocalDate.now()) break
                delay(60_000)
            } while (true)
        }
    }

    /** Channels only matter for games that are on or about to be. */
    private suspend fun matchChannels() {
        val now = System.currentTimeMillis()
        val soon = base.value.fixtures.filter { it.status.isLive || it.startMillis in now..(now + 6 * 3_600_000L) }
        val watch = runCatching { sports.watchable(soon) }.getOrDefault(emptyMap())
        base.update { st ->
            st.copy(channels = watch.mapValues { (_, l) -> l.filter { it.evidence != com.magstrem.core.model.MatchEvidence.POSSIBLE } }.filterValues { it.isNotEmpty() })
        }
        autoPlay()
    }

    fun toggleReminder(f: Fixture) = viewModelScope.launch { sports.toggleReminder(f) }
    fun isFavorite(team: Team, favs: List<FavoriteTeam>) = sports.isFavorite(team, favs)

    // ---- The game window at the top ----

    private val _window = MutableStateFlow<com.magstrem.core.player.LivePlayerController?>(null)
    /** The player in the game window; null when nothing plays there. */
    val window: StateFlow<com.magstrem.core.player.LivePlayerController?> = _window.asStateFlow()
    private var windowJob: Job? = null
    /** The hub is on screen: the window may play. */
    private var windowActive = false

    private fun favourite(f: Fixture): Boolean = state.value.favorites.let { favs -> sports.isFavorite(f.home, favs) || sports.isFavorite(f.away, favs) }

    /** The game in the window now (see [HubUiState.featured]). */
    fun featured(): Fixture? = state.value.featured(::favourite)

    /**
     * The hub is shown: the player that went full screen from the window comes back still running (the picture never
     * stops), with its game; otherwise the featured game's first channel starts.
     */
    fun startWindow() {
        windowActive = true
        handoff.takeAny()?.let { c ->
            _window.value?.release()
            _window.value = c
            val id = c.request?.channelId
            val game = base.value.channels.entries.firstOrNull { (_, l) -> l.any { it.channelId == id } }?.key
            base.update { it.copy(windowChannelId = id, windowNote = null, chosenId = game ?: it.chosenId) }
            return
        }
        autoPlay()
    }

    /** Off screen (another screen, not full screen): the window stops so it holds no connection. */
    fun stopWindow() {
        windowActive = false
        windowJob?.cancel()
        _window.value?.release()
        _window.value = null
        base.update { it.copy(windowChannelId = null) }
    }

    /** A game chosen from the rows: into the window, on its first channel when it has one. */
    fun choose(f: Fixture) {
        base.update { it.copy(chosenId = f.id, windowNote = null) }
        val first = base.value.channels[f.id]?.firstOrNull()
        if (first != null) playInWindow(first.channelId) else { windowJob?.cancel(); _window.value?.release(); _window.value = null; base.update { it.copy(windowChannelId = null) } }
    }

    /** The viewer picks another channel showing the featured game: into the window, and the game remembers it. */
    fun pick(channelId: Long) {
        featured()?.let { sports.chosenFor(it, channelId) }
        playInWindow(channelId)
    }

    private fun playInWindow(channelId: Long) {
        if (!windowActive) return
        if (base.value.windowChannelId == channelId && _window.value != null) return
        base.update { it.copy(windowChannelId = channelId, windowNote = null) }
        windowJob?.cancel()
        windowJob = viewModelScope.launch {
            val request = runCatching { channelRepo.playbackRequest(channelId) }.getOrElse { e ->
                val note = if (e is com.magstrem.core.data.ChannelLockedException) "This channel is locked: OK opens it with the PIN" else "This channel can't be played right now"
                _window.value?.suspendPlayback()
                base.update { if (it.windowChannelId == channelId) it.copy(windowNote = note) else it }
                return@launch
            }
            val player = _window.value ?: playerFactory.createPreview(settingsRepo.current().bufferProfile).also { _window.value = it }
            player.play(request)
            player.state.awaitPicture(channelId)
            sports.played(channelId)
        }
    }

    /** The featured game starts in the window when nothing plays there yet. */
    private fun autoPlay() {
        if (!windowActive || _window.value != null || windowJob?.isActive == true) return
        val f = featured() ?: return
        base.value.channels[f.id]?.firstOrNull()?.let { playInWindow(it.channelId) }
    }

    /**
     * Full screen for [channelId]: the window's player goes along still running when it shows that channel; otherwise
     * it stops, so the two never compete for the provider's connection.
     */
    fun handOffWindow(channelId: Long) {
        featured()?.let { sports.chosenFor(it, channelId) }
        val p = _window.value
        windowJob?.cancel()
        if (p != null && base.value.windowChannelId == channelId) {
            _window.value = null
            handoff.park(p)
        } else {
            p?.release()
            _window.value = null
        }
        base.update { it.copy(windowChannelId = null) }
    }

    override fun onCleared() {
        windowJob?.cancel()
        _window.value?.release()
        _window.value = null
    }
}

data class FixtureUiState(
    val detail: FixtureDetail? = null,
    val where: List<ChannelSuggestion>? = null,
    val favorites: List<FavoriteTeam> = emptyList(),
    val reminders: Set<String> = emptySet(),
    val error: String? = null,
    /** The channel playing in the match centre's window; null when nothing plays there. */
    val windowChannelId: Long? = null,
    /** Why the window shows no picture ("locked", "can't be played"); null otherwise. */
    val windowNote: String? = null,
)

@HiltViewModel
class FixtureViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sports: SportsRepository,
    private val playlists: com.magstrem.core.data.PlaylistRepository,
    private val channels: com.magstrem.core.data.ChannelRepository,
    private val settingsRepo: SettingsRepository,
    private val playerFactory: com.magstrem.core.player.LivePlayerFactory,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
) : ViewModel() {
    /** Every channel of the viewer's playlists, for "Fix channel" (loaded when the list is opened). */
    private val _allChannels = MutableStateFlow<List<com.magstrem.core.model.Channel>?>(null)
    val allChannels: StateFlow<List<com.magstrem.core.model.Channel>?> = _allChannels.asStateFlow()

    fun loadChannels() = viewModelScope.launch {
        if (_allChannels.value != null) return@launch
        _allChannels.value = runCatching { playlists.observe().first().flatMap { channels.zapList(it.id) } }.getOrDefault(emptyList())
    }

    /** Saves the viewer's channel for [teamName]'s games (null: the whole league) and shows it at once. */
    fun fixChannel(teamName: String?, channel: com.magstrem.core.model.Channel) = viewModelScope.launch {
        val f = base.value.detail?.fixture ?: return@launch
        runCatching { sports.fixChannel(f, teamName, channel) }
        base.update { it.copy(where = runCatching { sports.whereToWatch(f) }.getOrDefault(emptyList())) }
    }

    /** Forgets the fixes for this game's teams and league, back to the matcher's own suggestions. */
    fun clearFix() = viewModelScope.launch {
        val f = base.value.detail?.fixture ?: return@launch
        runCatching { listOf(f.home.name, f.away.name, null).forEach { sports.clearFix(f, it) } }
        base.update { it.copy(where = runCatching { sports.whereToWatch(f) }.getOrDefault(emptyList())) }
    }

    private val id: String = savedState.get<String>("id").orEmpty()
    private val base = MutableStateFlow(FixtureUiState())
    val state: StateFlow<FixtureUiState> = combine(base, sports.observeFavorites(), sports.observeReminderIds()) { s, f, r -> s.copy(favorites = f, reminders = r) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FixtureUiState())

    // The window in the corner (declared before init, whose first pass may already start it).
    private val _window = MutableStateFlow<com.magstrem.core.player.LivePlayerController?>(null)
    /** The player in the window; null when nothing plays there. */
    val window: StateFlow<com.magstrem.core.player.LivePlayerController?> = _window.asStateFlow()
    private var windowJob: Job? = null
    /** The page is on screen: the window may play. */
    private var windowActive = false

    init {
        viewModelScope.launch {
            var first = true
            while (true) {
                val d = sports.detail(id)
                if (d == null) { base.update { it.copy(error = sports.lastError.value ?: "Match unavailable") }; return@launch }
                base.update { it.copy(detail = d, error = null) }
                if (first) {
                    first = false
                    launch {
                        base.update { it.copy(where = runCatching { sports.whereToWatch(d.fixture) }.getOrDefault(emptyList())) }
                        autoPlay()
                    }
                }
                // A game that starts while the page is open starts in the window too.
                autoPlay()
                if (!d.fixture.status.isLive) break
                delay(30_000)
            }
        }
    }

    fun toggleFavorite(team: Team) = viewModelScope.launch { sports.toggleFavorite(team) }
    fun toggleReminder() = viewModelScope.launch { base.value.detail?.fixture?.let { sports.toggleReminder(it) } }
    fun isFavorite(team: Team) = sports.isFavorite(team, state.value.favorites)

    // ---- The window in the corner: the game playing while the page is open ----

    /**
     * The page is shown: the player that went full screen from the window comes back still running; otherwise a game
     * in progress starts on the best of the viewer's channels for it (the matcher ranks them: the guide naming the
     * teams first, then the viewer's preferred feeds).
     */
    fun startWindow() {
        windowActive = true
        handoff.takeAny()?.let { c ->
            _window.value?.release()
            _window.value = c
            base.update { it.copy(windowChannelId = c.request?.channelId, windowNote = null) }
            return
        }
        autoPlay()
    }

    /** Off screen (another screen, not full screen): the window stops so it holds no connection. */
    fun stopWindow() {
        windowActive = false
        windowJob?.cancel()
        _window.value?.release()
        _window.value = null
        base.update { it.copy(windowChannelId = null) }
    }

    /** The viewer picks [channelId] for this game: the game remembers it once its picture is on. */
    fun chosen(channelId: Long) { base.value.detail?.fixture?.let { sports.chosenFor(it, channelId) } }

    /** Plays the viewer's pick in the window: a listed broadcast, or any channel from "Other channels". */
    fun pick(channelId: Long) {
        chosen(channelId)
        playInWindow(channelId)
    }

    private fun playInWindow(channelId: Long) {
        if (!windowActive) return
        if (base.value.windowChannelId == channelId && _window.value != null && base.value.windowNote == null) return
        base.update { it.copy(windowChannelId = channelId, windowNote = null) }
        windowJob?.cancel()
        windowJob = viewModelScope.launch {
            val request = runCatching { channels.playbackRequest(channelId) }.getOrElse { e ->
                val note = if (e is com.magstrem.core.data.ChannelLockedException) "This channel is locked: OK opens it with the PIN" else "This channel can't be played right now"
                _window.value?.suspendPlayback()
                base.update { if (it.windowChannelId == channelId) it.copy(windowNote = note) else it }
                return@launch
            }
            val player = _window.value ?: playerFactory.createPreview(settingsRepo.current().bufferProfile).also { _window.value = it }
            player.play(request)
            player.state.awaitPicture(channelId)
            sports.played(channelId)
        }
    }

    /** A game in progress with a channel of the viewer's starts on the first (best) one when nothing plays yet. */
    private fun autoPlay() {
        if (!windowActive || _window.value != null || windowJob?.isActive == true) return
        val s = base.value
        if (s.detail?.fixture?.status?.isLive != true) return
        s.where?.firstOrNull()?.let { playInWindow(it.channelId) }
    }

    /**
     * Full screen for [channelId]: the window's player goes along still running when it shows that channel; otherwise
     * it stops, so the two never compete for the provider's connection.
     */
    fun handOffWindow(channelId: Long) {
        chosen(channelId)
        val p = _window.value
        windowJob?.cancel()
        if (p != null && base.value.windowChannelId == channelId && base.value.windowNote == null) {
            _window.value = null
            handoff.park(p)
        } else {
            p?.release()
            _window.value = null
        }
        base.update { it.copy(windowChannelId = null) }
    }

    override fun onCleared() {
        windowJob?.cancel()
        _window.value?.release()
        _window.value = null
    }
}

@HiltViewModel
class LeagueTableViewModel @Inject constructor(savedState: SavedStateHandle, sports: SportsRepository) : ViewModel() {
    val name: String = savedState.get<String>("name").orEmpty()
    private val _rows = MutableStateFlow<List<StandingRow>?>(null)
    val rows: StateFlow<List<StandingRow>?> = _rows.asStateFlow()
    val error = sports.lastError

    init {
        val id = savedState.get<String>("leagueId").orEmpty()
        viewModelScope.launch { _rows.value = sports.standings(id) }
    }
}

data class SportsSettingsUi(
    val settings: SportsSettings = SportsSettings(),
    val footballData: String = "",
    val sportsDb: String = "",
    val feeds: String = "",
    val saved: Boolean = false,
    val tickerEnabled: Boolean = true,
    val tickerFeeds: Set<com.magstrem.core.model.TickerFeed> = com.magstrem.core.model.TickerFeed.DEFAULT,
    val tickerLook: com.magstrem.core.model.TickerLook = com.magstrem.core.model.TickerLook(),
    val hideScores: Boolean = false,
    /** Fan View opens by itself on a matched game. */
    val fanViewAutoOpen: Boolean = false,
    /** Picture width in Fan View, percent (65 or 70). */
    val fanViewSplit: Int = 65,
)

@HiltViewModel
class SportsSettingsViewModel @Inject constructor(private val sports: SportsRepository, private val settings: SettingsRepository) : ViewModel() {
    private val form = MutableStateFlow(SportsSettingsUi())
    val state: StateFlow<SportsSettingsUi> = combine(
        form, sports.settingsFlow, settings.tickerEnabled, settings.tickerFeeds, settings.settings.map { it.hideScores },
    ) { f, s, te, tf, hide ->
        f.copy(settings = s, tickerEnabled = te, tickerFeeds = tf, hideScores = hide)
    }
        .combine(kotlinx.coroutines.flow.combine(settings.fanViewAutoOpen, settings.fanViewSplit) { a, b -> a to b }) { st, (auto, split) -> st.copy(fanViewAutoOpen = auto, fanViewSplit = split) }
        .combine(settings.tickerLook) { st, look -> st.copy(tickerLook = look) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SportsSettingsUi())
    val lastError = sports.lastError

    init {
        viewModelScope.launch {
            sports.refreshKeys()
            form.update { it.copy(feeds = sports.settingsFlow.stateIn(viewModelScope).value.preferredFeeds.joinToString(", ")) }
        }
    }

    fun setFootballData(v: String) = form.update { it.copy(footballData = v, saved = false) }
    fun setSportsDb(v: String) = form.update { it.copy(sportsDb = v, saved = false) }
    fun setFeeds(v: String) = form.update { it.copy(feeds = v, saved = false) }

    /** TheSportsDB documents "123" as its free public key (30 requests/minute, no live scores). */
    fun useFreeSportsDbKey() = form.update { it.copy(sportsDb = "123", saved = false) }

    fun save() = viewModelScope.launch {
        val f = form.value
        if (f.footballData.isNotBlank()) sports.setKey(SportsProviderId.FOOTBALL_DATA, f.footballData)
        if (f.sportsDb.isNotBlank()) sports.setKey(SportsProviderId.THESPORTSDB, f.sportsDb)
        settings.setSportsFeeds(f.feeds.split(',', ' ').filter { it.isNotBlank() })
        form.update { it.copy(footballData = "", sportsDb = "", saved = true) }
    }

    fun clear(provider: SportsProviderId) = viewModelScope.launch { sports.setKey(provider, null) }
    fun toggleOverlay() = viewModelScope.launch { settings.setSportsOverlay(!state.value.settings.overlayEnabled) }
    fun toggleEspn() = viewModelScope.launch { sports.setEspnEnabled(!state.value.settings.espnEnabled) }
    fun toggleLeagueFeeds() = viewModelScope.launch { sports.setLeagueFeedsEnabled(!state.value.settings.leagueFeedsEnabled) }
    fun toggleTicker() = viewModelScope.launch { settings.setTickerEnabled(!state.value.tickerEnabled) }
    private fun changeTicker(update: (com.magstrem.core.model.TickerLook) -> com.magstrem.core.model.TickerLook) = viewModelScope.launch { settings.setTickerLook(update(state.value.tickerLook)) }
    fun cycleTickerOpacity() = changeTicker { it.copy(opacity = com.magstrem.core.model.TickerOpacity.entries.let { e -> e[(it.opacity.ordinal + 1) % e.size] }) }
    fun cycleTickerPosition() = changeTicker { it.copy(position = com.magstrem.core.model.TickerPosition.entries.let { e -> e[(it.position.ordinal + 1) % e.size] }) }
    fun toggleTickerOverChannels() = changeTicker { it.copy(overChannels = !it.overChannels) }
    fun toggleHideScores() = viewModelScope.launch { settings.setHideScores(!state.value.hideScores) }
    fun toggleFanViewAutoOpen() = viewModelScope.launch { settings.setFanViewAutoOpen(!state.value.fanViewAutoOpen) }
    fun cycleFanViewSplit() = viewModelScope.launch { settings.setFanViewSplit(if (state.value.fanViewSplit == 65) 70 else 65) }
    fun toggleTickerFeed(feed: com.magstrem.core.model.TickerFeed) = viewModelScope.launch {
        val now = state.value.tickerFeeds
        settings.setTickerFeeds(if (feed in now) now - feed else now + feed)
    }
}
