package com.magstrem.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.RestoreSummary
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.AppSettings
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.EpgSource
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val playlists: List<Playlist> = emptyList(),
    val epgSources: List<EpgSource> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val refreshing: Boolean = false,
    val suggestionCount: Int = 0,
    /** Item awaiting a second press to confirm deletion ("p:<id>" or "e:<id>"). */
    val pendingDelete: String? = null,
    /** What the guide refresh is doing now ("Reading … 40,000 programmes"), null when idle. */
    val epgStatus: String? = null,
    /** Expanding a trailer turns its sound on (other playback is lowered, not paused). */
    val trailerAutoUnmute: Boolean = true,
    /** The TV's Play Next row (Settings → UI & on-screen display). */
    val homeScreenRow: Boolean = true,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val playlists: PlaylistRepository,
    private val updates: com.magstrem.core.data.UpdateChecker,
    private val updater: com.magstrem.core.data.AppUpdater,
    private val transfer: com.magstrem.core.data.DeviceTransfer,
    private val epg: EpgRepository,
    private val settingsRepo: SettingsRepository,
    private val scheduler: RefreshScheduler,
    private val watchHistory: com.magstrem.core.data.WatchHistoryRepository,
    private val backups: com.magstrem.core.data.BackupRepository,
    private val sleep: com.magstrem.core.data.SleepTimerState,
    private val developer: com.magstrem.core.data.DeveloperOptions,
    private val dns: com.magstrem.core.data.net.DnsSwitch,
    private val progress: com.magstrem.core.data.media.ProgressRepository,
    private val channels: com.magstrem.core.data.ChannelRepository,
) : ViewModel() {
    /** The last resolution test (Settings → Playback → Network), null before one is run. */
    private val _dnsTest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val dnsTest: StateFlow<String?> = _dnsTest

    /** The resolver picked: applied at once (DnsSwitch), so a Retry in the player re-resolves with it. */
    fun setDns(provider: com.magstrem.core.model.DnsProvider) = viewModelScope.launch {
        settingsRepo.setDnsProvider(provider)
        dns.apply(provider)
        _dnsTest.value = null
    }

    /** The user agent picked: the next playlist, guide or stream request uses it. */
    fun setUserAgent(choice: com.magstrem.core.model.UserAgentChoice) = viewModelScope.launch {
        settingsRepo.setUserAgent(choice)
        com.magstrem.core.common.HttpIdentity.chosen = choice.value
    }

    /** Resolves a neutral public host with the chosen resolver and says what happened. */
    fun testDns() = viewModelScope.launch {
        _dnsTest.value = "Testing…"
        val r = dns.test(DNS_TEST_HOST)
        val by = when (val p = r.answeredBy) { null -> "?"; com.magstrem.core.model.DnsProvider.SYSTEM -> "this TV's DNS"; else -> p.label }
        _dnsTest.value = r.error ?: "Resolved ${r.host} in ${r.millis} ms by $by" +
            (if (r.answeredBy != null && r.answeredBy != dns.provider) " (fallback)" else "")
    }

    /** Debug builds only: the Developer options area and what it holds. */
    val developerOptionsAvailable: Boolean get() = developer.available
    val simulateLiveSports: StateFlow<Boolean> = developer.simulateLiveSports
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), false)
    fun toggleSimulateLiveSports() = viewModelScope.launch { developer.setSimulateLiveSports(!simulateLiveSports.value) }

    /** Minutes left on the sleep timer; null when off. */
    val sleepMinutesLeft: StateFlow<Int?> = sleep.minutesLeft
    fun cycleSleepTimer() { sleep.cycle() }
    fun cycleAutoStop() = viewModelScope.launch {
        val choices = com.magstrem.core.playback.SleepTimer.IDLE_CHOICES
        settingsRepo.setAutoStopMinutes(choices[(choices.indexOf(state.value.settings.autoStopMinutes).coerceAtLeast(0) + 1) % choices.size])
    }

    private val _historyCleared = MutableStateFlow(false)
    val historyCleared: StateFlow<Boolean> = _historyCleared

    fun clearHistory() = viewModelScope.launch { watchHistory.clear(); _historyCleared.value = true }

    /** What the last clear did ("Continue watching emptied (4 titles)"); null before one. */
    private val _cleared = MutableStateFlow<String?>(null)
    val cleared: StateFlow<String?> = _cleared

    /** Press once to arm, again to empty this profile's Continue watching (finished titles stay watched). */
    fun clearContinueWatching() = confirmThen("cw") {
        val n = progress.clearContinueWatching()
        _cleared.value = if (n == 0) "Continue watching was already empty" else "Continue watching emptied ($n ${if (n == 1) "title" else "titles"})"
    }

    /** Press once to arm, again to empty this profile's recent channels. */
    fun clearRecentChannels() = confirmThen("recent") {
        channels.clearRecent()
        _cleared.value = "Recent channels emptied"
    }
    private val pendingDelete = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        playlists.observe(), epg.observeSourcesWithStats(), settingsRepo.settings, scheduler.isRefreshing,
        epg.observeSuggestions().map { it.size },
    ) { pl, src, s, refreshing, suggestions -> SettingsUiState(pl, src, s, refreshing, suggestions) }
        .combine(pendingDelete) { s, pending -> s.copy(pendingDelete = pending) }
        .combine(scheduler.epgStatus) { s, status -> s.copy(epgStatus = status) }
        .combine(settingsRepo.trailerAutoUnmute) { s, on -> s.copy(trailerAutoUnmute = on) }
        .combine(settingsRepo.homeScreenRow) { s, on -> s.copy(homeScreenRow = on) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun toggleTrailerAutoUnmute() = viewModelScope.launch { settingsRepo.setTrailerAutoUnmute(!state.value.trailerAutoUnmute) }
    fun toggleHomeScreenRow() = viewModelScope.launch { settingsRepo.setHomeScreenRow(!state.value.homeScreenRow) }

    fun refreshPlaylist(id: Long) = scheduler.refreshNow(id)

    /** Off → 3 → 6 → 12 → 24 h → Off. */
    fun cycleRefreshInterval(id: Long, current: Int) {
        val list = com.magstrem.core.model.REFRESH_INTERVALS
        val next = list[(list.indexOf(current).coerceAtLeast(0) + 1) % list.size]
        viewModelScope.launch { playlists.setAutoRefreshHours(id, next) }
    }
    fun refreshAll() = scheduler.refreshNow(null)

    /** The backup server addresses being edited for one playlist (comma or space separated); null when closed. */
    data class BackupEditor(val playlistId: Long, val text: String, val note: String? = null)
    private val _backupEditor = MutableStateFlow<BackupEditor?>(null)
    val backupEditor: StateFlow<BackupEditor?> = _backupEditor

    fun editBackups(id: Long) = viewModelScope.launch {
        _backupEditor.value = if (_backupEditor.value?.playlistId == id) null else BackupEditor(id, playlists.backupServers(id).joinToString(", "))
    }
    fun setBackupText(text: String) = _backupEditor.update { it?.copy(text = text, note = null) }
    fun closeBackups() { _backupEditor.value = null }

    /** Saves the addresses typed; any that is not a server address is named and nothing is saved. */
    fun saveBackups() = viewModelScope.launch {
        val e = _backupEditor.value ?: return@launch
        val typed = com.magstrem.core.playback.ServerFailover.parse(e.text)
        val bad = typed.firstOrNull { !com.magstrem.core.playback.ServerFailover.isValid(it) }
        if (bad != null) { _backupEditor.update { it?.copy(note = "Not a server address: $bad") }; return@launch }
        playlists.setBackupServers(e.playlistId, typed)
        val kept = playlists.backupServers(e.playlistId).size
        _backupEditor.update {
            it?.copy(text = playlists.backupServers(e.playlistId).joinToString(", "), note = when (kept) {
                0 -> "No backup servers."
                1 -> "Saved 1 backup server."
                else -> "Saved $kept backup servers."
            } + if (kept < typed.size) " Repeats and the playlist's own server were left out." else "")
        }
    }
    fun refreshEpg() = scheduler.refreshEpgNow()

    /** Deletion is irreversible: first press arms, second press on the same item deletes. */
    fun deletePlaylist(id: Long) = confirmThen("p:$id") { playlists.delete(id) }
    fun deleteEpgSource(id: Long) = confirmThen("e:$id") { epg.deleteSource(id) }

    private fun confirmThen(key: String, action: suspend () -> Unit) {
        if (pendingDelete.value == key) {
            pendingDelete.value = null
            viewModelScope.launch { action() }
        } else pendingDelete.value = key
    }

    fun cycleBufferProfile() = viewModelScope.launch {
        val next = BufferProfile.entries[(state.value.settings.bufferProfile.ordinal + 1) % BufferProfile.entries.size]
        settingsRepo.setBufferProfile(next)
    }

    fun cycleNumericTimeout() = viewModelScope.launch {
        val options = listOf(1_000L, 1_500L, 2_000L, 3_000L)
        val i = options.indexOf(state.value.settings.numericEntryTimeoutMs)
        settingsRepo.setNumericTimeout(options[(i + 1) % options.size])
    }

    fun cycleEpgDays() = viewModelScope.launch {
        val options = listOf(1, 3, 5, 7)
        val i = options.indexOf(state.value.settings.epgDaysAhead)
        settingsRepo.setEpgDays(options[(i + 1) % options.size])
    }

    fun cycleEpgShift() = viewModelScope.launch {
        val current = state.value.settings.epgTimeShiftMinutes
        settingsRepo.setEpgShift(if (current >= 180) -180 else current + 30)
    }

    fun toggleStreamInfo() = viewModelScope.launch { settingsRepo.setShowStreamInfo(!state.value.settings.showStreamInfo) }
    fun cycleTimeshift() = viewModelScope.launch {
        val options = listOf(0, 15, 30, 60, 120)
        val i = options.indexOf(state.value.settings.timeshiftMinutes)
        settingsRepo.setTimeshiftMinutes(options[(i + 1) % options.size])
    }

    val updateStatus = updates.status

    fun checkForUpdates(installed: String) = viewModelScope.launch { updates.check(installed) }

    /** Installing from the TV: download, checks, Android's installer (it carries on if Settings is left). */
    val updateInstall = updater.state
    fun installUpdate(release: com.magstrem.core.data.UpdateStatus.Available) = updater.start(release, thenInstall = true)
    fun updatePermissionIntent(): android.content.Intent = updater.permissionIntent()
    fun toggleAutoUpdate() = viewModelScope.launch { settingsRepo.setAutoUpdate(!state.value.settings.autoUpdate) }

    fun cycleWatchingUpDown() = viewModelScope.launch {
        val all = com.magstrem.core.model.WatchingUpDown.entries
        settingsRepo.setWatchingUpDown(all[(state.value.settings.watchingUpDown.ordinal + 1) % all.size])
    }

    fun cycleWatchingOk() = viewModelScope.launch {
        val all = com.magstrem.core.model.WatchingOk.entries
        settingsRepo.setWatchingOk(all[(state.value.settings.watchingOk.ordinal + 1) % all.size])
    }

    fun cycleChannelListOk() = viewModelScope.launch {
        val all = com.magstrem.core.model.ChannelListOk.entries
        settingsRepo.setChannelListOk(all[(state.value.settings.channelListOk.ordinal + 1) % all.size])
    }

    fun cycleGroupsLeft() = viewModelScope.launch {
        val all = com.magstrem.core.model.GroupsLeft.entries
        settingsRepo.setGroupsLeft(all[(state.value.settings.groupsLeft.ordinal + 1) % all.size])
    }

    fun cycleFrameRateMode() = viewModelScope.launch {
        val all = com.magstrem.core.model.FrameRateMode.entries
        settingsRepo.setFrameRateMode(all[(state.value.settings.frameRateMode.ordinal + 1) % all.size])
    }

    fun cycleVodEngine() = viewModelScope.launch {
        settingsRepo.setVodEngine(next(com.magstrem.core.model.VodEngine.entries, state.value.settings.vodEngine))
    }
    fun cycleMpvPicture() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(picture = next(com.magstrem.core.model.MpvPicture.entries, m.picture)))
    }
    fun toggleMpvDeband() = viewModelScope.launch { state.value.settings.mpv.let { settingsRepo.setMpvSettings(it.copy(deband = !it.deband)) } }
    fun cycleMpvUpscaler() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(upscaler = next(com.magstrem.core.model.MpvUpscaler.entries, m.upscaler)))
    }
    /** 0, 10, ... 100, then back to 0. */
    fun cycleMpvSharpness() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(sharpness = if (m.sharpness >= 100) 0 else (m.sharpness / 10 + 1) * 10))
    }
    fun cycleMpvScaling() = viewModelScope.launch {
        val m = state.value.settings.mpv
        settingsRepo.setMpvSettings(m.copy(scaling = next(com.magstrem.core.model.MpvScaling.entries, m.scaling)))
    }

    private fun <E : Enum<E>> next(values: List<E>, current: E) = values[(current.ordinal + 1) % values.size]

    fun cycleSubtitleSize() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(size = next(com.magstrem.core.model.SubtitleSize.entries, st.size)))
    }

    fun cycleSubtitleBackground() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(background = next(com.magstrem.core.model.SubtitleBackground.entries, st.background)))
    }

    fun cycleSubtitleColor() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(color = next(com.magstrem.core.model.SubtitleColor.entries, st.color)))
    }

    fun cycleSubtitlePosition() = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        val steps = listOf(2, 8, 14, 20)
        settingsRepo.setSubtitleStyle(st.copy(bottomPaddingPercent = steps.firstOrNull { it > st.bottomPaddingPercent } ?: steps.first()))
    }

    fun toggleVodDiskCache() = viewModelScope.launch { settingsRepo.setVodDiskCache(!state.value.settings.vodDiskCache) }
    fun toggleLivePreviews() = viewModelScope.launch { settingsRepo.setLivePreviews(!state.value.settings.livePreviews) }
    fun togglePictureInPicture() = viewModelScope.launch { settingsRepo.setPictureInPicture(!state.value.settings.pictureInPicture) }
    fun cyclePictureMode() = viewModelScope.launch { settingsRepo.setPictureMode(state.value.settings.pictureMode.next()) }
    fun resetAudioDelay() = viewModelScope.launch { settingsRepo.setAudioDelayMs(0) }
    fun setAudioLanguage(code: String?) = viewModelScope.launch { settingsRepo.setPreferredAudioLanguage(code) }
    fun setSubtitleLanguage(code: String?) = viewModelScope.launch { settingsRepo.setPreferredSubtitleLanguage(code) }
    fun setSkipShort(seconds: Int) = viewModelScope.launch { settingsRepo.setSkipShort(seconds) }
    fun setSkipLong(seconds: Int) = viewModelScope.launch { settingsRepo.setSkipLong(seconds) }
    fun toggleReminderSwitches() = viewModelScope.launch { settingsRepo.setReminderSwitches(!state.value.settings.reminderSwitches) }
    fun toggleNormalCaseNames() = viewModelScope.launch { settingsRepo.setNormalCaseNames(!state.value.settings.normalCaseNames) }
    fun toggleHideScores() = viewModelScope.launch { settingsRepo.setHideScores(!state.value.settings.hideScores) }
    fun togglePassthrough(format: com.magstrem.core.model.PassthroughFormat) = viewModelScope.launch {
        val off = state.value.settings.passthroughOff
        settingsRepo.setPassthroughOff(if (format in off) off - format else off + format)
    }
    fun toggleStereoDownmix() = viewModelScope.launch { settingsRepo.setStereoDownmix(!state.value.settings.stereoDownmix) }
    fun togglePosterDepth() = viewModelScope.launch { settingsRepo.setPosterDepth(!state.value.settings.posterDepth) }
    fun togglePrivateViewing() = viewModelScope.launch { settingsRepo.setPrivateViewing(!state.value.settings.privateViewing) }

    fun toggleGroupVariants() = viewModelScope.launch { settingsRepo.setGroupVariants(!state.value.settings.groupVariants) }
    fun toggleAutoFailover() = viewModelScope.launch { settingsRepo.setAutoFailover(!state.value.settings.autoFailover) }
    fun cycleStartUp() = viewModelScope.launch {
        val all = com.magstrem.core.model.StartUp.entries
        settingsRepo.setStartUp(all[(all.indexOf(state.value.settings.startUp) + 1) % all.size])
    }
    fun toggleContinueUnfinished() = viewModelScope.launch { settingsRepo.setContinueUnfinished(!state.value.settings.continueUnfinished) }

    // ---------- Sliders (Left/Right steps) ----------

    /** Guide time correction in 15-minute steps, −12 h to +12 h. */
    fun stepEpgShift(direction: Int) = viewModelScope.launch {
        settingsRepo.setEpgShift(state.value.settings.epgTimeShiftMinutes + 15 * direction)
    }

    fun cycleEpgDaysBy(direction: Int) = viewModelScope.launch {
        settingsRepo.setEpgDays(state.value.settings.epgDaysAhead + direction)
    }

    fun cycleFrameRateModeVod() = viewModelScope.launch {
        val all = com.magstrem.core.model.FrameRateMode.entries
        settingsRepo.setFrameRateModeVod(all[(state.value.settings.frameRateModeVod.ordinal + 1) % all.size])
    }
    fun toggleFrameRate5060() = viewModelScope.launch { settingsRepo.setFrameRate5060Only(!state.value.settings.frameRate5060Only) }
    fun stepFrameRateDelay(direction: Int) = viewModelScope.launch {
        settingsRepo.setFrameRateSwitchDelayMs(state.value.settings.frameRateSwitchDelayMs + direction * 500)
    }
    fun toggleDeadChannelCheck() = viewModelScope.launch { settingsRepo.setDeadChannelCheck(!state.value.settings.deadChannelCheck) }
    fun toggleHideDeadChannels() = viewModelScope.launch { settingsRepo.setHideDeadChannels(!state.value.settings.hideDeadChannels) }
    fun toggleFrameCounter() = viewModelScope.launch { settingsRepo.setShowFrameCounter(!state.value.settings.showFrameCounter) }
    /** Appearance is one value: every change rewrites it whole (see AppearanceSettings). */
    fun updateAppearance(change: (com.magstrem.core.model.AppearanceSettings) -> com.magstrem.core.model.AppearanceSettings) =
        viewModelScope.launch { settingsRepo.updateAppearance(change) }

    fun setOsdTimeout(seconds: Int) = viewModelScope.launch { settingsRepo.setOsdTimeoutSeconds(seconds) }

    /** Back to the canonical defaults (AppearanceSettings.Default and the default banner time), not re-typed values. */
    fun resetAppearance() = viewModelScope.launch {
        settingsRepo.setAppearance(com.magstrem.core.model.AppearanceSettings.Default)
        settingsRepo.setOsdTimeoutSeconds(com.magstrem.core.model.AppSettings().osdTimeoutSeconds)
    }

    fun stepOsdTimeout(direction: Int) = viewModelScope.launch {
        settingsRepo.setOsdTimeoutSeconds(state.value.settings.osdTimeoutSeconds + direction)
    }

    fun stepNumericTimeout(direction: Int) = viewModelScope.launch {
        settingsRepo.setNumericTimeout(state.value.settings.numericEntryTimeoutMs + 250L * direction)
    }

    fun stepSubtitleHeight(direction: Int) = viewModelScope.launch {
        val st = state.value.settings.subtitleStyle
        settingsRepo.setSubtitleStyle(st.copy(bottomPaddingPercent = (st.bottomPaddingPercent + 2 * direction).coerceIn(0, 30)))
    }

    fun toggleTunneling() = viewModelScope.launch { settingsRepo.setTunneledPlayback(!state.value.settings.tunneledPlayback) }

    fun toggleSkipSegments() = viewModelScope.launch { settingsRepo.setSkipSegments(!state.value.settings.skipSegments) }

    fun cycleAdBreaks() = viewModelScope.launch {
        val all = com.magstrem.core.model.AdBreakMode.entries
        settingsRepo.setAdBreaks(all[(state.value.settings.adBreaks.ordinal + 1) % all.size])
    }

    fun toggleSoftwareAudio() = viewModelScope.launch { settingsRepo.setSoftwareAudioDecoder(!state.value.settings.softwareAudioDecoder) }

    // ---------- Backup ----------

    private val _backup = MutableStateFlow(BackupUi())
    val backup: StateFlow<BackupUi> = _backup

    fun loadBackups() = viewModelScope.launch {
        val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { backups.list() }
        _backup.value = _backup.value.copy(files = files, folder = backups.folder.absolutePath)
    }

    fun setPassphrase(v: String) { _backup.value = _backup.value.copy(passphrase = v, message = null) }

    fun exportBackup() = backupTask {
        val f = backups.export(_backup.value.passphrase.toCharArray())
        "Saved ${f.name}. Keep the passphrase: without it the file cannot be opened."
    }

    fun restoreBackup(name: String) = backupTask {
        val r = backups.restore(name, _backup.value.passphrase.toCharArray())
        "Restored: ${r.playlists} playlists, ${r.guides} guides, ${r.profiles} profiles, ${r.marks} favourite/hidden channels" +
            (if (r.skippedExisting > 0) " (${r.skippedExisting} already here, kept)" else "") + ". Settings and keys updated; playlists are loading." +
            myListLine(r, "restore the backup again")
    }

    // ---------- Transfer to another TV ----------

    private val _transfer = MutableStateFlow(TransferUi())
    val transferUi: StateFlow<TransferUi> = _transfer

    fun startSending() = viewModelScope.launch {
        _transfer.value = _transfer.value.copy(busy = true, message = null)
        _transfer.value = try {
            val o = transfer.startSending()
            val address = lanAddress()?.let { "$it:${o.port}" } ?: "(this TV's address):${o.port}"
            _transfer.value.copy(busy = false, offerAddress = address, offerCode = o.code.chunked(4).joinToString(" "), offerExpiresAt = o.expiresAt)
        } catch (e: Exception) {
            _transfer.value.copy(busy = false, message = e.message ?: "Could not start the transfer")
        }
    }

    fun stopSending() { transfer.stopSending(); _transfer.value = _transfer.value.copy(offerAddress = null, offerCode = null) }

    fun setTransferAddress(v: String) { _transfer.value = _transfer.value.copy(address = v, message = null) }
    fun setTransferCode(v: String) { _transfer.value = _transfer.value.copy(code = v, message = null) }

    fun receiveTransfer() = viewModelScope.launch {
        val t = _transfer.value
        _transfer.value = t.copy(busy = true, message = "Receiving…")
        val msg = try {
            val r = transfer.receive(t.address, t.code)
            "Received: ${r.playlists} playlists, ${r.guides} guides, ${r.profiles} profiles, ${r.marks} favourite/hidden channels" +
                (if (r.skippedExisting > 0) " (${r.skippedExisting} already here, kept)" else "") + ". Playlists are loading. API keys are not transferred." +
                myListLine(r, "receive again")
        } catch (e: Exception) { e.message ?: "That did not work" }
        _transfer.value = _transfer.value.copy(busy = false, message = msg, code = "")
    }

    override fun onCleared() { transfer.stopSending(); super.onCleared() }

    private fun lanAddress(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().firstOrNull { !it.isLoopbackAddress }?.hostAddress
    }.getOrNull()

    private fun backupTask(block: suspend () -> String) {
        if (_backup.value.busy) return
        viewModelScope.launch {
            _backup.value = _backup.value.copy(busy = true, message = "Working…")
            val msg = try { block() } catch (e: Exception) { e.message ?: "That did not work" }
            _backup.value = _backup.value.copy(busy = false, message = msg)
            loadBackups()
        }
    }
}

/** Transfer to another TV: this TV's offer (address and one-time code), or the address and code typed to receive. */
data class TransferUi(
    val offerAddress: String? = null,
    val offerCode: String? = null,
    val offerExpiresAt: Long = 0,
    val address: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val message: String? = null,
)

/** Backup & restore: files found on this TV, the passphrase being typed, and the last result. */
data class BackupUi(
    val files: List<com.magstrem.core.data.BackupFile> = emptyList(),
    val folder: String = "",
    val passphrase: String = "",
    val busy: Boolean = false,
    val message: String? = null,
)

/** A host that always exists (reserved for examples by IANA): nothing about the viewer's providers is sent. */
private const val DNS_TEST_HOST = "example.com"

/** What a restore or transfer did to My list, as a sentence (empty when the backup had no list). */
internal fun myListLine(r: RestoreSummary, again: String): String {
    fun titles(n: Int) = if (n == 1) "1 title" else "$n titles"
    return when {
        r.saved == 0 && r.savedWaiting == 0 -> ""
        r.savedWaiting == 0 -> " ${titles(r.saved)} back on My list."
        else -> " ${titles(r.saved)} back on My list; ${titles(r.savedWaiting)} more come back once their media server, share or " +
            "add-on is added here and you $again."
    }
}
