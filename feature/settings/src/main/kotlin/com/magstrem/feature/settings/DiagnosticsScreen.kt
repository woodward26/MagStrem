package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.player.CodecDiagnostics
import com.magstrem.core.player.DeviceCapabilities
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface DiagnosticsState {
    data object Loading : DiagnosticsState
    data class Ready(val caps: DeviceCapabilities) : DiagnosticsState
    data class Failed(val message: String) : DiagnosticsState
}

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    diagnostics: CodecDiagnostics,
    private val support: com.magstrem.core.data.SupportReport,
    private val mediaSources: com.magstrem.core.data.media.MediaSourceRepository,
    private val memoryDiagnostics: com.magstrem.core.data.MemoryDiagnostics,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val exitHistory: com.magstrem.core.data.ExitHistory,
) : ViewModel() {
    /** How the app ended the last times (time to reason), newest first; null before Android 11, which does not record it. */
    val exits: StateFlow<List<Pair<String, String>>?> = MutableStateFlow<List<Pair<String, String>>?>(emptyList()).also { flow ->
        viewModelScope.launch(Dispatchers.Default) { flow.value = if (exitHistory.supported) exitHistory.recent().map { it.line() } else null }
    }

    private val _memory = MutableStateFlow<com.magstrem.core.data.MemorySnapshot?>(null)
    /** The memory panel's last reading (measured when the screen opens and on Refresh). */
    val memory: StateFlow<com.magstrem.core.data.MemorySnapshot?> = _memory

    fun readMemory() = viewModelScope.launch(Dispatchers.Default) {
        val images = coil3.SingletonImageLoader.get(appContext)
        _memory.value = memoryDiagnostics.snapshot(
            images.memoryCache?.let { it.size to it.maxSize }, images.diskCache?.size,
            com.magstrem.core.player.LivePlayerController.liveCount.get(),
        )
    }

    /** Frees what can be rebuilt (as Android asks in the background), then reads again. */
    fun freeMemory() = viewModelScope.launch(Dispatchers.Default) {
        memoryDiagnostics.freeNow()
        coil3.SingletonImageLoader.get(appContext).memoryCache?.clear()
        readMemory()
    }
    /** How the titles read this session were sorted into Movies and TV Shows, per source (name, line). */
    val vodSorting: StateFlow<List<Pair<String, String>>> = MutableStateFlow(emptyList<Pair<String, String>>()).also { flow ->
        viewModelScope.launch {
            val names = runCatching { mediaSources.all() }.getOrDefault(emptyList()).associate { it.id.toString() to it.name }
            flow.value = vodSortingLines(com.magstrem.core.model.VodContentClassifier.stats, names)
        }
    }

    private val _state = MutableStateFlow<DiagnosticsState>(DiagnosticsState.Loading)
    val state: StateFlow<DiagnosticsState> = _state

    private val _report = MutableStateFlow<String?>(null)
    /** Where the last support report was saved, or why it could not be. */
    val report: StateFlow<String?> = _report

    fun saveReport() {
        val caps = (_state.value as? DiagnosticsState.Ready)?.caps ?: return
        viewModelScope.launch {
            _report.value = "Writing the report…"
            val lines = caps.video.map { d -> "${d.label}: " + when { d.decoders.isEmpty() -> "not supported"; d.hasHardware -> "hardware"; else -> "software only" } } +
                listOf(
                    "HDR ${caps.hdrTypes.joinToString().ifEmpty { "none reported" }}", "Refresh rates ${caps.refreshRates.joinToString()} Hz",
                    "Passthrough ${caps.passthrough.joinToString().ifEmpty { "none" }}", "FFmpeg ${caps.ffmpegVersion ?: "not available"}",
                )
            _report.value = runCatching { support.write(lines) }
                .fold({ f -> "Saved: ${f.absolutePath} (${f.length() / 1024} KB). Copy it with a file manager or a USB stick; MagStrem does not send it anywhere." },
                    { e -> "Could not save the report: ${e.message ?: e.javaClass.simpleName}" })
        }
    }

    init {
        readMemory()
        viewModelScope.launch(Dispatchers.Default) {
            _state.value = runCatching { DiagnosticsState.Ready(diagnostics.read()) }
                .getOrElse { DiagnosticsState.Failed(it.message ?: it.javaClass.simpleName) }
        }
    }
}

/** Read-only report of what this specific TV reports it can decode/output. Nothing here is assumed. */
@Composable
fun DiagnosticsScreen(viewModel: DiagnosticsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val sorting by viewModel.vodSorting.collectAsStateWithLifecycle()
    val memory by viewModel.memory.collectAsStateWithLifecycle()
    val exits by viewModel.exits.collectAsStateWithLifecycle()
    AmbientBackground {
        when (val s = state) {
            DiagnosticsState.Loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            is DiagnosticsState.Failed -> Text("Could not read device capabilities: ${s.message}", Modifier.align(Alignment.Center))
            is DiagnosticsState.Ready -> LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("Device diagnostics", style = MaterialTheme.typography.displaySmall) }
                item {
                    SettingRow(
                        "Save a support report", null, viewModel::saveReport,
                        subtitle = "A text file with this TV's details, your settings and how your sources are doing. " +
                            "Addresses, logins, provider names and home-network details are removed first.",
                    )
                }
                report?.let { msg -> item { Text(msg, style = MaterialTheme.typography.bodyMedium, color = MagColors.Sky) } }
                // Memory, measured on this TV now (RAM and storage kept apart).
                item { SectionTitle("Memory") }
                memory?.lines()?.forEach { (label, value) -> item(key = "mem-$label") { SettingRow(label, value, onClick = {}) } }
                item {
                    SettingRow("Refresh", null, { viewModel.readMemory() }, subtitle = "Read the figures again")
                }
                item {
                    SettingRow(
                        "Free memory now", null, { viewModel.freeMemory() },
                        subtitle = "Drops what can be rebuilt (image and catalogue caches), as Android asks when the app is in the background. Playback and your data stay.",
                    )
                }
                // How the app ended the last times, as Android recorded it: helps tell a memory squeeze from a crash.
                item { SectionTitle("How the app closed the last times") }
                when {
                    exits == null -> item { SettingRow("Not recorded on this TV", null, onClick = {}, subtitle = "Android 11 or later keeps this record.") }
                    exits!!.isEmpty() -> item { SettingRow("Nothing recorded yet", null, onClick = {}) }
                    else -> exits!!.forEachIndexed { i, (time, why) -> item(key = "exit-$i") { SettingRow(time, why, onClick = {}) } }
                }
                item { SectionTitle("Video decoders") }
                items(s.caps.video) { d ->
                    SettingRow(
                        title = d.label,
                        value = when { d.decoders.isEmpty() -> "Not supported"; d.hasHardware -> "Hardware"; else -> "Software only" },
                        subtitle = d.decoders.joinToString().ifEmpty { d.mime },
                        onClick = {},
                    )
                }
                item { SectionTitle("Display") }
                item { SettingRow("HDR formats", s.caps.hdrTypes.joinToString().ifEmpty { "None reported" }, {}) }
                item { SettingRow("Refresh rates", s.caps.refreshRates.joinToString { "%.3f".format(it).trimEnd('0').trimEnd('.') + " Hz" }, {}) }
                item { SectionTitle("Audio passthrough (current output)") }
                item {
                    SettingRow(
                        "Bitstream formats", s.caps.passthrough.joinToString().ifEmpty { "None: the sound is decoded to PCM here" }, {},
                        subtitle = "Reported by the connected audio device. Changes when you connect a different receiver or soundbar.",
                    )
                }
                item { SectionTitle("Software decoders (FFmpeg)") }
                item {
                    SettingRow(
                        "FFmpeg", s.caps.ffmpegVersion?.let { "Loaded, $it" } ?: "Not available on this device", {},
                        subtitle = "Used automatically for formats the TV cannot decode, or after a hardware decoder error. Software decoding of 4K or high-bitrate video is usually too slow for TV processors.",
                    )
                }
                if (s.caps.ffmpegFormats.isNotEmpty()) item { SettingRow("Formats", s.caps.ffmpegFormats.joinToString(), {}) }
                item { SectionTitle("Movies and TV Shows (titles read this session)") }
                if (sorting.isEmpty()) item { Text("Nothing read yet: open Movies or TV Shows first.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
                items(sorting.size) { i -> SettingRow(sorting[i].first, sorting[i].second, {}) }
            }
        }
    }
}

/**
 * One line per source: how many titles went to Movies and to TV Shows, and how many were Movies only because
 * nothing said otherwise (a high number means the source labels its series in a way the app does not read).
 */
internal fun vodSortingLines(stats: Map<String, com.magstrem.core.model.VodContentClassifier.Counts>, names: Map<String, String>): List<Pair<String, String>> =
    stats.entries.sortedBy { names[it.key] ?: it.key }.map { (key, c) ->
        val d = c.defaulted.get()
        (names[key] ?: "Source $key") to "${c.movies.get()} movies\u2003${c.series.get()} shows" + if (d > 0) "\u2003$d sorted as movies by default" else ""
    }
