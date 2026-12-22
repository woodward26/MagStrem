package com.magstrem.feature.epg

import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.recording.RecordingRepository
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.BackLayer
import com.magstrem.core.designsystem.LocalBackLayers
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.rememberBackLayers
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.Playlist
import com.magstrem.core.model.Recording
import com.magstrem.core.model.RecordingState
import com.magstrem.core.model.SeriesRecordingRule
import com.magstrem.core.model.StorageLocation
import com.magstrem.core.model.WordMatch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import com.magstrem.core.model.metaLine

data class RecordingsUiState(
    val recordings: List<Recording> = emptyList(),
    val rules: List<SeriesRecordingRule> = emptyList(),
    val conflicts: Set<Long> = emptySet(),
    val storage: StorageLocation? = null,
    val storageCount: Int = 1,
    val prePadding: Int = 1,
    val postPadding: Int = 5,
    val reliableWake: Boolean = true,
    val playlists: List<Playlist> = emptyList(),
    /** The "Record by word" panel, or null while it is closed. */
    val word: WordUi? = null,
)

/** "Record by word" as it is typed: what the word would record from the guide right now ([matches] null while looking). */
data class WordUi(val playlistId: Long, val word: String = "", val matches: List<WordMatch>? = emptyList())

@HiltViewModel
class RecordingsViewModel @Inject constructor(
    private val repo: RecordingRepository,
    private val settings: SettingsRepository,
    playlists: PlaylistRepository,
) : ViewModel() {
    private val extra = MutableStateFlow(RecordingsUiState())

    val state: StateFlow<RecordingsUiState> = combine(repo.observe(), repo.observeRules(), settings.settings, extra) { recs, rules, s, e ->
        e.copy(recordings = recs, rules = rules, prePadding = s.recordingPrePaddingMinutes, postPadding = s.recordingPostPaddingMinutes)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingsUiState())

    private var wordJob: Job? = null

    init {
        refresh()
        viewModelScope.launch { playlists.observe().collect { all -> extra.update { it.copy(playlists = all) } } }
    }

    fun openWord() = extra.update { s -> s.copy(word = s.playlists.firstOrNull()?.let { WordUi(it.id) }) }
    fun closeWord() { wordJob?.cancel(); extra.update { it.copy(word = null) } }
    fun setWord(word: String) = lookUp { it.copy(word = word) }
    fun cycleWordPlaylist() = lookUp { w ->
        val all = extra.value.playlists
        w.copy(playlistId = all[(all.indexOfFirst { it.id == w.playlistId } + 1) % all.size].id)
    }

    /** Shows what the word matches while it is typed, a moment after the last key. */
    private fun lookUp(change: (WordUi) -> WordUi) {
        val w = change(extra.value.word ?: return)
        extra.update { it.copy(word = w.copy(matches = null)) }
        wordJob?.cancel()
        wordJob = viewModelScope.launch {
            delay(300)
            val found = repo.wordMatches(w.playlistId, w.word)
            extra.update { s -> s.copy(word = s.word?.copy(matches = found)) }
        }
    }

    fun saveWord() = viewModelScope.launch {
        val w = extra.value.word ?: return@launch
        if (repo.addWordRule(w.playlistId, w.word) != null) closeWord()
        refresh()
    }

    /** Storage, permission and conflicts are not observable; re-read them when the screen resumes. */
    fun refresh() = viewModelScope.launch {
        val storage = repo.selectedStorage()
        val conflicts = repo.conflictingIds()
        extra.update { it.copy(storage = storage, storageCount = repo.storageLocations().size, conflicts = conflicts, reliableWake = repo.canWakeReliably()) }
    }

    fun cycleStorage() = viewModelScope.launch {
        val all = repo.storageLocations()
        val i = all.indexOfFirst { it.id == extra.value.storage?.id }
        repo.selectStorage(all[(i + 1) % all.size].id)
        refresh()
    }

    fun cyclePrePadding() = viewModelScope.launch {
        val s = state.value
        settings.setRecordingPadding(PRE_STEPS.nextAfter(s.prePadding), s.postPadding)
    }

    fun cyclePostPadding() = viewModelScope.launch {
        val s = state.value
        settings.setRecordingPadding(s.prePadding, POST_STEPS.nextAfter(s.postPadding))
    }

    fun stop(r: Recording) = viewModelScope.launch { repo.stop(r.id); refresh() }
    fun delete(r: Recording) = viewModelScope.launch { repo.delete(r.id); refresh() }
    fun removeRule(rule: SeriesRecordingRule) = viewModelScope.launch { repo.removeSeriesRule(rule.id); refresh() }

    private fun List<Int>.nextAfter(v: Int) = firstOrNull { it > v } ?: first()

    private companion object {
        val PRE_STEPS = listOf(0, 1, 2, 5, 10)
        val POST_STEPS = listOf(0, 2, 5, 10, 15, 30, 60)
    }
}

@Composable
fun RecordingsScreen(onPlay: (Long) -> Unit, viewModel: RecordingsViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val wordRules = remember(s.rules) { s.rules.filter { it.byWord }.mapTo(HashSet<Long?>()) { it.id } }
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refresh() }
    val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    // The panel takes the row's place and gives it back: focus follows, instead of falling to the top of the screen.
    val wordRow = remember { FocusRequester() }
    val wordOpen = s.word != null
    val wasOpen = remember { booleanArrayOf(false) }
    LaunchedEffect(wordOpen) { if (wasOpen[0] && !wordOpen) wordRow.requestWhenReady(); wasOpen[0] = wordOpen }
    val backLayers = rememberBackLayers()
    val active = s.recordings.filter { it.state == RecordingState.RECORDING }
    val scheduled = s.recordings.filter { it.state == RecordingState.SCHEDULED }.sortedBy { it.startMillis }
    val done = s.recordings.filter { it.state == RecordingState.COMPLETED || it.state == RecordingState.FAILED }

    androidx.compose.runtime.CompositionLocalProvider(LocalBackLayers provides backLayers) {
    AmbientBackground(Modifier.onBackKey(backLayers::dismissTop)) {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Recordings", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "Record from the TV guide: hold OK on a programme for Record, Record series or Record at a set time. Recording uses its own connection to your provider; " +
                            "most IPTV accounts allow only one stream at a time.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                }
            }
            if (!s.reliableWake && Build.VERSION.SDK_INT >= 31) item {
                GlassPanel(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            "Android may not let MagStrem start a recording while the TV is asleep. Allow \"Alarms & reminders\" for reliable recordings.",
                            Modifier.weight(1f), color = MagColors.Warning,
                        )
                        MagButton("Allow", {
                            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
                            runCatching { context.startActivity(intent) }
                        })
                    }
                }
            }
            item {
                val st = s.storage
                SettingRow(
                    "Save recordings to",
                    st?.let { "${it.label}\u2003${Formatter.formatShortFileSize(context, it.freeBytes)} free" } ?: "…",
                    { if (s.storageCount > 1) viewModel.cycleStorage() },
                    subtitle = if (s.storageCount > 1) "Press OK to switch between ${s.storageCount} locations" else "Connect a USB drive to record to it",
                )
            }
            item { SettingRow("Start early", "${s.prePadding} min", viewModel::cyclePrePadding, subtitle = "Guide times are often a little off") }
            item { SettingRow("Finish late", "${s.postPadding} min", viewModel::cyclePostPadding, subtitle = "Covers overruns, e.g. live sport") }

            if (s.playlists.isNotEmpty()) item {
                val w = s.word
                if (w == null) SettingRow(
                    "Record by word", null, viewModel::openWord, Modifier.focusRequester(wordRow),
                    subtitle = "Records every programme with a word in its title, like a team or an event",
                )
                else WordPanel(w, s.playlists, dateFmt, viewModel::setWord, viewModel::cycleWordPlaylist, viewModel::saveWord, viewModel::closeWord)
            }

            if (active.isNotEmpty()) {
                item { SectionTitle("Recording now") }
                items(active, key = { it.id }) { r -> RecordingRow(r, dateFmt, conflict = false, onPlay = onPlay, onStop = viewModel::stop, onDelete = viewModel::delete, byWord = r.seriesRuleId in wordRules) }
            }
            if (scheduled.isNotEmpty()) {
                item { SectionTitle("Scheduled") }
                items(scheduled, key = { it.id }) { r -> RecordingRow(r, dateFmt, conflict = r.id in s.conflicts, onPlay = onPlay, onStop = viewModel::stop, onDelete = viewModel::delete, byWord = r.seriesRuleId in wordRules) }
            }
            if (s.rules.isNotEmpty()) {
                item { SectionTitle("Series and words") }
                items(s.rules, key = { "rule-${it.id}" }) { rule ->
                    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (rule.byWord) "Every programme with this word in its title" else
                                        (if (rule.channelRemoteId == null) "Any channel" else "Same channel") + if (rule.newOnly) ", new episodes only" else ", each episode once",
                                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                                )
                            }
                            MagButton(if (rule.byWord) "Stop word" else "Stop series", { viewModel.removeRule(rule) })
                        }
                    }
                }
            }
            item { SectionTitle("Recorded") }
            if (done.isEmpty()) item { Text("Nothing recorded yet.", color = MagColors.TextSecondary) }
            items(done, key = { it.id }) { r -> RecordingRow(r, dateFmt, conflict = false, onPlay = onPlay, onStop = viewModel::stop, onDelete = viewModel::delete, byWord = r.seriesRuleId in wordRules) }
        }
    }
    }
}

/** "Record by word": the word, what it would record from the guide now, and saving it. */
@Composable
private fun WordPanel(
    w: WordUi,
    playlists: List<Playlist>,
    fmt: DateFormat,
    onWord: (String) -> Unit,
    onPlaylist: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    BackLayer(onBack = onClose)
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestWhenReady() }
    val matches = w.matches
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Record by word", style = MaterialTheme.typography.headlineSmall)
            TvTextField(w.word, onWord, "Word or name", Modifier.fillMaxWidth().focusRequester(field), placeholder = "Grand Prix", onScreenKeyboard = true)
            if (playlists.size > 1) SettingRow("Playlist", playlists.firstOrNull { it.id == w.playlistId }?.name, onPlaylist)
            Text(
                when {
                    w.word.isBlank() -> "Whole words in a programme's title or episode title. New programmes are added with each guide update."
                    matches == null -> "Looking in the guide…"
                    matches.isEmpty() -> "Nothing in the guide now. Programmes that match later are still recorded."
                    matches.size == 1 -> "Records 1 programme from the guide now:"
                    else -> "Records ${matches.size} programmes from the guide now:"
                },
                Modifier.testTag("word-matches"), style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
            matches.orEmpty().take(4).forEach { m ->
                Text(
                    listOfNotNull(m.title, m.subTitle, m.channelName, fmt.format(Date(m.startMillis))).metaLine(),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!matches.isNullOrEmpty()) Text(
                "Where programmes overlap, only as many as your provider allows at once are recorded.",
                style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
            )
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MagButton("Record these", onSave, enabled = w.word.trim().length >= 2)
                MagButton("Cancel", onClose)
            }
        }
    }
}

@Composable
private fun RecordingRow(
    r: Recording,
    fmt: DateFormat,
    conflict: Boolean,
    onPlay: (Long) -> Unit,
    onStop: (Recording) -> Unit,
    onDelete: (Recording) -> Unit,
    byWord: Boolean = false,
) {
    val context = LocalContext.current
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(r.title, r.episode).metaLine(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    when (r.state) {
                        RecordingState.RECORDING -> Badge("● REC", color = MagColors.Live)
                        RecordingState.FAILED -> Badge(if (r.bytes > 0) "Partial" else "Failed", color = MagColors.Warning)
                        else -> Unit
                    }
                    if (r.seriesRuleId != null) Badge(if (byWord) "By word" else "Series")
                    if (conflict) Badge("Overlaps", color = MagColors.Warning)
                }
                val size = if (r.bytes > 0) "\u2003${Formatter.formatShortFileSize(context, r.bytes)}" else ""
                val length = if (r.recordedMs > 0) "\u2003${r.recordedMs / 60_000} min" else ""
                Text("${r.channelName}\u2003${fmt.format(Date(r.startMillis))}$length$size", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                com.magstrem.core.model.RecordingFailure.explain(r.error)?.let {
                    Text(it, Modifier.testTag("recording-error"), style = MaterialTheme.typography.labelMedium, color = MagColors.Warning, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (r.isPlayable) MagButton("Play", { onPlay(r.id) })
            when (r.state) {
                RecordingState.RECORDING -> MagButton("Stop", { onStop(r) })
                RecordingState.SCHEDULED -> MagButton("Cancel", { onStop(r) })
                else -> MagButton("Delete", { onDelete(r) })
            }
        }
    }
}
