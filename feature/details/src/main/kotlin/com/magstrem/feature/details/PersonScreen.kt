package com.magstrem.feature.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.PosterCard
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.posterRef
import com.magstrem.core.model.MetadataTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data class PersonRoute(val personId: Long, val name: String)

fun NavGraphBuilder.personScreen(onSearch: (String) -> Unit) {
    composable<PersonRoute> { PersonScreen(onSearch) }
}

@HiltViewModel
class PersonViewModel @Inject constructor(savedState: SavedStateHandle, metadata: MetadataRepository) : ViewModel() {
    val name: String = savedState.get<String>("name").orEmpty()
    /** Null while loading. */
    private val _titles = MutableStateFlow<List<MetadataTitle>?>(null)
    val titles: StateFlow<List<MetadataTitle>?> = _titles.asStateFlow()
    /** The title last selected, so coming back lands on it. */
    var lastSelected: Int = 0

    init {
        val id = savedState.get<Long>("personId")
        viewModelScope.launch { _titles.value = if (id == null) emptyList() else metadata.personCredits(id) }
    }
}

/**
 * A person's films and series, from TMDB (with the viewer's own key). Titles are not necessarily in the
 * viewer's sources: selecting one searches for it there, as "Similar titles" does. Back returns to the
 * title page; coming back from a search lands on the title selected.
 */
@Composable
fun PersonScreen(onSearch: (String) -> Unit, viewModel: PersonViewModel = hiltViewModel()) {
    val titles by viewModel.titles.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(titles != null) { if (!titles.isNullOrEmpty()) focus.requestWhenReady() }
    AmbientBackground {
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 30.dp, top = 30.dp)) {
            Text(viewModel.name, style = MaterialTheme.typography.displaySmall)
            Text("Films and series · select one to look for it in your sources", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 14.dp))
            val list = titles
            when {
                list == null -> LoadingSpinner(Modifier.align(Alignment.CenterHorizontally).padding(top = 60.dp))
                list.isEmpty() -> StateMessage("Nothing found", "TMDB has no titles for this person, or no TMDB key is set (Sources & settings → Metadata).")
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(124.dp),
                    contentPadding = PaddingValues(bottom = 30.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(list, key = { _, t -> "${t.isTv}${t.tmdbId}" }, contentType = { _, _ -> "poster" }) { i, t ->
                        PosterCard(
                            t.title, t.posterUrl, onClick = { viewModel.lastSelected = i; onSearch(t.title) },
                            subtitle = listOfNotNull(t.year?.toString(), "Series".takeIf { t.isTv }).joinToString(" · "), width = 124.dp, art = t.posterRef(),
                            modifier = if (i == viewModel.lastSelected.coerceAtMost(list.lastIndex)) Modifier.focusRequester(focus) else Modifier,
                        )
                    }
                }
            }
        }
    }
}
