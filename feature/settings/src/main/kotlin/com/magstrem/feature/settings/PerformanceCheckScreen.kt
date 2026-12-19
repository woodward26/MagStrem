package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.PerformanceCheck
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.tvRowGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.Locale
import javax.inject.Inject

@Serializable data object PerformanceCheckRoute

data class PerformanceCheckState(
    val running: Boolean = false,
    val step: String? = null,
    val report: PerformanceCheck.Report? = null,
    val error: String? = null,
)

@HiltViewModel
class PerformanceCheckViewModel @Inject constructor(private val check: PerformanceCheck) : ViewModel() {
    private val _state = MutableStateFlow(PerformanceCheckState())
    val state: StateFlow<PerformanceCheckState> = _state.asStateFlow()
    private var job: Job? = null

    fun run(size: PerformanceCheck.Size) {
        if (job?.isActive == true) return
        _state.value = PerformanceCheckState(running = true, step = "Starting…")
        job = viewModelScope.launch {
            val result = runCatching { check.run(size) { line -> _state.update { it.copy(step = line) } } }
            _state.update {
                it.copy(running = false, step = null, report = result.getOrNull(),
                    error = result.exceptionOrNull()?.let { e -> e.message ?: e.javaClass.simpleName })
            }
        }
    }
}

/**
 * Settings → About → Performance check: how fast this TV reads playlists and guides with the app's own parsers, what
 * share of a refresh the reading is, the heap used, and whether the screen stuttered. All on the TV, nothing sent.
 */
@Composable
fun PerformanceCheckScreen(viewModel: PerformanceCheckViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        LazyColumn(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 48.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SectionTitle("Performance check") }
            item {
                Text(
                    "Measures how fast this TV reads a large playlist and a large TV guide with the app's own readers, and what share of a refresh " +
                        "the reading is, against writing to the database. The playlist and guide are made up; your own are not touched. Nothing is sent anywhere.",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                )
            }
            item {
                Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PerformanceCheck.Size.entries.forEach { size ->
                        MagButton(
                            "${size.label}: ${"%,d".format(Locale.US, size.channels)} channels, ${"%,d".format(Locale.US, size.programmes)} programmes",
                            { viewModel.run(size) }, enabled = !s.running,
                        )
                    }
                }
            }
            if (s.running) item {
                // The spinner keeps the screen drawing, so the check also sees whether reading in the background stutters it.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LoadingSpinner(size = 36.dp)
                    Text(s.step.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                }
            }
            s.error?.let { item { Text("The check stopped: $it", color = MagColors.Live) } }
            s.report?.let { r -> reportItems(r) }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.reportItems(r: PerformanceCheck.Report) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            listOfNotNull(
                r.playlistParseShare?.let { "Reading is $it% of a playlist refresh; the rest is writing to the database." },
                r.guideParseShare?.let { "Reading is $it% of a guide refresh; the rest is writing to the database." },
            ).forEach { Text(it, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) }
        }
    }
    item { Text((r.device + r.inputs).joinToString(com.magstrem.core.model.MetaLine.GAP) { (k, v) -> "$k: $v" }, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
    item { StageRow(listOf("Stage", "Items", "Time", "Per second", "Peak heap", "GCs", "Frames (slow, worst)"), header = true) }
    items(listOf(r.idle) + r.stages, key = { it.name }) { st ->
        StageRow(
            listOf(
                st.name, "%,d".format(Locale.US, st.items), "%,d ms".format(Locale.US, st.millis), if (st.items > 0) "%,d".format(Locale.US, st.perSecond) else "–",
                "%.1f MB".format(Locale.US, st.peakHeapMb), st.gcCount?.let { c -> "$c" + (st.gcBlockingMs?.let { " ($it ms)" } ?: "") } ?: "?",
                "${st.frames} (${st.slowFrames}, ${"%.0f".format(Locale.US, st.worstFrameMs)} ms)",
            ),
        )
    }
    r.file?.let { f -> item { Text("Saved as ${f.absolutePath}", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) } }
}

@Composable
private fun StageRow(cells: List<String>, header: Boolean = false) {
    // Shares of the row, so all seven columns fit the TV's width whatever the density.
    val weights = listOf(2.3f, 0.9f, 1f, 1.1f, 1.1f, 0.9f, 1.8f)
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, c ->
            Text(
                c, Modifier.weight(weights[i]), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Medium),
                color = if (header) MagColors.TextSecondary else MagColors.TextPrimary,
            )
        }
    }
}
