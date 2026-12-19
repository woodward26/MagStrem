package com.magstrem.feature.epg

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.customtv.ChannelRecipe
import com.magstrem.core.data.customtv.CustomChannel
import com.magstrem.core.data.customtv.CustomTvRepository
import com.magstrem.core.data.customtv.OnCustomChannel
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.Tag
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.onBackKey
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.playback.Slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.util.Date

@Serializable data object CustomTvRoute

/** One of the viewer's channels with what is on and what follows (for the list and the detail pane). */
data class CustomChannelRow(val channel: CustomChannel, val now: OnCustomChannel?, val upcoming: List<Slot>)

data class CustomTvUi(
    val loading: Boolean = true,
    val rows: List<CustomChannelRow> = emptyList(),
    /** Genres in the viewer's film library, for a new channel. */
    val genres: List<String> = emptyList(),
    val creating: Boolean = false,
    val message: String? = null,
)

@dagger.hilt.android.lifecycle.HiltViewModel
class CustomTvViewModel @javax.inject.Inject constructor(
    private val repo: CustomTvRepository,
    private val library: com.magstrem.core.data.media.LibraryRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(CustomTvUi())
    val ui: StateFlow<CustomTvUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            repo.observe().collect { channels -> refresh(channels) }
        }
        // Programmes move on: refresh what is on each minute.
        viewModelScope.launch { while (true) { delay(60_000); refresh(_ui.value.rows.map { it.channel }) } }
        viewModelScope.launch {
            val genres = runCatching { library.getGenres(com.magstrem.core.model.VodContentType.MOVIE, max = 16) }.getOrDefault(emptyList())
            _ui.update { it.copy(genres = genres) }
        }
    }

    private suspend fun refresh(channels: List<CustomChannel>) {
        val now = System.currentTimeMillis()
        val rows = channels.map { ch ->
            val on = runCatching { repo.onNow(ch, now) }.getOrNull()
            val upcoming = if (on == null) emptyList() else runCatching { repo.schedule(ch, on.slot.stopMs, on.slot.stopMs + 6 * 3_600_000L).take(6) }.getOrDefault(emptyList())
            CustomChannelRow(ch, on, upcoming)
        }
        _ui.update { it.copy(loading = false, rows = rows) }
    }

    fun startCreating() = _ui.update { it.copy(creating = true, message = null) }
    fun cancelCreating() = _ui.update { it.copy(creating = false) }

    fun create(name: String, recipe: ChannelRecipe) = viewModelScope.launch {
        repo.create(name, recipe)
        _ui.update { it.copy(creating = false, message = "Channel created: it is already on air") }
    }

    fun delete(id: Long) = viewModelScope.launch { repo.delete(id) }
}

/**
 * "My channels": the viewer's own channels made from their film library. Each loops its films on a schedule that
 * started when it was made, so opening one lands mid-film, like live TV. A list on the left; what is on and what
 * follows on the right; OK plays it.
 */
@Composable
fun CustomTvScreen(onPlay: (Long) -> Unit, onBack: () -> Unit, viewModel: CustomTvViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Long?>(null) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(ui.loading, ui.creating) { if (!ui.loading && !ui.creating) firstFocus.requestWhenReady() }
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    Row(
        Modifier.fillMaxSize().background(MagColors.Background).padding(horizontal = com.magstrem.core.designsystem.Spacing.SafeHorizontal, vertical = 32.dp)
            .onBackKey { if (ui.creating) viewModel.cancelCreating() else onBack(); true },
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Column(Modifier.width(420.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("My channels", style = MaterialTheme.typography.headlineMedium)
            Text("Channels made from your library: films by genre or a word in the title, or a whole series (open the series and choose 24/7 channel). They play around the clock: tune in and it is already running.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            MagButton("New channel", viewModel::startCreating, Modifier.then(if (ui.rows.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.rows, key = { it.channel.id }) { row ->
                    MagFocusSurface(
                        onClick = { onPlay(row.channel.id) }, shape = RoundedCornerShape(4.dp), focusedScale = 1.02f,
                        modifier = Modifier.fillMaxWidth()
                            .then(if (row == ui.rows.first()) Modifier.focusRequester(firstFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) selected = row.channel.id },
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(row.channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(row.now?.let { "Now: ${it.item.displayTitle}" } ?: "Nothing to play", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (ui.creating) {
                NewChannelPanel(ui.genres, onCreate = viewModel::create, onCancel = viewModel::cancelCreating)
            } else {
                val row = ui.rows.firstOrNull { it.channel.id == selected } ?: ui.rows.firstOrNull()
                if (row != null) ChannelDetail(row, fmt, onPlay = { onPlay(row.channel.id) }, onDelete = { viewModel.delete(row.channel.id) })
                else if (!ui.loading) Text("No channels yet. Choose New channel and pick a genre or a word.", style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary)
            }
            ui.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.Success, modifier = Modifier.align(Alignment.BottomStart)) }
        }
    }
}

@Composable
private fun ChannelDetail(row: CustomChannelRow, fmt: DateFormat, onPlay: () -> Unit, onDelete: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Tag(row.channel.recipe.summary)
            Text(row.channel.name, style = MaterialTheme.typography.headlineSmall)
            val now = row.now
            if (now == null) {
                Text("Nothing in your library matches this channel right now.", color = MagColors.TextSecondary)
            } else {
                Text("On now", style = MaterialTheme.typography.labelLarge, color = MagColors.Sky)
                Text(now.item.displayTitle, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val total = (now.slot.stopMs - now.slot.startMs).coerceAtLeast(1)
                val progress = (now.offsetMs.toFloat() / total).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(MagColors.VeilLine)) {
                    Box(Modifier.fillMaxWidth(progress).height(4.dp).background(MagColors.Sky))
                }
                Text(
                    "${fmt.format(Date(now.slot.startMs))} – ${fmt.format(Date(now.slot.stopMs))}" + if (now.slot.entry.estimated) "\u2003approximate" else "",
                    style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary,
                )
            }
            if (row.upcoming.isNotEmpty()) {
                Text("Coming up", style = MaterialTheme.typography.labelLarge, color = MagColors.Sky, modifier = Modifier.padding(top = 6.dp))
                row.upcoming.forEach { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(fmt.format(Date(s.startMs)), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.width(90.dp))
                        Text(s.entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(Modifier.tvRowGroup().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MagButton("Watch", onPlay, enabled = row.now != null)
                MagButton("Delete channel", onDelete)
            }
        }
    }
}

@Composable
private fun NewChannelPanel(genres: List<String>, onCreate: (String, ChannelRecipe) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New channel", style = MaterialTheme.typography.headlineSmall)
            TvTextField(name, { name = it }, "Name (optional)", Modifier.fillMaxWidth().focusRequester(first), placeholder = "Horror nights", onScreenKeyboard = true)
            if (genres.isNotEmpty()) {
                Text("A genre", style = MaterialTheme.typography.labelLarge, color = MagColors.Sky)
                // Genres from the viewer's own films, a few per row.
                genres.chunked(4).forEach { line ->
                    Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        line.forEach { g -> MagButton(g, { onCreate(name, ChannelRecipe.Genre(g)) }, compact = true) }
                    }
                }
            } else {
                Text("No genres in your film library yet (they come from the sources' listings).", color = MagColors.TextSecondary)
            }
            Text("Or a word in the title", style = MaterialTheme.typography.labelLarge, color = MagColors.Sky)
            TvTextField(word, { word = it }, "Word", Modifier.fillMaxWidth(), placeholder = "Christmas", onScreenKeyboard = true)
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MagButton("Create from word", { onCreate(name, ChannelRecipe.Keyword(word)) }, enabled = word.isNotBlank())
                MagButton("Cancel", onCancel)
            }
        }
    }
}
