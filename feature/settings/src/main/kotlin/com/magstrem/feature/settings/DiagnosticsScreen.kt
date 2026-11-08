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
class DiagnosticsViewModel @Inject constructor(diagnostics: CodecDiagnostics) : ViewModel() {
    private val _state = MutableStateFlow<DiagnosticsState>(DiagnosticsState.Loading)
    val state: StateFlow<DiagnosticsState> = _state

    init {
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
    AmbientBackground {
        when (val s = state) {
            DiagnosticsState.Loading -> LoadingSpinner(Modifier.align(Alignment.Center))
            is DiagnosticsState.Failed -> Text("Could not read device capabilities: ${s.message}", Modifier.align(Alignment.Center))
            is DiagnosticsState.Ready -> LazyColumn(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("Device diagnostics", style = MaterialTheme.typography.displaySmall) }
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
                        "Bitstream formats", s.caps.passthrough.joinToString().ifEmpty { "None — audio is decoded to PCM" }, {},
                        subtitle = "Reported by the connected audio device. Changes when you connect a different receiver or soundbar.",
                    )
                }
                item { SectionTitle("Software decoders (FFmpeg)") }
                item {
                    SettingRow(
                        "FFmpeg", s.caps.ffmpegVersion?.let { "Loaded · $it" } ?: "Not available on this device", {},
                        subtitle = "Used automatically for formats the TV cannot decode, or after a hardware decoder error. Software decoding of 4K or high-bitrate video is usually too slow for TV processors.",
                    )
                }
                if (s.caps.ffmpegFormats.isNotEmpty()) item { SettingRow("Formats", s.caps.ffmpegFormats.joinToString(), {}) }
            }
        }
    }
}
