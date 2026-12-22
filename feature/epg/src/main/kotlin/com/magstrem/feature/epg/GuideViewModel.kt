package com.magstrem.feature.epg

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ReminderRepository
import com.magstrem.core.data.recording.RecordingRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.ChannelCategory
import com.magstrem.core.model.EpgProgramme
import com.magstrem.core.model.LogicalChannel
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.Recording
import com.magstrem.core.model.RecordingState
import com.magstrem.core.model.Reminder
import com.magstrem.core.model.ScheduleResult
import com.magstrem.core.model.StreamQuality
import com.magstrem.core.player.LivePlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/** The guide's own programme search: what is typed and what matched. */
data class GuideSearchUi(val query: String = "", val searching: Boolean = false, val hits: List<com.magstrem.core.model.ProgrammeHit> = emptyList())

/** Parental locks as the guide shows them. */
data class GuideLocks(
    val channels: Set<String> = emptySet(),
    val groups: Set<String> = emptySet(),
    /** Opened with the PIN in this session. */
    val open: Boolean = false,
    /** The main profile has a PIN, so channels can be locked from here. */
    val canLock: Boolean = false,
    /** A locked group waiting for the PIN (its id; null = nothing asks). */
    val pinForGroup: Long? = null,
    val pinError: String? = null,
) {
    fun isLocked(c: com.magstrem.core.model.Channel) = !open && com.magstrem.core.data.ParentalLocks.isMarked(c, channels, groups)
    fun isMarked(c: com.magstrem.core.model.Channel) = com.magstrem.core.data.ParentalLocks.isMarked(c, channels, groups)
}

/** The group a group-options panel is for; [category] null = All channels. */
data class GroupTarget(val category: ChannelCategory?)

/** The key the All channels list keeps its order under in [com.magstrem.core.model.GuideFixes]. */
const val ALL_GROUP = "*all channels*"

internal const val NOT_DOWNLOADED = "Guide not downloaded yet"
internal const val DOWNLOADING = "Guide still downloading"

/** What is wrong with the guide sources shown; a first download still running says so rather than "not downloaded". */
internal fun guideProblem(sources: List<com.magstrem.core.model.EpgSource>, downloading: Boolean = false): String? = when {
    sources.isEmpty() -> "No guide address"
    sources.any { it.lastRefreshedAt != null || (it.programmes ?: 0) > 0 } -> null
    downloading -> DOWNLOADING
    sources.all { it.lastError != null } -> "Guide address failed"
    else -> NOT_DOWNLOADED
}

data class GuideUiState(
    val loading: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    val playlistId: Long? = null,
    val categories: List<ChannelCategory> = emptyList(),
    /** null = all channels. */
    val categoryId: Long? = null,
    val rows: List<LogicalChannel> = emptyList(),
    val programmes: Map<String, List<EpgProgramme>> = emptyMap(),
    val from: Long = 0,
    val to: Long = 0,
    val viewStart: Long = 0,
    val focusRow: Int = 0,
    val focusAnchor: Long = 0,
    /** The cursor was taken into the past on purpose ([GuideViewModel.browseArchive]); otherwise it never rests on a programme that has ended. */
    val archive: Boolean = false,
    val details: GuideSlot? = null,
    val reminders: List<Reminder> = emptyList(),
    val recordings: List<Recording> = emptyList(),
    val message: String? = null,
    val sportsOnly: Boolean = false,
    val hdOnly: Boolean = false,
    /** The Favourites group: All channels narrowed to the viewer's favourites. */
    val favouritesOnly: Boolean = false,
    /** Favourite channels in the playlist (counted while All channels is loaded). */
    val favouriteCount: Int = 0,
    /** Typed in "Find a group": the groups column shows only groups whose name contains it. */
    val groupQuery: String = "",
    /** Channel shown in the preview window (null while nothing is tuned). */
    val previewChannelId: Long? = null,
    /** How the viewer wants the guide to look. */
    val look: com.magstrem.core.model.GuideLook = com.magstrem.core.model.GuideLook(),
    /** Earliest time the guide reaches back to: [from] unless some channel has a catch-up archive. */
    val archiveFrom: Long = 0,
    /** Rows (remote ids) showing placeholder blocks because the guide has nothing for them. */
    val synthetic: Set<String> = emptySet(),
    /** Why the playlist's guide is missing, when it is (no address, failed, not downloaded yet); null when it is fine. */
    val guideProblem: String? = null,
    /** "Guide may be out of date  updated 18 h ago" when no source of this playlist has refreshed for a while. */
    val staleNote: String? = null,
    /** Digits typed on the remote to jump to a channel number ("12_"), shown until the jump. */
    val numberEntry: String? = null,
    /** The viewer's guide corrections: time offsets, group names, order and hidden groups. */
    val fixes: com.magstrem.core.model.GuideFixes = com.magstrem.core.model.GuideFixes(),
    /** Channels most recently watched first (ids), for the "recently watched first" order. */
    val recentIds: List<Long> = emptyList(),
    /** The options panel open for a group (held OK on it), or null. */
    val groupOptions: GroupTarget? = null,
    /** The "Record at a set time" panel: its channel and what is picked so far, or null. */
    val timed: TimedTarget? = null,
) {
    /** The group shown, by its playlist name; null for All channels. */
    val categoryName: String? get() = categories.firstOrNull { it.id == categoryId }?.name

    /** Groups to list: hidden ones left out. */
    val visibleCategories: List<ChannelCategory> get() = playlistId?.let { pid -> categories.filterNot { fixes.group(pid, it.name).hidden } } ?: categories

    /** The groups the column lists: the visible ones, narrowed by "Find a group" (by the name shown or the playlist's). */
    val listedCategories: List<ChannelCategory> get() = groupQuery.trim().takeIf { it.isNotEmpty() }
        ?.let { q -> visibleCategories.filter { displayGroupName(it).contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true) } }
        ?: visibleCategories

    /** Groups the viewer hid in this playlist. */
    val hiddenCategories: List<ChannelCategory> get() = playlistId?.let { pid -> categories.filter { fixes.group(pid, it.name).hidden } }.orEmpty()

    /** A group's name as the viewer renamed it (or as the playlist names it). */
    fun displayGroupName(c: ChannelCategory): String = playlistId?.let { fixes.group(it, c.name).name } ?: c.name

    /** The order the group shown is listed in: its own, else the guide's default. */
    val activeSort: com.magstrem.core.model.ChannelSort
        get() = playlistId?.let { pid -> fixes.group(pid, categoryName ?: ALL_GROUP).sort } ?: look.channelSort

    /** The local fallback is on screen: some loaded rows show placeholders instead of listings. */
    val fallbackActive: Boolean get() = synthetic.isNotEmpty()

    /**
     * The warning above the grid: only when the guide itself is the problem (no address, the address failing, nothing
     * downloaded). Channels the provider simply has no listings for show their name blocks without it; the header says
     * so for the channel under the cursor.
     */
    val placeholderWarning: Boolean
        get() = fallbackActive && guideProblem != null && !(guideProblem == NOT_DOWNLOADED && realListings)

    /** Some loaded rows show real listings (from the downloaded guide or, for Xtream, the provider's now-and-next). */
    val realListings: Boolean get() = programmes.any { (id, list) -> id !in synthetic && list.isNotEmpty() }

    /**
     * Where a row starts: channels with catch-up reach back as far as their archive goes (Left walks into
     * the past); the others start at [from], so Left at their first programme still reaches the groups.
     */
    fun rowFrom(lc: LogicalChannel): Long {
        val days = lc.primary.catchupDays ?: 0
        if (days <= 0 || archiveFrom >= from) return from
        return maxOf(archiveFrom, GuideLayout.floorToHalfHour(System.currentTimeMillis() - days * 86_400_000L))
    }

    /**
     * The catch-up item for [programme] on [lc] (encoded media key), when an archive covers it: the channel's own,
     * else that of another of its versions (HD, FHD, backup …), which providers sometimes record instead.
     */
    fun catchupKey(lc: LogicalChannel, programme: EpgProgramme): String? {
        val now = System.currentTimeMillis()
        val ch = (listOf(lc.primary) + lc.variants).firstOrNull { com.magstrem.core.playback.Catchup.available(it.catchupDays, programme.startMillis, now) } ?: return null
        return com.magstrem.core.model.MediaKey.catchup(ch.playlistId, ch.remoteId, programme.startMillis, programme.stopMillis).encode()
    }

    /** Why [programme] on [lc] cannot be played from an archive, in words for the viewer; null when it can. */
    fun archiveProblem(lc: LogicalChannel, programme: EpgProgramme): String? {
        val now = System.currentTimeMillis()
        val checks = (listOf(lc.primary) + lc.variants).map { com.magstrem.core.playback.Catchup.check(it.catchupDays, programme.startMillis, now) }
        if (checks.any { it == com.magstrem.core.playback.ArchiveCheck.Ok }) return null
        // The most telling reason: an archive that is too short says more than none at all.
        return (checks.filterIsInstance<com.magstrem.core.playback.ArchiveCheck.Expired>().maxByOrNull { it.days } ?: checks.first()).message
    }

    /** Milliseconds of programmes across the grid. */
    val span: Long get() = look.spanMillis
}

@HiltViewModel
class GuideViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val reminders: ReminderRepository,
    private val recorder: RecordingRepository,
    private val settings: SettingsRepository,
    private val handoff: com.magstrem.core.player.PlayerHandoff,
    liveScoreboard: com.magstrem.core.data.sports.LiveScoreboard,
    private val sportsRepo: com.magstrem.core.data.sports.SportsRepository,
    private val scheduler: com.magstrem.core.data.work.RefreshScheduler,
    private val parental: com.magstrem.core.data.ParentalLocks,
    private val playerFactory: com.magstrem.core.player.LivePlayerFactory,
) : ViewModel() {
    private val _locks = MutableStateFlow(GuideLocks())
    val locks: StateFlow<GuideLocks> = _locks.asStateFlow()

    /** Locks or unlocks a single channel (needs the main profile's PIN to exist). */
    fun toggleChannelLock(row: LogicalChannel) = viewModelScope.launch {
        val locked = _locks.value.isMarked(row.primary)
        parental.setChannelLocked(row.primary, !locked)
        _state.update { it.copy(details = null, message = if (locked) "${row.primary.name} unlocked" else "${row.primary.name} locked: it needs the main profile's PIN to play") }
    }

    fun submitGroupPin(pin: String) = viewModelScope.launch {
        val id = _locks.value.pinForGroup ?: return@launch
        val result = parental.unlock(pin)
        if (result == com.magstrem.core.data.ProfileRepository.PinResult.Ok) { _locks.update { it.copy(pinForGroup = null, pinError = null) }; selectCategory(id) }
        else _locks.update { it.copy(pinError = result.error) }
    }

    fun cancelGroupPin() = _locks.update { it.copy(pinForGroup = null, pinError = null) }

    /** Today's games still to start, soonest first, for the header of a sports group (loaded when one is shown). */
    private val _upcomingGames = MutableStateFlow<List<com.magstrem.core.model.Fixture>>(emptyList())
    val upcomingGames: StateFlow<List<com.magstrem.core.model.Fixture>> = _upcomingGames.asStateFlow()
    private var upcomingLoadedAt = 0L

    fun loadUpcomingGames() {
        val now = System.currentTimeMillis()
        if (now - upcomingLoadedAt < 5 * 60_000L) return
        upcomingLoadedAt = now
        viewModelScope.launch {
            _upcomingGames.value = runCatching {
                if (!sportsRepo.isConfigured()) emptyList()
                else sportsRepo.fixtures(java.time.LocalDate.now()).filter { it.status == com.magstrem.core.model.MatchStatus.SCHEDULED && it.startMillis > now }.sortedBy { it.startMillis }.take(4)
            }.getOrDefault(emptyList())
        }
    }

    /** Live games by the channel showing each, for score pills on the programmes airing now. */
    val liveBoard: StateFlow<com.magstrem.core.data.sports.LiveBoard> = liveScoreboard.board

    private val _state = MutableStateFlow(GuideUiState())
    val state: StateFlow<GuideUiState> = _state.asStateFlow()

    private val selection = MutableStateFlow<Pair<Long?, Long?>>(
        savedState.get<Long>("playlistId")?.takeIf { it >= 0 } to savedState.get<Long>("categoryId")?.takeIf { it >= 0 },
    )
    private val loadMutex = Mutex()
    /** Whether the guide already chose between Favourites and All channels on opening. */
    private var favouritesDecided = savedState.get<Long>("categoryId")?.takeIf { it >= 0 } != null
    private val loaded = HashSet<String>()
    private var allRows: List<LogicalChannel> = emptyList()

    // Preview window: one player, tuned to the focused channel after the focus rests briefly, so scrolling
    // through the guide does not open a stream per row. Stopped before full-screen playback and whenever
    // the guide leaves the screen, so accounts limited to one stream never need two.
    private val _preview = MutableStateFlow<LivePlayerController?>(null)
    val preview: StateFlow<LivePlayerController?> = _preview.asStateFlow()

    /**
     * The player just handed to full screen (owned by the player now, never released here). Its picture stays in the
     * guide window until the guide leaves the screen, so the full-screen view takes the decoder over directly from
     * this one: no moment without a surface, which would make the decoder wait for the stream's next key frame.
     */
    private val _handedOff = MutableStateFlow<LivePlayerController?>(null)
    val handedOff: StateFlow<LivePlayerController?> = _handedOff.asStateFlow()

    init {
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            val days = settings.current().epgDaysAhead
            val from = GuideLayout.floorToHalfHour(now) - GuideLayout.HALF_HOUR
            val archiveDays = runCatching { channels.maxCatchupDays() }.getOrDefault(0)
            val archiveFrom = if (archiveDays > 0) GuideLayout.floorToHalfHour(now - archiveDays * 86_400_000L) else from
            _state.update { it.copy(from = from, archiveFrom = archiveFrom, to = now + days * 86_400_000L, viewStart = from, focusAnchor = now) }
            ensureLoaded() // rows may have arrived before the window was known
        }
        viewModelScope.launch {
            playlists.observe().collect { list ->
                _state.update { it.copy(playlists = list) }
                val (pid, _) = selection.value
                if (pid == null || list.none { it.id == pid }) selection.value = list.firstOrNull()?.id to null
            }
        }
        viewModelScope.launch {
            // Only the playlist decides the category list: changing category keeps the same query running.
            selection.map { it.first }.distinctUntilChanged().flatMapLatest { pid -> if (pid == null) flowOf(emptyList()) else channels.observeCategories(pid) }
                .collect { cats -> _state.update { it.copy(categories = cats) } }
        }
        viewModelScope.launch {
            val grouped = settings.current().groupVariants
            val hideOffline = settings.current().hideDeadChannels
            selection.flatMapLatest { (pid, cat) -> if (pid == null) flowOf(null) else channels.observeLogical(pid, cat, grouped, hideOffline) }
                .collectLatest { rows ->
                    // Favourite/health changes re-emit the same rows: keep loaded programmes unless the playlist changed.
                    val playlistChanged = _state.value.playlistId != selection.value.first
                    if (playlistChanged) loadMutex.withLock { loaded.clear() }
                    allRows = rows.orEmpty()
                    if (selection.value.second == null) _state.update { it.copy(favouriteCount = allRows.count(::isFavourite)) }
                    // The guide opens on Favourites (when the viewer has some and wants that), unless it was opened on
                    // a group, or the picture coming back from full screen is a channel outside the favourites.
                    if (!favouritesDecided && rows != null) {
                        favouritesDecided = true
                        val back = returnFocusId ?: _state.value.previewChannelId
                        val favs = allRows.filter(::isFavourite)
                        if (selection.value.second == null && favs.isNotEmpty() && settings.current().guideLook.openOnFavourites &&
                            (back == null || favs.any { lc -> lc.primary.id == back || lc.variants.any { it.id == back } })
                        ) _state.update { it.copy(favouritesOnly = true) }
                    }
                    _state.update {
                        it.copy(
                            loading = false, rows = filtered(allRows, it), playlistId = selection.value.first, categoryId = selection.value.second,
                            programmes = if (playlistChanged) emptyMap() else it.programmes,
                            synthetic = if (playlistChanged) emptySet() else it.synthetic,
                            focusRow = it.focusRow.coerceIn(0, maxOf(0, (rows?.size ?: 1) - 1)),
                        )
                    }
                    ensureLoaded()
                    focusPreviewedChannel()
                    // A search result in another group: the group was opened for it, now go to its row.
                    pendingJump?.let { hit ->
                        pendingJump = null
                        if (!jumpTo(hit)) _state.update { it.copy(message = "${hit.channelName} is not in this playlist's list") }
                    }
                }
        }
        // A guide refresh that finishes while the guide is open (or since it was last loaded) brings new
        // programmes: forget what was loaded so the rows on screen are read again.
        viewModelScope.launch {
            epg.observeSources().map { list -> list.map { it.id to it.lastRefreshedAt } }.distinctUntilChanged().drop(1).collect {
                loadMutex.withLock { loaded.clear() }
                ensureLoaded()
            }
        }
        // What is wrong with this playlist's guide, for the fallback badge: drawn from the stored source state.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                selection.map { it.first }.distinctUntilChanged(),
                epg.observeSourcesWithStats(),
                scheduler.epgStatus.map { it != null }.distinctUntilChanged(),
            ) { pid, sources, downloading ->
                val mine = sources.filter { it.enabled && (it.playlistId == pid || it.playlistId == null) }
                guideProblem(mine, downloading) to staleNote(mine, System.currentTimeMillis())
            }.distinctUntilChanged().collect { (p, stale) -> _state.update { it.copy(guideProblem = p, staleNote = stale) } }
        }
        viewModelScope.launch {
            settings.settings.map { it.guideLook }.distinctUntilChanged().collect { l ->
                _state.update { st -> st.copy(look = l).let { n -> if (st.look.channelSort != l.channelSort) n.copy(rows = filtered(allRows, n)) else n } }
            }
        }
        // The viewer's corrections: a new order re-sorts the list; a new time offset reloads the programmes shown.
        viewModelScope.launch {
            settings.settings.map { it.guideFixes }.distinctUntilChanged().collect { f ->
                val old = _state.value.fixes
                val timesChanged = old.playlistOffsets != f.playlistOffsets || old.channelOffsets != f.channelOffsets
                _state.update { st -> st.copy(fixes = f).let { n -> n.copy(rows = filtered(allRows, n)) } }
                if (timesChanged) {
                    loadMutex.withLock { loaded.clear() }
                    _state.update { it.copy(programmes = emptyMap(), synthetic = emptySet()) }
                    ensureLoaded()
                }
            }
        }
        viewModelScope.launch {
            channels.observeRecentChannels().map { list -> list.map { it.id } }.distinctUntilChanged().collect { ids ->
                _state.update { st -> st.copy(recentIds = ids).let { n -> if (n.activeSort == com.magstrem.core.model.ChannelSort.RECENT) n.copy(rows = filtered(allRows, n)) else n } }
            }
        }
        viewModelScope.launch { reminders.observeUpcoming().collect { r -> _state.update { it.copy(reminders = r) } } }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(parental.lockedChannels, parental.lockedGroups, parental.unlocked) { c, g, open -> Triple(c, g, open) }.collect { (c, g, open) ->
                val can = runCatching { parental.canLock() }.getOrDefault(false)
                _locks.update { it.copy(channels = c, groups = g, open = open, canLock = can) }
            }
        }
        viewModelScope.launch {
            recorder.observe().collect { r -> _state.update { it.copy(recordings = r.filter { x -> x.state == RecordingState.SCHEDULED || x.state == RecordingState.RECORDING }) } }
        }
    }

    fun cyclePlaylist() {
        val list = _state.value.playlists
        if (list.size < 2) return
        val i = list.indexOfFirst { it.id == selection.value.first }
        selection.value = list[(i + 1) % list.size].id to null
    }

    fun selectPlaylist(id: Long) { if (selection.value.first != id) selection.value = id to null; _state.update { it.copy(focusRow = 0) } }
    fun selectCategory(id: Long?) {
        // A locked group is not opened without the PIN.
        val pid = selection.value.first
        val name = id?.let { cid -> _state.value.categories.firstOrNull { it.id == cid }?.name }
        val l = _locks.value
        if (pid != null && name != null && !l.open && com.magstrem.core.data.ParentalLocks.groupKey(pid, name) in l.groups) {
            _locks.update { it.copy(pinForGroup = id, pinError = null) }
            return
        }
        selection.value = selection.value.first to id; _state.update { it.copy(focusRow = 0) }
        if (_state.value.favouritesOnly) refilter { it.copy(favouritesOnly = false) }
    }

    fun cycleCategory() {
        val cats = _state.value.categories
        if (cats.isEmpty()) return
        val i = cats.indexOfFirst { it.id == selection.value.second }
        selection.value = selection.value.first to if (i + 1 >= cats.size) null else cats[i + 1].id
    }

    private fun isFavourite(lc: LogicalChannel) = lc.primary.isFavorite || lc.variants.any { it.isFavorite }

    /** The Favourites group: every favourite channel of the playlist. */
    fun selectFavourites() {
        categoryJob?.cancel()
        pendingCategory = null
        if (selection.value.second != null) selection.value = selection.value.first to null
        refilter { it.copy(favouritesOnly = true) }
    }

    /** "Find a group": only groups whose name contains [query] are listed; empty shows them all. */
    fun setGroupQuery(query: String) = _state.update { it.copy(groupQuery = query) }

    fun toggleSportsOnly() = refilter { it.copy(sportsOnly = !it.sportsOnly) }
    fun toggleHdOnly() = refilter { it.copy(hdOnly = !it.hdOnly) }

    private fun refilter(change: (GuideUiState) -> GuideUiState) {
        _state.update { st -> change(st).let { n -> n.copy(rows = filtered(allRows, n), focusRow = 0) } }
        ensureLoaded()
    }

    private fun filtered(rows: List<LogicalChannel>, s: GuideUiState): List<LogicalChannel> = rows.filter { lc ->
        (!s.favouritesOnly || isFavourite(lc)) &&
        (!s.sportsOnly || lc.primary.categoryName?.contains("sport", ignoreCase = true) == true || lc.primary.name.contains("sport", ignoreCase = true)) &&
            (!s.hdOnly || lc.variants.any { it.quality.rank >= StreamQuality.HD.rank })
    }.let { com.magstrem.core.model.ChannelSorting.sort(it, s.activeSort, s.recentIds, s.look::displayName) }

    // ---- Group options (OK held on a group) and guide time corrections ----

    fun openGroupOptions(category: ChannelCategory?) = _state.update { it.copy(groupOptions = GroupTarget(category)) }
    fun closeGroupOptions() = _state.update { it.copy(groupOptions = null) }

    private fun fixes(change: (com.magstrem.core.model.GuideFixes) -> com.magstrem.core.model.GuideFixes) = viewModelScope.launch { settings.updateGuideFixes(change) }

    /** Blank restores the playlist's own name. */
    fun renameGroup(c: ChannelCategory, name: String) = fixes { it.withGroup(c.playlistId, c.name) { g -> g.copy(name = name) } }

    /** Default (the guide's order) → each order in turn → default. */
    fun cycleGroupSort(c: ChannelCategory?) {
        val pid = _state.value.playlistId ?: return
        val key = c?.name ?: ALL_GROUP
        fixes {
            val current = it.group(pid, key).sort
            val next = when (current) {
                null -> com.magstrem.core.model.ChannelSort.entries.first()
                com.magstrem.core.model.ChannelSort.entries.last() -> null
                else -> com.magstrem.core.model.ChannelSort.entries[current.ordinal + 1]
            }
            it.withGroup(pid, key) { g -> g.copy(sort = next) }
        }
    }

    fun setGroupHidden(c: ChannelCategory, hidden: Boolean) {
        fixes { it.withGroup(c.playlistId, c.name) { g -> g.copy(hidden = hidden) } }
        // Hiding the group being shown goes back to all channels.
        if (hidden && _state.value.categoryId == c.id) chooseCategory(null)
        if (hidden) closeGroupOptions()
    }

    /** Moves the whole playlist's guide by [deltaMinutes] (half-hour steps, ±12 h). */
    fun shiftPlaylistGuide(deltaMinutes: Int) {
        val pid = _state.value.playlistId ?: return
        fixes { it.withPlaylistOffset(pid, (it.playlistOffsets[pid] ?: 0) + deltaMinutes) }
    }

    /** Moves one channel's guide by [deltaMinutes], starting from what it shows now (its playlist's offset). */
    fun shiftChannelGuide(row: LogicalChannel, deltaMinutes: Int) {
        val c = row.primary
        fixes { it.withChannelOffset(c.playlistId, c.remoteId, it.offsetMinutes(c.playlistId, c.remoteId) + deltaMinutes) }
    }

    /** The channel follows its playlist's guide time again. */
    fun resetChannelGuide(row: LogicalChannel) = fixes { it.withChannelOffset(row.primary.playlistId, row.primary.remoteId, null) }

    /**
     * The guide does not play whatever the cursor rests on (browsing stays silent and costs no connection). Its
     * preview window shows what was playing full screen when the viewer pressed Back: that player is handed
     * over still running, so the picture never stops or reconnects.
     */
    fun startPreview() {
        _handedOff.value = null
        widenedForPreview = false
        // Only on the way back from full screen: a guide opened fresh starts where it always does.
        val last = handoff.takeLastChannel().takeIf { shownBefore }
        shownBefore = true
        val c = handoff.takeAny()
        if (c == null) {
            // Nothing handed back (timeshift, an error): the cursor still goes to the channel last watched full screen.
            returnFocusId = last
            focusPreviewedChannel()
            return
        }
        _preview.value?.release()
        _preview.value = c
        returnFocusId = c.request?.channelId ?: last
        _state.update { it.copy(previewChannelId = c.request?.channelId) }
        focusPreviewedChannel()
    }

    /** The channel to put the cursor on when the guide comes back from full screen (once), or null. */
    private var returnFocusId: Long? = null
    /** This guide was on screen before (it is coming back, not opening). */
    private var shownBefore = false

    /** Puts the cursor on the channel in the preview window, once, when it arrives from full screen. */
    private var focusOnPreview = true
    /** The group or filter was already widened once for the channel coming back, so a miss after that gives up. */
    private var widenedForPreview = false
    private fun focusPreviewedChannel() {
        val id = returnFocusId ?: return
        if (!focusOnPreview) return
        val s = _state.value
        if (s.loading) return
        val i = s.rows.indexOfFirst { lc -> lc.primary.id == id || lc.variants.any { it.id == id } }
        if (i < 0) {
            // Changed channel in the player (its channel list, numbers, up/down) to one outside the group or filter
            // shown here: open All channels so the cursor lands on what is actually playing, not where it was.
            val inGroup = selection.value.second != null
            if (!widenedForPreview && (inGroup || s.sportsOnly || s.hdOnly || s.favouritesOnly)) {
                widenedForPreview = true
                categoryJob?.cancel()
                pendingCategory = null
                _state.update { it.copy(sportsOnly = false, hdOnly = false, favouritesOnly = false) }
                if (inGroup) selectCategory(null) else { _state.update { it.copy(rows = filtered(allRows, it)) }; focusPreviewedChannel() }
                return
            }
            focusOnPreview = false
            returnFocusId = null
            return
        }
        focusOnPreview = false
        returnFocusId = null
        val anchor = System.currentTimeMillis().coerceIn(s.from, maxOf(s.from, s.to - 1))
        _state.update { it.copy(focusRow = i, focusAnchor = anchor, viewStart = GuideLayout.floorToHalfHour(anchor).coerceIn(it.from, maxOf(it.from, it.to - it.span))) }
        ensureLoaded()
    }

    private var categoryJob: Job? = null

    /** The cursor rests on a group in the list: show its channels after a short pause (scrolling past does not reload). */
    fun previewCategory(id: Long?) {
        categoryJob?.cancel()
        pendingCategory = null
        // Resting on All channels (same selection as Favourites) widens the list back to every channel.
        if (selection.value.second == id && !(id == null && _state.value.favouritesOnly)) return
        pendingCategory = id to Unit
        categoryJob = viewModelScope.launch {
            delay(CATEGORY_DELAY_MS)
            pendingCategory = null
            selectCategory(id)
        }
    }

    /** The group the cursor rests on, still waiting for [CATEGORY_DELAY_MS] (a pair so "All channels", null, is a value). */
    private var pendingCategory: Pair<Long?, Unit>? = null

    /**
     * The viewer leaves the group list (Right) before the pause is over: show that group now, so the grid they
     * walk into does not change under them a moment later.
     */
    /** OK on a group: show it now and drop any pending one, so nothing changes again a moment later. */
    fun chooseCategory(id: Long?) {
        categoryJob?.cancel()
        pendingCategory = null
        selectCategory(id)
    }

    fun commitCategoryPreview() {
        val pending = pendingCategory ?: return
        categoryJob?.cancel()
        pendingCategory = null
        selectCategory(pending.first)
    }

    /** Stops the preview stream (call before opening the full-screen player). */
    fun stopPreview() {
        _handedOff.value = null
        previewJob?.cancel()
        _preview.value?.release()
        _preview.value = null
        _state.update { it.copy(previewChannelId = null) }
        focusOnPreview = true
    }

    /**
     * Before opening [channelId] full screen: the preview, when it is showing that channel, is handed to the
     * player and keeps running; otherwise it stops so the two never compete for the provider's connection.
     */
    fun handOffPreview(channelId: Long) {
        // A channel still being looked up for the window must not open there any more: it would be a second player behind
        // full screen, taking the provider's connection and the sound (full screen then stands still, silent).
        previewJob?.cancel()
        val p = _preview.value
        // The player may still be on the channel before: the window's channel changes as soon as OK is pressed.
        if (p != null && _state.value.previewChannelId == channelId && p.request?.channelId == channelId) {
            _handedOff.value = p
            _preview.value = null
            _state.update { it.copy(previewChannelId = null) }
            handoff.park(p)
        } else stopPreview()
    }

    /**
     * OK on [row] airing now, with "play in the guide window first" on: the channel starts in the guide's window
     * (the viewer stays in the guide). False when it is already the one playing or opening there (the caller then goes
     * full screen, also on a quick double OK) or it cannot be previewed (a locked channel: full screen asks the PIN).
     */
    fun previewInWindow(row: LogicalChannel): Boolean {
        val id = row.primary.id
        if (_state.value.previewChannelId == id) return false
        if (_locks.value.isLocked(row.primary)) return false
        _state.update { it.copy(previewChannelId = id) }
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            val request = runCatching { channels.playbackRequest(id) }.getOrNull()
            if (request == null) {
                if (_state.value.previewChannelId == id) _state.update { it.copy(previewChannelId = null, message = "${row.primary.name} can't be played right now") }
                return@launch
            }
            val player = _preview.value ?: playerFactory.createPreview(settings.current().bufferProfile).also { _preview.value = it }
            player.play(request)
        }
        return true
    }

    private var previewJob: Job? = null

    /** The cursor is on another time than now (later, or back in the archive): Back first returns it to now. */
    fun awayFromNow(now: Long = System.currentTimeMillis()): Boolean {
        val s = _state.value
        if (s.archive) return true
        val slot = focusedSlot() ?: return false
        return slot.start > now
    }

    private var numberJob: Job? = null

    /** A number key in the grid: after a short pause (more digits may follow) the cursor goes to that channel number. */
    fun typeDigit(d: Int) {
        val typed = ((_state.value.numberEntry ?: "") + d).takeLast(5)
        _state.update { it.copy(numberEntry = typed) }
        numberJob?.cancel()
        numberJob = viewModelScope.launch {
            delay(NUMBER_ENTRY_MS)
            val n = typed.toIntOrNull()
            val i = _state.value.rows.indexOfFirst { lc -> lc.primary.number == n }
            _state.update {
                if (i >= 0) it.copy(numberEntry = null, focusRow = i, archive = false, focusAnchor = System.currentTimeMillis(), viewStart = GuideLayout.floorToHalfHour(System.currentTimeMillis()).coerceAtLeast(it.from))
                else it.copy(numberEntry = null, message = "No channel $typed in this list")
            }
            if (i >= 0) ensureLoaded()
        }
    }

    override fun onCleared() { stopPreview() }

    /** Loads programmes for rows around the focus (lazy: a 20k-channel playlist is never loaded at once). */
    /**
     * Loads programmes for the rows around the cursor in two steps. The downloaded guide is a database read and
     * shows at once. Channels it has nothing for are then asked of the Xtream panel (network, one batch at a
     * time, only rows still near the cursor), and fill in as they arrive. A channel the panel could not answer
     * for shows as empty and is asked again after [PANEL_RETRY_MS] when the cursor comes back to it.
     */
    private fun ensureLoaded() {
        val s = _state.value
        val pid = s.playlistId ?: return
        if (s.to == 0L) return
        val range = (s.focusRow - 15).coerceAtLeast(0)..(s.focusRow + 30).coerceAtMost(s.rows.lastIndex)
        val from = minOf(s.archiveFrom, s.from)
        viewModelScope.launch {
            val ids = loadMutex.withLock {
                s.rows.slice(range).map { it.primary.remoteId }.filter { loaded.add(it) }
            }
            if (ids.isEmpty()) return@launch
            val stored = runCatching { epg.storedGuide(pid, ids, from, s.to) }.getOrElse { e ->
                loadMutex.withLock { loaded.removeAll(ids.toSet()) }
                _state.update { it.copy(message = "Could not load the guide: ${e.message}") }
                return@launch
            }
            val missing = ids.filter { stored[it].isNullOrEmpty() }
            // Rows with downloaded programmes appear now. The others get placeholder blocks at once (the guide is never
            // blank), which real listings from the provider's panel replace if it has any.
            val placeholders = synthesize(missing, from, s.to)
            _state.update { st ->
                if (st.playlistId != pid) st
                else st.copy(
                    programmes = st.programmes + ids.filter { it !in missing }.associateWith { stored[it].orEmpty() } + placeholders,
                    synthetic = st.synthetic - ids.toSet() + placeholders.keys,
                )
            }
            if (missing.isNotEmpty()) fillFromPanel(pid, missing, from, s.to)
        }
    }

    private val panelMutex = Mutex()

    private suspend fun fillFromPanel(pid: Long, ids: List<String>, from: Long, to: Long) = panelMutex.withLock {
        // Batches wait their turn. By then the cursor may have moved on: skip rows far from it (they load again
        // when the cursor returns) so a fast scroll never builds a long queue of requests to the provider.
        val near = _state.value.let { st ->
            if (st.playlistId != pid) emptySet()
            else st.rows.slice((st.focusRow - 15).coerceAtLeast(0)..(st.focusRow + 30).coerceAtMost(st.rows.lastIndex)).mapTo(HashSet()) { it.primary.remoteId }
        }
        val (now, later) = ids.partition { it in near }
        if (later.isNotEmpty()) loadMutex.withLock { loaded.removeAll(later.toSet()) }
        if (now.isEmpty()) return@withLock
        val filled = runCatching { epg.panelGuide(pid, now, from, to) }.getOrDefault(emptyMap())
        val unanswered = now.filter { filled[it].isNullOrEmpty() }
        // Real listings replace the placeholders; rows the panel had nothing for keep theirs.
        if (filled.isNotEmpty()) _state.update { st ->
            if (st.playlistId != pid) st
            else st.copy(programmes = st.programmes + filled.filterValues { it.isNotEmpty() }, synthetic = st.synthetic - filled.filterValues { it.isNotEmpty() }.keys)
        }
        if (unanswered.isNotEmpty()) viewModelScope.launch {
            delay(PANEL_RETRY_MS)
            loadMutex.withLock { loaded.removeAll(unanswered.toSet()) }
        }
    }

    /** Stale when even the freshest source is older than [com.magstrem.core.model.EPG_STALE_AFTER_MS]. */
    internal fun staleNote(sources: List<com.magstrem.core.model.EpgSource>, now: Long): String? {
        val newest = sources.mapNotNull { it.lastRefreshedAt }.maxOrNull() ?: return null
        return if (now - newest > com.magstrem.core.model.EPG_STALE_AFTER_MS) "Guide may be out of date: updated " + com.magstrem.core.model.Freshness.ago(now - newest) else null
    }


    /** Placeholder blocks for rows the guide has nothing for, named after each channel (see SyntheticEpgGenerator). */
    private fun synthesize(ids: List<String>, from: Long, to: Long): Map<String, List<EpgProgramme>> {
        if (ids.isEmpty()) return emptyMap()
        val byId = allRows.associateBy { it.primary.remoteId }
        return ids.associateWith { id ->
            val ch = byId[id]?.primary
            com.magstrem.core.data.SyntheticEpgGenerator.blocks(id, ch?.name ?: id, ch?.categoryName, from, to)
        }
    }

    // ---------- Guide source, from inside the guide ----------

    private val _sourcePanel = MutableStateFlow<GuideSourceUi?>(null)
    /** The guide-source panel (null while closed). */
    val sourcePanel: StateFlow<GuideSourceUi?> = _sourcePanel.asStateFlow()
    /** What the guide refresh is doing now, for the panel ("Reading … 40,000 programmes"), or null. */
    val refreshStatus: StateFlow<String?> = scheduler.epgStatus
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)
    private var sourceJob: Job? = null

    fun openSourcePanel() {
        val pid = _state.value.playlistId
        _sourcePanel.value = GuideSourceUi(playlistName = _state.value.playlists.firstOrNull { it.id == pid }?.name.orEmpty())
        sourceJob?.cancel()
        sourceJob = viewModelScope.launch {
            // This playlist's own guides first, then the guides added for every playlist.
            epg.observeSourcesWithStats().collect { list ->
                val mine = list.filter { it.playlistId == pid } + list.filter { it.playlistId == null }
                _sourcePanel.update { it?.copy(sources = mine) }
            }
        }
    }

    fun closeSourcePanel() { sourceJob?.cancel(); _sourcePanel.value = null }

    fun testSource(id: Long) = viewModelScope.launch {
        _sourcePanel.update { it?.copy(results = it.results + (id to "Testing…")) }
        val r = epg.testSource(id)
        _sourcePanel.update { it?.copy(results = it.results + (id to r.message)) }
    }

    fun toggleSource(id: Long, enabled: Boolean) = viewModelScope.launch { epg.setSourceEnabled(id, enabled) }

    fun setUrlDraft(v: String) = _sourcePanel.update { it?.copy(urlDraft = v, urlResult = null) }

    /** Tests the address typed in; when it works, makes it this playlist's guide and updates the guide now. */
    fun useDraftUrl() {
        val pid = _state.value.playlistId ?: return
        val url = _sourcePanel.value?.urlDraft?.trim().orEmpty()
        if (url.isEmpty()) return
        viewModelScope.launch {
            _sourcePanel.update { it?.copy(urlResult = "Testing…", busy = true) }
            val r = epg.testGuideUrl(url)
            if (!r.ok) { _sourcePanel.update { it?.copy(urlResult = r.message, busy = false) }; return@launch }
            epg.useGuideUrl(pid, url)
            scheduler.refreshEpgNow()
            _sourcePanel.update { it?.copy(urlResult = "${r.message}. Saved; the guide is updating.", urlDraft = "", busy = false) }
        }
    }

    fun refreshGuideNow() {
        scheduler.refreshEpgNow()
        _sourcePanel.update { it?.copy(urlResult = null) }
    }

    // ---------- Programme search inside the guide ----------

    private val _search = MutableStateFlow<GuideSearchUi?>(null)
    /** Non-null while the search panel is open. */
    val search: StateFlow<GuideSearchUi?> = _search.asStateFlow()
    private var searchJob: Job? = null
    private var pendingJump: com.magstrem.core.model.ProgrammeHit? = null

    fun openSearch() { _search.value = GuideSearchUi() }
    fun closeSearch() { searchJob?.cancel(); _search.value = null }

    /** Upcoming programmes whose title matches, a moment after typing stops. */
    fun setSearchQuery(query: String) {
        val wanted = query.trim().length >= 2
        _search.update { it?.copy(query = query, searching = wanted, hits = if (wanted) it.hits else emptyList()) }
        searchJob?.cancel()
        if (!wanted) return
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SEARCH_DEBOUNCE_MS)
            val hits = runCatching { epg.searchProgrammes(query, 40) }.getOrDefault(emptyList())
            _search.update { it?.copy(searching = false, hits = hits) }
        }
    }

    /**
     * Puts the cursor on [hit] in the grid: its channel's row, at the programme's time. A channel outside the
     * group or filter being shown opens "All channels" first.
     */
    fun goToProgramme(hit: com.magstrem.core.model.ProgrammeHit) {
        closeSearch()
        // A group the cursor was resting on must not load a moment later and move the grid again.
        categoryJob?.cancel()
        pendingCategory = null
        if (jumpTo(hit)) return
        val s = _state.value
        val inGroup = selection.value.second != null
        if (inGroup || s.sportsOnly || s.hdOnly || s.favouritesOnly) {
            pendingJump = hit
            _state.update { it.copy(sportsOnly = false, hdOnly = false, favouritesOnly = false) }
            if (inGroup) selectCategory(null)
            else {
                _state.update { it.copy(rows = filtered(allRows, it)) }
                pendingJump = null
                if (!jumpTo(hit)) _state.update { it.copy(message = "${hit.channelName} is not in this playlist's list") }
            }
        } else _state.update { it.copy(message = "${hit.channelName} is not in this playlist's list") }
    }

    private fun jumpTo(hit: com.magstrem.core.model.ProgrammeHit): Boolean {
        val s = _state.value
        val row = s.rows.indexOfFirst { lc -> lc.primary.id == hit.channelId || lc.variants.any { it.id == hit.channelId } }
        if (row < 0) return false
        val anchor = maxOf(hit.programme.startMillis, System.currentTimeMillis()).coerceIn(s.from, maxOf(s.from, s.to - 1))
        _state.update { it.copy(focusRow = row, focusAnchor = anchor, viewStart = GuideLayout.floorToHalfHour(anchor).coerceIn(it.from, maxOf(it.from, it.to - it.span))) }
        ensureLoaded()
        return true
    }

    fun slotsFor(row: Int): List<GuideSlot> {
        val s = _state.value
        val lc = s.rows.getOrNull(row) ?: return emptyList()
        return GuideLayout.slots(s.programmes[lc.primary.remoteId].orEmpty(), s.rowFrom(lc), s.to)
    }

    fun focusedSlot(): GuideSlot? {
        val slots = slotsFor(_state.value.focusRow)
        return slots.getOrNull(GuideLayout.indexAt(slots, _state.value.focusAnchor))
    }

    /** Returns false at the top edge so focus can leave the grid (to the header). */
    fun moveVertical(delta: Int): Boolean {
        val s = _state.value
        val target = s.focusRow + delta
        if (target !in s.rows.indices) return false
        // Keep the column the user sees: anchor at the visible start of the current programme; outside the archive,
        // never earlier than now (the row below may have a programme that ended inside the visible window).
        val visible = maxOf(focusedSlot()?.start ?: s.focusAnchor, s.viewStart)
        val anchor = if (s.archive) visible else maxOf(visible, System.currentTimeMillis())
        _state.update { it.copy(focusRow = target, focusAnchor = anchor) }
        ensureLoaded()
        return true
    }

    /**
     * Channel Up/Down: a page of [rows] channels, stopping at the first or last channel rather than doing nothing
     * when fewer than a page are left.
     */
    fun page(rows: Int) {
        val s = _state.value
        val target = GuidePaging.target(s.focusRow, rows, s.rows.size)
        if (target != s.focusRow) moveVertical(target - s.focusRow)
    }

    /** Returns false at the left edge of the window so focus can reach the navigation drawer. */
    fun moveHorizontal(delta: Int): Boolean {
        val s = _state.value
        val slots = slotsFor(s.focusRow)
        val i = GuideLayout.indexAt(slots, s.focusAnchor)
        val target = slots.getOrNull(i + delta) ?: return false
        // On a channel with a catch-up archive Left walks on into what has aired, one programme per press, back to the start
        // of the archive (then it returns false and the screen moves to the categories). A channel without one has no past
        // to show: from the programme on now Left returns false at once.
        val now = System.currentTimeMillis()
        val catchup = (s.rows.getOrNull(s.focusRow)?.primary?.catchupDays ?: 0) > 0
        if (delta < 0 && target.stop <= now && !s.archive && !catchup) return false
        _state.update { it.copy(archive = target.stop <= now, focusAnchor = target.start, viewStart = GuideLayout.viewStartFor(target, it.viewStart, it.span, minOf(it.archiveFrom, it.from), it.to)) }
        return true
    }

    /** Whether the cursor is on a programme that has ended (browsing the archive). */
    fun inArchive(): Boolean = _state.value.archive

    /**
     * Catch-up: moves the cursor to the programme before the one under it, into the archive of a channel that has one.
     * False when the row has no archive to go back to.
     */
    fun browseArchive(): Boolean {
        val s = _state.value
        val row = s.rows.getOrNull(s.focusRow) ?: return false
        if ((row.primary.catchupDays ?: 0) <= 0) return false
        val slots = slotsFor(s.focusRow)
        val i = GuideLayout.indexAt(slots, s.focusAnchor)
        val target = slots.getOrNull(i - 1)?.takeIf { it.stop <= System.currentTimeMillis() } ?: return false
        _state.update { it.copy(details = null, archive = true, focusAnchor = target.start, viewStart = GuideLayout.viewStartFor(target, it.viewStart, it.span, minOf(it.archiveFrom, it.from), it.to)) }
        return true
    }

    /**
     * The day tabs: the same time of day as now on the day starting at [dayStartMs] (today: now itself), kept inside what
     * the guide holds, from the oldest catch-up archive to the last day downloaded.
     */
    fun jumpToDay(dayStartMs: Long) {
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val todayStart = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        if (dayStartMs == todayStart) { jumpToNow(); return }
        val s = _state.value
        val lo = minOf(s.archiveFrom, s.from)
        val anchor = (dayStartMs + (now - todayStart)).coerceIn(lo, maxOf(lo, s.to - 1))
        _state.update { it.copy(archive = anchor < now, focusAnchor = anchor, viewStart = GuideLayout.floorToHalfHour(anchor).coerceIn(lo, maxOf(lo, it.to - it.span))) }
        ensureLoaded()
    }

    fun jumpToNow() {
        val now = System.currentTimeMillis()
        _state.update { it.copy(archive = false, focusAnchor = now, viewStart = GuideLayout.floorToHalfHour(now).coerceAtLeast(it.from)) }
    }

    /** The panel for the focused programme, or, on a channel with no guide data, for the channel alone. */
    fun showDetails() {
        if (_state.value.rows.getOrNull(_state.value.focusRow) == null) return
        val now = System.currentTimeMillis()
        _state.update { it.copy(details = focusedSlot() ?: GuideSlot(now, now, null)) }
    }

    // Channel actions (they lived in the old Live TV screen's channel menu).
    fun toggleFavorite(row: LogicalChannel) = viewModelScope.launch {
        val fav = channels.toggleFavorite(row.primary)
        _state.update { it.copy(message = if (fav) "${row.primary.name} added to Favourites" else "${row.primary.name} removed from Favourites") }
    }

    fun hideChannel(row: LogicalChannel) = viewModelScope.launch {
        channels.setHidden(row.primary, true)
        _state.update { it.copy(details = null, message = "${row.primary.name} hidden. Bring it back in Settings, Hidden channels.") }
    }
    fun hideDetails() { _state.update { it.copy(details = null) } }

    fun reminderFor(programme: EpgProgramme, remoteId: String): Reminder? =
        _state.value.reminders.firstOrNull { it.remoteId == remoteId && it.startMillis == programme.startMillis && it.playlistId == _state.value.playlistId }

    fun toggleReminder(row: LogicalChannel, programme: EpgProgramme) = viewModelScope.launch {
        val existing = reminderFor(programme, row.primary.remoteId)
        if (existing != null) reminders.remove(existing.id) else {
            val added = reminders.add(row.primary, programme)
            if (added == null) _state.update { it.copy(message = "This programme has already started.") }
        }
    }

    fun recordingFor(programme: EpgProgramme, remoteId: String): Recording? =
        _state.value.recordings.firstOrNull { it.channelRemoteId == remoteId && it.startMillis == programme.startMillis && it.playlistId == _state.value.playlistId }

    /** Record / cancel one airing. A running recording is stopped and kept. */
    fun toggleRecording(row: LogicalChannel, programme: EpgProgramme) = viewModelScope.launch {
        val existing = recordingFor(programme, row.primary.remoteId)
        if (existing != null) {
            recorder.stop(existing.id)
            return@launch
        }
        _state.update { it.copy(message = describe(recorder.schedule(row.primary, programme))) }
    }

    fun recordSeries(row: LogicalChannel, programme: EpgProgramme) = viewModelScope.launch {
        val rule = recorder.addSeriesRule(row.primary, programme, anyChannel = false, newOnly = false)
        val count = recorder.observe().first().count { it.seriesRuleId == rule.id && it.state == RecordingState.SCHEDULED }
        _state.update { it.copy(message = "Series recording on: $count airing(s) in the current guide") }
    }

    fun openTimedRecording(row: LogicalChannel, slot: GuideSlot?) = _state.update {
        val p = slot?.programme
        it.copy(details = null, timed = TimedTarget(row.primary, TimedPick.opening(System.currentTimeMillis(), p?.startMillis, p?.stopMillis)))
    }
    fun changeTimed(change: (TimedPick) -> TimedPick) = _state.update { it.copy(timed = it.timed?.let { t -> t.copy(pick = change(t.pick)) }) }
    fun closeTimed() = _state.update { it.copy(timed = null) }

    fun recordTimed() = viewModelScope.launch {
        val t = _state.value.timed ?: return@launch
        val message = describe(recorder.scheduleAt(t.channel, t.pick.startMs, t.pick.minutes))
        _state.update { it.copy(timed = null, message = message) }
    }

    private suspend fun describe(r: ScheduleResult): String = when (r) {
        is ScheduleResult.Scheduled -> when {
            r.conflicts.isNotEmpty() -> "Scheduled, but it overlaps \"${r.conflicts.first().title}\": your provider may allow only one stream at a time"
            !recorder.canWakeReliably() -> "Scheduled. Allow \"Alarms & reminders\" for MagStrem so it can start while the TV sleeps"
            else -> "Recording scheduled"
        }
        is ScheduleResult.AlreadyScheduled -> "Already scheduled"
        is ScheduleResult.Rejected -> r.reason
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    companion object {
        /** Two hours of programme time are visible at once. */
        private const val CATEGORY_DELAY_MS = 350L
        /** Pause after the last digit before jumping to a channel number. */
        const val NUMBER_ENTRY_MS = 1_200L
        /** A channel the panel had nothing for is asked again after this, when the cursor comes back to it. */
        private const val PANEL_RETRY_MS = 120_000L
        private const val SEARCH_DEBOUNCE_MS = 300L
    }
}

/** The channel a recording at a set time is for, and the time picked. */
data class TimedTarget(val channel: com.magstrem.core.model.Channel, val pick: TimedPick)

/** The guide-source panel opened from the guide: the playlist's guides, their state, a test, a new address. */
data class GuideSourceUi(
    val playlistName: String = "",
    val sources: List<com.magstrem.core.model.EpgSource> = emptyList(),
    /** Test results by source id. */
    val results: Map<Long, String> = emptyMap(),
    val urlDraft: String = "",
    val urlResult: String? = null,
    val busy: Boolean = false,
)

/** Where a page of channels up or down lands. */
internal object GuidePaging {
    /** [current] moved by [delta] rows, kept within [count] rows; [current] itself when there are none. */
    fun target(current: Int, delta: Int, count: Int): Int =
        if (count <= 0) current else (current + delta).coerceIn(0, count - 1)

    /** Rows wholly on screen (at least one): a page. */
    fun visibleRows(info: androidx.compose.foundation.lazy.LazyListLayoutInfo): Int =
        info.visibleItemsInfo.count { it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
            .coerceAtLeast(1)
}
