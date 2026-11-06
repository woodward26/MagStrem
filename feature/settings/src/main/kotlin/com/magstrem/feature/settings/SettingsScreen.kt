package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.model.BufferProfile
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(
    onAddSource: (SourceKind) -> Unit,
    onOpenEpgReview: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    AmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1100.dp),
            contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Settings", style = MaterialTheme.typography.displaySmall)
                    if (state.refreshing) { LoadingSpinner(size = 24.dp); Text("Refreshing…", color = MagColors.TextSecondary) }
                }
            }

            item { SectionTitle("Playlists", Modifier.padding(top = 16.dp)) }
            items(state.playlists, key = { "p${it.id}" }) { p ->
                val armed = state.pendingDelete == "p:${p.id}"
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingRow(
                        title = p.name,
                        value = "${p.channelCount} ch",
                        subtitle = p.lastError?.let { "Last refresh failed: $it" }
                            ?: p.lastRefreshedAt?.let { "${p.type.label()} · updated ${fmt.format(Date(it))}" }
                            ?: "${p.type.label()} · not loaded yet",
                        onClick = { viewModel.refreshPlaylist(p.id) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(start = 12.dp)) {
                        MagButton("Refresh", { viewModel.refreshPlaylist(p.id) })
                        MagButton(if (armed) "Press again to delete" else "Delete", { viewModel.deletePlaylist(p.id) })
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                    MagButton("Add M3U playlist", { onAddSource(SourceKind.M3U) })
                    MagButton("Add Xtream Codes", { onAddSource(SourceKind.XTREAM) })
                    if (state.playlists.isNotEmpty()) MagButton("Refresh all", viewModel::refreshAll)
                }
            }

            item { SectionTitle("TV guide (EPG)", Modifier.padding(top = 24.dp)) }
            items(state.epgSources, key = { "e${it.id}" }) { s ->
                val armed = state.pendingDelete == "e:${s.id}"
                SettingRow(
                    title = s.name,
                    value = if (armed) "Press again to remove" else null,
                    subtitle = s.lastError?.let { "Failed: $it" } ?: s.lastRefreshedAt?.let { "${s.url} · updated ${fmt.format(Date(it))}" } ?: s.url,
                    onClick = { viewModel.deleteEpgSource(s.id) },
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.epgSources.isNotEmpty()) Text("Select a guide source twice to remove it.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MagButton("Add XMLTV source", { onAddSource(SourceKind.EPG) })
                        MagButton("Update guide now", viewModel::refreshEpg)
                    }
                }
            }
            item {
                SettingRow(
                    title = "Review uncertain guide matches",
                    value = state.suggestionCount.toString(),
                    subtitle = "Channels whose guide was matched by name with low confidence are not used until you confirm them.",
                    onClick = onOpenEpgReview,
                )
            }
            item { SettingRow("Guide days to download", "${state.settings.epgDaysAhead}", viewModel::cycleEpgDays) }
            item {
                SettingRow(
                    "Guide time correction",
                    "%+d min".format(state.settings.epgTimeShiftMinutes),
                    viewModel::cycleEpgShift,
                    subtitle = "Applied on the next guide update. Use when programmes appear at the wrong time.",
                )
            }

            item { SectionTitle("Playback", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow(
                    "Buffer profile", state.settings.bufferProfile.label(), viewModel::cycleBufferProfile,
                    subtitle = "Low latency starts and zaps fastest; Stable survives weak connections better. Applies to the next channel opened.",
                )
            }
            item { SettingRow("Channel number entry timeout", "${state.settings.numericEntryTimeoutMs} ms", viewModel::cycleNumericTimeout) }
            item { SettingRow("Show stream details in info bar", if (state.settings.showStreamInfo) "On" else "Off", viewModel::toggleStreamInfo) }
            item {
                SettingRow(
                    "Resume last channel on launch", if (state.settings.autoPlayLastChannel) "On" else "Off", viewModel::toggleAutoPlay,
                )
            }

            item { SectionTitle("About this device", Modifier.padding(top = 24.dp)) }
            item {
                SettingRow("Decoder & audio diagnostics", null, onOpenDiagnostics, subtitle = "Hardware decoders, HDR, refresh rates and audio passthrough reported by this TV.")
            }
        }
    }
}

private fun com.magstrem.core.model.PlaylistSourceType.label() = when (this) {
    com.magstrem.core.model.PlaylistSourceType.XTREAM -> "Xtream Codes"
    else -> "M3U"
}

private fun BufferProfile.label() = when (this) {
    BufferProfile.LOW_LATENCY -> "Low latency"
    BufferProfile.BALANCED -> "Balanced"
    BufferProfile.STABLE -> "Stable"
}
