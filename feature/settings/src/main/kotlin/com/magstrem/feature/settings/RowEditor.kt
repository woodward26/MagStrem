package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.RowPlan
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.CustomRow
import com.magstrem.core.model.RowLayout
import com.magstrem.core.model.VodContentType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** Rows of one on-demand tab ([type] MOVIE or SERIES): order, show/hide, merge catalog rows. */
@Serializable data class RowEditorRoute(val type: String)

/** One row as the editor lists it. [catalog]: an add-on catalog row (can be merged); [custom]: a merged row. */
data class RowEntry(val id: String, val title: String, val note: String?, val hidden: Boolean, val catalog: Boolean, val custom: Boolean)

data class RowEditorState(
    val type: VodContentType = VodContentType.MOVIE,
    val loading: Boolean = true,
    val entries: List<RowEntry> = emptyList(),
    /** Catalog rows picked for a merge. */
    val selected: List<String> = emptyList(),
    /** Naming a merge: the name being typed, or null when not naming. */
    val naming: String? = null,
    val message: String? = null,
)

@HiltViewModel
class RowEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val settings: SettingsRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    private val type = VodContentType.entries.firstOrNull { it.name == savedState.get<String>("type") } ?: VodContentType.MOVIE
    private val catalogue = MutableStateFlow<List<LibraryRepository.RowInfo>?>(null)
    private val local = MutableStateFlow(RowEditorState(type))

    val state: StateFlow<RowEditorState> = combine(
        catalogue, settings.rowOrder(type), settings.customRows, settings.hiddenRows, local,
    ) { cat, order, custom, hidden, l ->
        if (cat == null) return@combine l.copy(loading = true)
        l.copy(loading = false, entries = entries(cat, RowLayout(order, custom), hidden))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RowEditorState(type))

    init { reload() }

    fun reload() { viewModelScope.launch { catalogue.value = runCatching { library.rowCatalogue(type) }.getOrDefault(emptyList()) } }

    private fun entries(cat: List<LibraryRepository.RowInfo>, layout: RowLayout, hidden: Set<String>): List<RowEntry> {
        val byId = cat.associateBy { it.id }
        return RowPlan.plan(cat.map { it.id }, layout, type).map { slot ->
            val c = slot.custom
            if (c != null) RowEntry(c.id, c.title, "Merged: " + slot.members.mapNotNull { byId[it]?.title }.joinToString(", "), c.id in hidden, catalog = false, custom = true)
            else byId.getValue(slot.id).let { r -> RowEntry(r.id, r.title, r.addon?.let { "From $it" }, r.id in hidden, r.isCatalog, custom = false) }
        }
    }

    /** Moves a row up (-1) or down (+1); the order saved is the whole list as shown. */
    fun move(id: String, delta: Int) {
        val ids = state.value.entries.map { it.id }
        viewModelScope.launch { settings.setRowOrder(type, RowLayout.move(ids, id, delta)) }
    }

    fun toggleHidden(id: String) {
        val hidden = state.value.entries.firstOrNull { it.id == id }?.hidden ?: return
        viewModelScope.launch { settings.setRowHidden(id, !hidden) }
    }

    fun toggleSelected(id: String) = local.update { s -> s.copy(selected = if (id in s.selected) s.selected - id else s.selected + id, message = null) }

    /** Merge needs two or more catalog rows; the name starts as their names joined. */
    fun startMerge() {
        val s = state.value
        if (s.selected.size < 2) { local.update { it.copy(message = "Pick two or more add-on rows to merge") }; return }
        val names = s.entries.filter { it.id in s.selected }.joinToString(" + ") { it.title }
        local.update { it.copy(naming = CustomRow.clean(names), message = null) }
    }

    fun rename(text: String) = local.update { it.copy(naming = text) }

    fun cancelMerge() = local.update { it.copy(naming = null) }

    fun confirmMerge() {
        val s = state.value
        val name = CustomRow.clean(s.naming.orEmpty())
        if (name.isEmpty()) { local.update { it.copy(message = "Give the row a name") }; return }
        val members = s.entries.map { it.id }.filter { it in s.selected }
        viewModelScope.launch {
            val existing = settings.customRows.first()
            val row = CustomRow(CustomRow.nextId(existing), type, name, members)
            settings.setCustomRows(existing + row)
            // A hand-made order lists the members: the merged row takes the first one's place.
            val order = settings.rowOrder(type).first()
            if (order.isNotEmpty()) settings.setRowOrder(type, order.map { if (it == members.first()) row.id else it }.filterNot { it in members })
            local.update { it.copy(selected = emptyList(), naming = null, message = "Made \"$name\" from ${members.size} rows") }
        }
    }

    /** Splits a merged row back into its catalog rows (in its place, when the order is hand-made). */
    fun unmerge(id: String) {
        viewModelScope.launch {
            val existing = settings.customRows.first()
            val row = existing.firstOrNull { it.id == id } ?: return@launch
            settings.setCustomRows(existing - row)
            val order = settings.rowOrder(type).first()
            if (id in order) settings.setRowOrder(type, order.flatMap { if (it == id) row.members else listOf(it) })
            settings.setRowHidden(id, false)
        }
    }

    fun resetOrder() { viewModelScope.launch { settings.setRowOrder(type, emptyList()) } }
}

@Composable
fun RowEditorScreen(viewModel: RowEditorViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val tab = if (s.type == VodContentType.SERIES) "TV Shows" else "Movies"
    AmbientBackground {
        LazyColumn(contentPadding = PaddingValues(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(Modifier.padding(bottom = 6.dp)) {
                    Text("Rows on $tab", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "Move rows up or down, hide the ones you don't want, or pick two or more add-on rows and merge them into one row with your own name.",
                        style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
                    )
                }
            }
            item {
                Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MagButton("Merge selected (${s.selected.size})", viewModel::startMerge, enabled = s.naming == null)
                    MagButton("Reset order", viewModel::resetOrder)
                    s.message?.let { Text(it, color = MagColors.TextSecondary) }
                }
            }
            s.naming?.let { name ->
                item(key = "naming") {
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                            TvTextField(name, viewModel::rename, "Name of the merged row", Modifier.width(520.dp), imeAction = ImeAction.Done, onImeAction = viewModel::confirmMerge)
                            MagButton("Create row", viewModel::confirmMerge)
                            MagButton("Cancel", viewModel::cancelMerge)
                        }
                    }
                }
            }
            if (s.loading) item { LoadingSpinner(Modifier.padding(top = 20.dp)) }
            items(s.entries, key = { it.id }) { e ->
                GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                    Row(Modifier.tvRowGroup(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = MaterialTheme.typography.titleMedium, color = if (e.hidden) MagColors.Mute else MagColors.TextPrimary)
                            e.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
                        }
                        MagButton("Up", { viewModel.move(e.id, -1) }, compact = true)
                        MagButton("Down", { viewModel.move(e.id, 1) }, compact = true)
                        MagButton(if (e.hidden) "Hidden" else "Shown", { viewModel.toggleHidden(e.id) }, compact = true)
                        if (e.catalog) MagButton(if (e.id in s.selected) "Selected" else "Select", { viewModel.toggleSelected(e.id) }, compact = true)
                        if (e.custom) MagButton("Unmerge", { viewModel.unmerge(e.id) }, compact = true)
                    }
                }
            }
        }
    }
}
