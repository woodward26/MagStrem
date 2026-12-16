package com.magstrem.feature.epg

import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.Channel
import com.magstrem.core.model.EpgChannelOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AssignUiState(
    val channel: Channel? = null,
    val query: String = "",
    val results: List<EpgChannelOption> = emptyList(),
    val done: Boolean = false,
)

@HiltViewModel
class AssignGuideViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(AssignUiState())
    val state: StateFlow<AssignUiState> = _state.asStateFlow()
    private val query = MutableStateFlow("")

    init {
        val id = savedState.get<Long>("channelId") ?: -1
        viewModelScope.launch {
            val ch = channels.channel(id)
            _state.update { it.copy(channel = ch) }
            // Seed the search with the channel name minus decorations.
            ch?.name?.substringAfter(':')?.trim()?.split(' ')?.firstOrNull()?.let(::setQuery)
        }
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            query.debounce(300).collect { q ->
                val results = if (q.length < 2) emptyList() else runCatching { epg.searchGuideChannels(q) }.getOrDefault(emptyList())
                _state.update { it.copy(results = results) }
            }
        }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
    }

    fun assign(option: EpgChannelOption) = viewModelScope.launch {
        val ch = _state.value.channel ?: return@launch
        epg.assignManual(ch.playlistId, ch.remoteId, option)
        _state.update { it.copy(done = true) }
    }

    fun unlink() = viewModelScope.launch {
        val ch = _state.value.channel ?: return@launch
        epg.reject(ch.playlistId, ch.remoteId)
        _state.update { it.copy(done = true) }
    }
}

@Composable
fun AssignGuideScreen(onDone: () -> Unit, viewModel: AssignGuideViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onDone() }
    AmbientBackground {
        Column(Modifier.fillMaxSize().padding(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                s.channel?.let { ChannelLogo(it.logoUrl, it.name, size = 64.dp) }
                Column {
                    Text("Choose guide for ${s.channel?.name.orEmpty()}", style = MaterialTheme.typography.headlineMedium)
                    Text("Your choice is kept when playlists and guides refresh.", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary)
                }
            }
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.query, viewModel::setQuery, "Search guide channels", Modifier.width(620.dp))
                if (s.channel?.epgChannelId != null) MagButton("Remove guide link", { viewModel.unlink() }, Modifier.padding(top = 26.dp))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (s.results.isEmpty() && s.query.length >= 2) item { Text("No guide channels match \"${s.query}\".", color = MagColors.TextSecondary) }
                items(s.results, key = { "${it.sourceId}:${it.xmltvId}" }) { o ->
                    ListItem(
                        selected = o.xmltvId == s.channel?.epgChannelId,
                        onClick = { viewModel.assign(o) },
                        headlineContent = { Text(o.name) },
                        supportingContent = { Text(o.xmltvId) },
                        leadingContent = { ChannelLogo(o.iconUrl, o.name, size = 40.dp) },
                    )
                }
            }
        }
    }
}
