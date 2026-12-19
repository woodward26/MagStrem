package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.DiagnosticStep
import com.magstrem.core.data.PlaylistHealth
import com.magstrem.core.data.PlaylistRepository
import com.magstrem.core.data.ProviderHealthRepository
import com.magstrem.core.data.work.RefreshScheduler
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.Freshness
import com.magstrem.core.model.Playlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject
import com.magstrem.core.model.metaLine

@Serializable data object ProviderHealthRoute

data class ProviderHealthState(
    val playlists: List<Playlist> = emptyList(),
    val selected: Long? = null,
    val health: PlaylistHealth? = null,
    val steps: List<DiagnosticStep> = emptyList(),
    val running: Boolean = false,
    val note: String? = null,
    val pendingRemove: Boolean = false,
)

@HiltViewModel
class ProviderHealthViewModel @Inject constructor(
    private val repo: ProviderHealthRepository,
    private val playlists: PlaylistRepository,
    private val scheduler: RefreshScheduler,
    private val library: com.magstrem.core.data.media.LibraryRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ProviderHealthState())
    val state: StateFlow<ProviderHealthState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            playlists.observe().collect { list ->
                _state.update { it.copy(playlists = list) }
                val sel = _state.value.selected?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
                if (sel != _state.value.selected) select(sel)
            }
        }
    }

    fun select(id: Long?) {
        _state.update { it.copy(selected = id, health = null, steps = emptyList(), note = null, pendingRemove = false) }
        if (id != null) viewModelScope.launch { val h = runCatching { repo.health(id) }.getOrNull(); _state.update { if (it.selected == id) it.copy(health = h) else it } }
    }

    fun refreshNow() { val id = _state.value.selected ?: return; repo.invalidate(id); scheduler.refreshNow(id); _state.update { it.copy(note = "Refreshing in the background…") } }

    /** Movies / TV Shows are sorted as titles are read: forget this session's results so the tabs read them again. */
    fun reclassify() { library.clearVodPools(); com.magstrem.core.model.VodContentClassifier.stats.clear(); _state.update { it.copy(note = "Movies and TV Shows will be sorted again as you open them.") } }

    fun remove() {
        val id = _state.value.selected ?: return
        if (!_state.value.pendingRemove) { _state.update { it.copy(pendingRemove = true) }; return }
        viewModelScope.launch { playlists.delete(id); repo.invalidate(id) }
    }

    fun runDiagnostics() {
        val id = _state.value.selected ?: return
        _state.update { it.copy(running = true, steps = emptyList()) }
        viewModelScope.launch {
            repo.runDiagnostics(id) { step -> _state.update { s -> if (s.selected == id) s.copy(steps = s.steps + step) else s } }
            _state.update { it.copy(running = false) }
        }
    }

    fun export() = viewModelScope.launch {
        _state.update { it.copy(note = "Writing the bundle…") }
        val note = runCatching { repo.exportBundle() }.fold(
            { f -> "Saved ${f.name} in the app's support folder (${f.length() / 1024} KB). Logins, addresses and stream links are removed." },
            { "Could not save: ${it.message ?: it.javaClass.simpleName}" },
        )
        _state.update { it.copy(note = note) }
    }
}

/** Status line of one diagnostics step: ✓ passed, ✗ failed (with the real error), – not applicable. */
fun stepMark(s: DiagnosticStep) = when (s.ok) { true -> "✓"; false -> "✗"; null -> "–" }

@Composable
fun ProviderHealthScreen(onEdit: () -> Unit, viewModel: ProviderHealthViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        Row(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 32.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LazyColumn(Modifier.width(300.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item { SectionTitle("Provider health") }
                if (s.playlists.isEmpty()) item { Text("No playlists yet.", color = MagColors.TextSecondary) }
                items(s.playlists, key = { it.id }) { p ->
                    val f = Freshness.of(p.lastRefreshedAt, p.autoRefreshHours, System.currentTimeMillis())
                    SettingRow(p.name, if (p.id == s.selected) "Shown" else null, { viewModel.select(p.id) }, subtitle = f.label + if (f.stale) "\u2003Stale" else "")
                }
            }
            val p = s.playlists.firstOrNull { it.id == s.selected }
            if (p != null) LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    val f = Freshness.of(p.lastRefreshedAt, p.autoRefreshHours, System.currentTimeMillis())
                    Column {
                        Text(p.name, style = MaterialTheme.typography.headlineSmall)
                        Text(listOfNotNull(p.type.name.replace('_', ' '), f.label, "Stale".takeIf { f.stale }, "auto-refresh ${Freshness.intervalLabel(p.autoRefreshHours).lowercase()}").metaLine(),
                            color = if (f.stale) MagColors.Amber else MagColors.TextSecondary)
                        p.lastError?.let { Text("Last refresh failed: $it", color = MagColors.Live) }
                    }
                }
                s.health?.let { h ->
                    item { SettingRow("Channels", "${h.channels}", {}, subtitle = "${h.withGuide} with guide data\u2003${h.missingGuide} without") }
                    item { SettingRow("Catch-up", "${h.catchup}", {}, subtitle = "Channels with an archive") }
                    item { SettingRow("Flagged dead", "${h.dead}", {}, subtitle = "From the last channel check (not tested now)") }
                    item { SettingRow("Movies and TV Shows", null, {}, subtitle = "Counted as you browse: Settings → Diagnostics lists this session's sorting per source.") }
                }
                item {
                    Row(Modifier.tvRowGroup().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("Refresh now", viewModel::refreshNow)
                        MagButton("Run diagnostics", viewModel::runDiagnostics, enabled = !s.running)
                        MagButton("Reclassify library", viewModel::reclassify)
                    }
                }
                item {
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MagButton("Edit", onEdit)
                        MagButton(if (s.pendingRemove) "Press again to remove" else "Remove", viewModel::remove)
                        MagButton("Export diagnostics", { viewModel.export() })
                    }
                }
                s.note?.let { n -> item { Text(n, color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyMedium) } }
                if (s.steps.isNotEmpty() || s.running) item { SectionTitle("Diagnostics") }
                items(s.steps, key = { it.name }) { st ->
                    Text("${stepMark(st)}  ${st.name}: ${st.detail}", color = when (st.ok) { true -> MagColors.Success; false -> MagColors.Live; null -> MagColors.TextSecondary })
                }
                if (s.running) item { Text("Checking…", color = MagColors.TextSecondary) }
            }
        }
    }
}
