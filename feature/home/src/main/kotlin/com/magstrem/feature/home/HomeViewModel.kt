package com.magstrem.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProfileRepository
import com.magstrem.core.data.ReminderRepository
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.model.ResumeEntry
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.HomeLayoutDefaults
import com.magstrem.core.model.HomeRowSetting
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.Profile
import com.magstrem.core.model.Reminder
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
import javax.inject.Inject

data class OnNowItem(val channel: Channel, val programme: EpgProgramme)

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
    val forYouNow: List<com.magstrem.core.data.RecommendedChannel> = emptyList(),
    val forYouMedia: List<com.magstrem.core.data.RecommendedMedia> = emptyList(),
    val posterDepth: Boolean = false,
)

private data class Lists(val recent: List<Channel>, val favorites: List<Channel>, val categories: List<ChannelCategory>, val reminders: List<Reminder>)

@HiltViewModel
class HomeViewModel @Inject constructor(
    playlists: PlaylistRepository,
    channels: ChannelRepository,
    private val profiles: ProfileRepository,
    reminders: ReminderRepository,
    private val settings: SettingsRepository,
    private val epg: EpgRepository,
    scheduler: RefreshScheduler,
    progress: ProgressRepository,
    private val recommendations: com.magstrem.core.data.RecommendationRepository,
) : ViewModel() {
    private val recs = MutableStateFlow<Pair<List<com.magstrem.core.data.RecommendedChannel>, List<com.magstrem.core.data.RecommendedMedia>>>(emptyList<com.magstrem.core.data.RecommendedChannel>() to emptyList())
    private val resume = progress.observeContinueWatching()
    private val playlistFlow = playlists.observe()
    private val categories = playlistFlow.map { it.firstOrNull()?.id }.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else channels.observeCategories(id)
    }
    private val layout = profiles.activeProfileId.flatMapLatest { settings.homeLayout(it) }
    private val lists = combine(channels.observeRecent(15), channels.observeFavorites(), categories, reminders.observeUpcoming()) { r, f, c, rem -> Lists(r, f, c, rem) }
    private val onNow = MutableStateFlow<List<OnNowItem>>(emptyList())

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
        // "On now" for the profile's favourite and recent channels, refreshed every minute.
        viewModelScope.launch {
            lists.collectLatest { l ->
                val candidates = (l.favorites + l.recent).distinctBy { it.id }.take(30)
                while (true) {
                    val now = System.currentTimeMillis()
                    val byPlaylist = candidates.map { it.playlistId }.distinct().associateWith { pid -> runCatching { epg.nowPlaying(pid, now) }.getOrDefault(emptyMap()) }
                    onNow.value = candidates.mapNotNull { ch -> byPlaylist[ch.playlistId]?.get(ch.remoteId)?.let { OnNowItem(ch, it) } }
                    delay(60_000)
                }
            }
        }
    }

    val state: StateFlow<HomeUiState> = combine(playlistFlow, lists, layout, profiles.activeProfile, scheduler.isRefreshing) { pl, l, lay, prof, refreshing ->
        HomeUiState(false, prof, lay, pl, l.recent, l.favorites, emptyList(), l.reminders, l.categories, refreshing)
    }.combine(onNow) { s, n -> s.copy(onNow = n) }
        .combine(resume) { s, r -> s.copy(resume = r) }
        .combine(recs) { s, r -> s.copy(forYouNow = r.first, forYouMedia = r.second) }
        .combine(settings.settings) { s, a -> s.copy(posterDepth = a.posterDepth) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())
}
