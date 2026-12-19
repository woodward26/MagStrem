package com.magstrem.feature.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.magstrem.core.data.people.DiscoveryRepository
import com.magstrem.core.data.people.GenreProfile
import com.magstrem.core.data.people.ProfileTitle
import com.magstrem.core.data.people.StudioProfile
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.CinematicProfileLayout
import com.magstrem.core.designsystem.MediaPosterCard
import com.magstrem.core.designsystem.ProfileHero
import com.magstrem.core.designsystem.ProfileInfoCard
import com.magstrem.core.designsystem.ProfileLoading
import com.magstrem.core.designsystem.ProfileTextCard
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.profileHeading
import com.magstrem.core.designsystem.profileRow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.model.MediaItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject
import com.magstrem.core.model.metaLine

@Serializable data class StudioRoute(val studioId: Long, val name: String)
@Serializable data class GenreRoute(val genreId: Long, val name: String)

fun NavGraphBuilder.discoveryScreens(onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit) {
    composable<StudioRoute> { StudioScreen(onOpen, onSearch) }
    composable<GenreRoute> { GenreScreen(onOpen, onSearch) }
}

@HiltViewModel
class StudioViewModel @Inject constructor(savedState: SavedStateHandle, private val repo: DiscoveryRepository) : ViewModel() {
    val name: String = savedState.get<String>("name").orEmpty()
    private val _state = MutableStateFlow(ProfileLoad<StudioProfile>())
    val state: StateFlow<ProfileLoad<StudioProfile>> = _state.asStateFlow()
    var lastFocusedKey: String? = null

    private val id = savedState.get<Long>("studioId") ?: 0L

    init { retry() }

    fun retry() {
        _state.value = ProfileLoad()
        viewModelScope.launch { _state.value = loadProfile(repo::hasTmdbKey) { repo.studio(id, name) } }
    }
}

@HiltViewModel
class GenreViewModel @Inject constructor(savedState: SavedStateHandle, private val repo: DiscoveryRepository) : ViewModel() {
    val name: String = savedState.get<String>("name").orEmpty()
    private val _state = MutableStateFlow(ProfileLoad<GenreProfile>())
    val state: StateFlow<ProfileLoad<GenreProfile>> = _state.asStateFlow()
    var lastFocusedKey: String? = null

    private val id = savedState.get<Long>("genreId") ?: 0L

    init { retry() }

    fun retry() {
        _state.value = ProfileLoad()
        viewModelScope.launch { _state.value = loadProfile(repo::hasTmdbKey) { repo.genre(id, name) } }
    }
}

/** A studio's page: TMDB's company details and its most popular films and series, with the viewer's copies marked. */
@Composable
fun StudioScreen(onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit, viewModel: StudioViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val p = s.value
    when {
        s.loading -> ProfileLoading()
        p == null -> ProfileUnavailable(viewModel.name, s, viewModel::retry)
        else -> {
            val tabs = remember(p) { listOfNotNull("Overview", "Films".takeIf { p.films.isNotEmpty() }, "Series".takeIf { p.series.isNotEmpty() }) }
            val focus = rememberProfileFocus(viewModel.lastFocusedKey)
            ProfileGrid(
                hero = ProfileHero(p.name, listOfNotNull("Studio", p.headquarters ?: p.country).metaLine(), logoUrl = p.logoUrl),
                tabs = tabs, focus = focus,
            ) { tab ->
                val open = { k: String, t: ProfileTitle -> viewModel.lastFocusedKey = k; t.match?.let { onOpen(it.item) } ?: onSearch(t.title.title) }
                when (tabs[tab]) {
                    "Overview" -> {
                        val lines = listOf("Headquarters" to p.headquarters, "Country" to p.country, "Part of" to p.parent)
                        if (lines.any { it.second != null } || p.description != null) profileRow("about", "about") {
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                if (lines.any { it.second != null }) ProfileInfoCard(lines, Modifier.width(420.dp))
                                p.description?.let { d -> ProfileTextCard("About", d, focus.expanded, { focus.expanded = !focus.expanded }, Modifier.weight(1f)) }
                            }
                        }
                        val mine = (p.films + p.series).filter { it.match != null }
                        titleSection("lib", "In your library", mine, focus, open)
                        titleSection("pop", "Popular", (p.films + p.series).sortedByDescending { it.match != null }.take(18), focus, open)
                    }
                    "Films" -> titleSection("films", null, p.films, focus, open)
                    else -> titleSection("series", null, p.series, focus, open)
                }
            }
        }
    }
}

/** A film genre's page: the viewer's own films in it first, then TMDB's most popular. */
@Composable
fun GenreScreen(onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit, viewModel: GenreViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val p = s.value
    when {
        s.loading -> ProfileLoading()
        p == null -> AmbientBackground {
            if (s.noKey) StateMessage("Nothing in ${viewModel.name}", "No films in your library are filed under it. Add a TMDB key in Settings → API keys to see popular ones too.")
            else StateMessage(
                "Nothing in ${viewModel.name}", "No films in your library are filed under it, and TMDB returned none (or the connection failed).",
                actionLabel = "Retry", onAction = viewModel::retry,
            )
        }
        else -> {
            val tabs = remember(p) { listOfNotNull("In your library".takeIf { p.library.isNotEmpty() }, "Popular".takeIf { p.popular.isNotEmpty() }) }
            val focus = rememberProfileFocus(viewModel.lastFocusedKey)
            ProfileGrid(
                hero = ProfileHero(p.name, listOfNotNull("Genre", "${p.library.size} in your library".takeIf { p.library.isNotEmpty() }).metaLine(), backdropUrl = p.library.firstNotNullOfOrNull { it.backdropUrl }),
                tabs = tabs, focus = focus,
            ) { tab ->
                val record = { k: String -> viewModel.lastFocusedKey = k }
                if (tabs[tab] == "In your library") {
                    itemsIndexed(p.library, key = { _, m -> "mine:" + m.key.encode() }, contentType = { _, _ -> "poster" }) { i, m ->
                        val k = "mine:" + m.key.encode()
                        MediaPosterCard(
                            m.title, m.posterUrl, onClick = { record(k); onOpen(m) }, modifier = focus.modifierFor(k, i == 0),
                            meta = m.year?.toString(), rating = m.serverRating?.takeIf { it > 0 }, libraryCopies = 1, width = 124.dp,
                        )
                    }
                } else {
                    titleSection("pop", null, p.popular, focus) { k, t -> record(k); t.match?.let { onOpen(it.item) } ?: onSearch(t.title.title) }
                }
            }
        }
    }
}

/** Focus for a profile grid: where to land first (the tabs, or the first card when there are none) and on return. */
internal class ProfileFocus(val lastKey: String?) {
    val tabs = FocusRequester()
    val first = FocusRequester()
    val restore = FocusRequester()
    var hasTabs = false
    var expanded by androidx.compose.runtime.mutableStateOf(false)

    fun modifierFor(key: String, isFirst: Boolean): Modifier = when {
        key == lastKey -> Modifier.focusRequester(restore)
        isFirst && !hasTabs -> Modifier.focusRequester(first)
        else -> Modifier
    }
}

@Composable
internal fun rememberProfileFocus(lastKey: String?): ProfileFocus = remember { ProfileFocus(lastKey) }

@Composable
private fun ProfileGrid(hero: ProfileHero, tabs: List<String>, focus: ProfileFocus, content: LazyGridScope.(Int) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    focus.hasTabs = tabs.size > 1
    LaunchedEffect(Unit) {
        val restored = focus.lastKey != null && focus.restore.requestWhenReady(frames = 10)
        if (!restored) (if (focus.hasTabs) focus.tabs else focus.first).requestWhenReady()
    }
    CinematicProfileLayout(
        hero = hero, tabs = tabs, selectedTab = tab.coerceAtMost(tabs.lastIndex), onTab = { tab = it },
        gridState = rememberLazyGridState(), tabFocus = focus.tabs,
    ) { content(tab.coerceAtMost(tabs.lastIndex)) }
}

private fun LazyGridScope.titleSection(prefix: String, heading: String?, titles: List<ProfileTitle>, focus: ProfileFocus, open: (String, ProfileTitle) -> Unit) {
    if (titles.isEmpty()) return
    heading?.let { profileHeading("$prefix-h", it) }
    itemsIndexed(titles, key = { _, t -> "$prefix:" + t.key }, contentType = { _, _ -> "poster" }) { i, t ->
        val k = "$prefix:" + t.key
        MediaPosterCard(
            t.title.title, t.title.posterUrl, onClick = { open(k, t) }, modifier = focus.modifierFor(k, i == 0),
            meta = listOfNotNull(t.title.year?.toString(), if (t.title.isTv) "Series" else "Film").metaLine(),
            libraryCopies = t.match?.copies ?: 0, width = 124.dp,
        )
    }
}
