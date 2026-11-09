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
import com.magstrem.core.data.media.ProgressRepository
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
import java.time.LocalDate
import javax.inject.Inject

data class OnNowItem(val channel: Channel, val programme: EpgProgramme)

/** A fixture and the user's channel most likely showing it (null when no channel matched). */
data class SportsItem(val fixture: Fixture, val channel: ChannelSuggestion?, val favorite: Boolean)

/** What the big banner at the top of Home features. */
sealed interface HomeHero {
    data class Match(val item: SportsItem, val programme: EpgProgramme?) : HomeHero
    data class OnNow(val item: OnNowItem) : HomeHero
    data class Resume(val entry: ResumeEntry) : HomeHero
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
) {
    val hero: HomeHero? get() {
        liveSports.firstOrNull { it.channel != null }?.let { m -> return HomeHero.Match(m, onNow.firstOrNull { it.channel.id == m.channel?.channelId }?.programme) }
        onNow.firstOrNull()?.let { return HomeHero.OnNow(it) }
        resume.firstOrNull()?.let { return HomeHero.Resume(it) }
        return null
    }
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
) : ViewModel() {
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
                    onNow.value = items.sortedWith(compareBy<OnNowItem>({ preferred.indexOf(it.channel.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.channel.number })).take(40)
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
                    delay(60_000)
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
        val teamItems = teamFixtures.map(::item).sortedWith(compareBy({ it.fixture.status != MatchStatus.LIVE && it.fixture.status != MatchStatus.HALFTIME }, { it.fixture.startMillis }))
        return liveItems to teamItems
    }

    val state: StateFlow<HomeUiState> = combine(playlistFlow, lists, layout, profiles.activeProfile, scheduler.isRefreshing) { pl, l, lay, prof, refreshing ->
        HomeUiState(false, prof, lay, pl, l.recent, l.favorites, emptyList(), l.reminders, l.categories, refreshing)
    }.combine(onNow) { s, n -> s.copy(onNow = n) }
        .combine(resume) { s, r -> s.copy(resume = r) }
        .combine(recs) { s, r -> s.copy(forYouNow = r.first, forYouMedia = r.second) }
        .combine(settings.settings) { s, a -> s.copy(posterDepth = a.posterDepth) }
        .combine(sportsState) { s, sp -> s.copy(liveSports = sp.first, teamGames = sp.second) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

}
