package com.magstrem.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.ChannelRepository
import com.magstrem.core.data.EpgRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.Channel
import com.magstrem.core.model.ProgrammeHit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@Serializable data object SearchRoute

fun NavGraphBuilder.searchScreen(onPlay: (Long) -> Unit) {
    composable<SearchRoute> { SearchScreen(onPlay) }
}

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    val channels: List<Channel> = emptyList(),
    val programmes: List<ProgrammeHit> = emptyList(),
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private val query = MutableStateFlow("")

    init {
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            // collectLatest cancels a running search when the user keeps typing.
            query.debounce(350).collectLatest { q ->
                if (q.trim().length < 2) {
                    _state.update { it.copy(searching = false, channels = emptyList(), programmes = emptyList()) }
                    return@collectLatest
                }
                _state.update { it.copy(searching = true) }
                val ch = runCatching { channels.search(q) }.getOrDefault(emptyList())
                val pr = runCatching { epg.searchProgrammes(q) }.getOrDefault(emptyList())
                _state.update { it.copy(searching = false, channels = ch, programmes = pr) }
            }
        }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
    }
}

@Composable
fun SearchScreen(onPlay: (Long) -> Unit, viewModel: SearchViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val fieldFocus = remember { FocusRequester() }
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val dayFmt = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
    AmbientBackground {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TvTextField(
                        s.query, viewModel::setQuery, "Search channels and programmes",
                        Modifier.width(720.dp).focusRequester(fieldFocus), placeholder = "e.g. news, premier league", imeAction = ImeAction.Search,
                    )
                    if (s.searching) LoadingSpinner(size = 28.dp)
                }
            }
            if (s.query.trim().length >= 2 && !s.searching && s.channels.isEmpty() && s.programmes.isEmpty()) {
                item { Text("Nothing found for \"${s.query.trim()}\".", color = MagColors.TextSecondary, style = MaterialTheme.typography.bodyLarge) }
            }
            if (s.channels.isNotEmpty()) {
                item { SectionTitle("Channels (${s.channels.size})", Modifier.padding(top = 16.dp)) }
                items(s.channels, key = { "c${it.id}" }) { c ->
                    ResultRow(onClick = { onPlay(c.id) }) {
                        Text(c.number.toString(), Modifier.width(64.dp), color = MagColors.TextSecondary)
                        ChannelLogo(c.logoUrl, c.name, size = 44.dp)
                        Text(c.name, Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        c.categoryName?.let { Badge(it) }
                    }
                }
            }
            if (s.programmes.isNotEmpty()) {
                item { SectionTitle("Programmes (${s.programmes.size})", Modifier.padding(top = 16.dp)) }
                items(s.programmes, key = { "p${it.channelId}:${it.programme.startMillis}" }) { hit ->
                    val p = hit.programme
                    val airing = p.isAiringAt(System.currentTimeMillis())
                    ResultRow(onClick = { onPlay(hit.channelId) }) {
                        ChannelLogo(hit.logoUrl, hit.channelName, size = 44.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${hit.channelName} · ${dayFmt.format(Date(p.startMillis))} ${fmt.format(Date(p.startMillis))}–${fmt.format(Date(p.stopMillis))}",
                                style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                            )
                        }
                        if (airing) Badge("On now", color = MagColors.Live)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    MagFocusSurface(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}
