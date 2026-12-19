package com.magstrem.feature.details

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.data.people.FilmographyFilter
import com.magstrem.core.data.people.FilmographyItem
import com.magstrem.core.data.people.FilmographySort
import com.magstrem.core.data.people.PersonProfile
import com.magstrem.core.data.people.PersonRepository
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.CinematicProfileLayout
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MediaListRow
import com.magstrem.core.designsystem.MediaPosterCard
import com.magstrem.core.designsystem.ProfileHero
import com.magstrem.core.designsystem.ProfileInfoCard
import com.magstrem.core.designsystem.ProfileLoading
import com.magstrem.core.designsystem.ProfileTextCard
import com.magstrem.core.designsystem.QrCode
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.profileHeading
import com.magstrem.core.designsystem.profileRow
import com.magstrem.core.designsystem.requestWhenReady
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.MediaItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import com.magstrem.core.model.metaLine

@Serializable data class PersonRoute(val personId: Long, val name: String)

fun NavGraphBuilder.personScreen(onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit) {
    composable<PersonRoute> { PersonScreen(onOpen, onSearch) }
}

/**
 * A screen's load: [loading] until the first answer, then [value] (null when there is nothing to show). [noKey] tells
 * an empty answer because no TMDB key is set apart from one where TMDB was asked and gave nothing (no page, or the
 * request failed), so the screen never shows a failure as "nothing here".
 */
data class ProfileLoad<T>(val loading: Boolean = true, val value: T? = null, val noKey: Boolean = false)

/** Loads [fetch] into a [ProfileLoad]; [hasKey] is only asked when the answer is empty. */
internal suspend fun <T> loadProfile(hasKey: suspend () -> Boolean, fetch: suspend () -> T?): ProfileLoad<T> {
    val value = fetch()
    return ProfileLoad(false, value, noKey = value == null && !hasKey())
}

/** The empty or failed state of a profile screen: says which it is and what to do next. */
@Composable
internal fun ProfileUnavailable(what: String, load: ProfileLoad<*>, onRetry: () -> Unit) {
    AmbientBackground {
        if (load.noKey) StateMessage("$what needs a TMDB key", "Add one in Settings → API keys, then open this page again.")
        else StateMessage(
            "Couldn't load $what",
            "TMDB returned nothing for it. It may not be listed there, or the connection failed.",
            actionLabel = "Retry", onAction = onRetry,
        )
    }
}

@HiltViewModel
class PersonViewModel @Inject constructor(savedState: SavedStateHandle, private val people: PersonRepository) : ViewModel() {
    val personId: Long = savedState.get<Long>("personId") ?: 0L
    val name: String = savedState.get<String>("name").orEmpty()
    private val _state = MutableStateFlow(ProfileLoad<PersonProfile>())
    val state: StateFlow<ProfileLoad<PersonProfile>> = _state.asStateFlow()
    val following: StateFlow<Boolean> = people.isFollowing(personId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The title last opened, so Back from it lands on it again. */
    var lastFocusedKey: String? = null

    init { retry() }

    fun retry() {
        _state.value = ProfileLoad()
        viewModelScope.launch { _state.value = loadProfile(people::hasTmdbKey) { people.profile(personId) } }
    }

    fun toggleFollow() {
        val p = _state.value.value ?: return
        viewModelScope.launch { people.setFollowing(p, !following.value) }
    }
}

/**
 * An actor's or crew member's profile (TMDB, with the viewer's key): who they are, every title they worked on, and
 * which of those the viewer's sources have. Titles in the library open their page; others are looked up in the
 * sources with search, as before. Follow keeps them in a local list; Share shows their TMDB page as a QR code.
 */
@Composable
fun PersonScreen(onOpen: (MediaItem) -> Unit, onSearch: (String) -> Unit, viewModel: PersonViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val following by viewModel.following.collectAsStateWithLifecycle()
    val p = s.value
    when {
        s.loading -> ProfileLoading()
        p == null -> ProfileUnavailable("${viewModel.name}'s profile", s, viewModel::retry)
        else -> ActorProfile(p, following, viewModel::toggleFollow, viewModel, onOpen, onSearch)
    }
}

private const val TAB_OVERVIEW = "Overview"
private const val TAB_FILMOGRAPHY = "Filmography"
private const val TAB_MEDIA = "Photos"

@Composable
private fun ActorProfile(
    p: PersonProfile,
    following: Boolean,
    onFollow: () -> Unit,
    viewModel: PersonViewModel,
    onOpen: (MediaItem) -> Unit,
    onSearch: (String) -> Unit,
) {
    val tabs = remember(p) { listOfNotNull(TAB_OVERVIEW, TAB_FILMOGRAPHY, TAB_MEDIA.takeIf { p.images.isNotEmpty() }) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf(FilmographyFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(FilmographySort.POPULAR) }
    var asList by rememberSaveable { mutableStateOf(false) }
    var bioOpen by rememberSaveable { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    val followFocus = remember { FocusRequester() }
    val restoreFocus = remember { FocusRequester() }

    // Back from a title lands on it; a first visit starts on Follow.
    LaunchedEffect(Unit) {
        val restored = viewModel.lastFocusedKey != null && restoreFocus.requestWhenReady(frames = 10)
        if (!restored) followFocus.requestWhenReady()
    }
    val open: (String, FilmographyItem) -> Unit = { focusKey, item ->
        viewModel.lastFocusedKey = focusKey
        item.match?.let { onOpen(it.item) } ?: onSearch(item.title)
    }
    val focusFor: (String) -> Modifier = { k -> if (k == viewModel.lastFocusedKey) Modifier.focusRequester(restoreFocus) else Modifier }

    val department = p.knownForDepartment ?: p.departments.firstOrNull()
    val inLibrary = remember(p) { p.filmography.count { it.inLibrary } }
    CinematicProfileLayout(
        hero = ProfileHero(
            title = p.name,
            subtitle = listOfNotNull(department?.let(::departmentLabel), "${p.filmography.size} titles", "$inLibrary in your library".takeIf { inLibrary > 0 }).metaLine(),
            backdropUrl = p.heroBackdrop,
            portraitUrl = p.profileUrl,
        ),
        tabs = tabs,
        selectedTab = tab.coerceAtMost(tabs.lastIndex),
        onTab = { tab = it },
        gridState = grid,
        actions = {
            MagButton(if (following) "Following" else "Follow", onFollow, Modifier.focusRequester(followFocus), icon = if (following) MagIcons.Heart else MagIcons.Star)
            MagButton("Share", { sharing = true }, icon = MagIcons.Globe)
        },
    ) {
        when (tabs[tab.coerceAtMost(tabs.lastIndex)]) {
            TAB_OVERVIEW -> overview(p, bioOpen, { bioOpen = !bioOpen }, inLibrary, open, focusFor)
            TAB_FILMOGRAPHY -> filmography(p, filter, { filter = it }, sort, { sort = it }, asList, { asList = it }, open, focusFor)
            TAB_MEDIA -> photos(p, onPhoto = { photo = it })
        }
    }
    if (sharing) ShareDialog(p.name, "https://www.themoviedb.org/person/${p.id}") { sharing = false }
    photo?.let { url -> PhotoDialog(url) { photo = null } }
}

private fun LazyGridScope.overview(
    p: PersonProfile,
    bioOpen: Boolean,
    onBio: () -> Unit,
    inLibrary: Int,
    open: (String, FilmographyItem) -> Unit,
    focusFor: (String) -> Modifier,
) {
    profileRow("about", "about") {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            ProfileInfoCard(
                listOf(
                    "Known for" to p.knownForDepartment?.let(::departmentLabel),
                    "Born" to bornLine(p.birthday, p.deathday),
                    "Died" to p.deathday?.let(::dateLabel),
                    "Birthplace" to p.placeOfBirth,
                    "Credits" to "${p.filmography.size} titles" + if (inLibrary > 0) "\u2003$inLibrary in your library" else "",
                ),
                Modifier.width(420.dp),
            )
            p.biography?.takeIf { it.isNotBlank() }?.let { bio -> ProfileTextCard("Biography", bio, bioOpen, onBio, Modifier.weight(1f)) }
        }
    }
    val known = p.knownFor
    if (known.isNotEmpty()) {
        profileHeading("known-h", "Known for")
        items(known, key = { "known:" + it.key }, contentType = { "poster" }) { i -> FilmCard(i, "known:" + i.key, open, focusFor) }
    }
    val mine = p.filmography.filter { it.inLibrary }.take(24)
    if (mine.isNotEmpty()) {
        profileHeading("lib-h", "In your library", note = "${mine.size} ready to play")
        items(mine, key = { "lib:" + it.key }, contentType = { "poster" }) { i -> FilmCard(i, "lib:" + i.key, open, focusFor) }
    }
}

private fun LazyGridScope.filmography(
    p: PersonProfile,
    filter: FilmographyFilter,
    onFilter: (FilmographyFilter) -> Unit,
    sort: FilmographySort,
    onSort: (FilmographySort) -> Unit,
    asList: Boolean,
    onList: (Boolean) -> Unit,
    open: (String, FilmographyItem) -> Unit,
    focusFor: (String) -> Modifier,
) {
    val filters = PersonRepository.filters(p.filmography)
    val shown = PersonRepository.sorted(p.filmography.filter(filter::accepts), sort)
    profileRow("film-bar", "bar") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f).tvRowGroup().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                filters.forEach { f -> MagChip(f.label, f == filter, { onFilter(f) }) }
            }
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val next = FilmographySort.entries[(sort.ordinal + 1) % FilmographySort.entries.size]
                MagButton("Sort: ${sort.label}", { onSort(next) }, compact = true)
                MagButton(if (asList) "Grid" else "List", { onList(!asList) }, compact = true)
            }
        }
    }
    if (shown.isEmpty()) {
        profileRow("film-empty", "empty") { StateMessage("Nothing here", "No titles match ${filter.label}.") }
        return
    }
    if (asList) {
        shown.forEach { i ->
            profileRow("row:" + i.key, "listrow") {
                MediaListRow(
                    i.title, i.posterUrl, onClick = { open("row:" + i.key, i) }, modifier = focusFor("row:" + i.key),
                    meta = metaLine(i), role = i.roles.joinToString(", ").ifBlank { null }, rating = i.rating?.takeIf { it > 0 }, libraryCopies = i.match?.copies ?: 0,
                )
            }
        }
    } else {
        items(shown, key = { "film:" + it.key }, contentType = { "poster" }) { i -> FilmCard(i, "film:" + i.key, open, focusFor) }
    }
}

private fun LazyGridScope.photos(p: PersonProfile, onPhoto: (String) -> Unit) {
    items(p.images, key = { "photo:$it" }, contentType = { "photo" }) { url ->
        MagFocusSurface(onClick = { onPhoto(url) }, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            AsyncImage(model = url, contentDescription = "Photo of ${p.name}", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun FilmCard(i: FilmographyItem, focusKey: String, open: (String, FilmographyItem) -> Unit, focusFor: (String) -> Modifier) {
    MediaPosterCard(
        i.title, i.posterUrl, onClick = { open(focusKey, i) }, modifier = focusFor(focusKey),
        meta = metaLine(i), role = i.roles.firstOrNull(), rating = i.rating?.takeIf { it > 0 }, libraryCopies = i.match?.copies ?: 0, width = 124.dp,
    )
}

private fun metaLine(i: FilmographyItem) = listOfNotNull(i.year?.toString(), if (i.isTv) "Series" else "Film").metaLine()

/** TMDB's department names as people say them. */
private fun departmentLabel(d: String) = when (d) {
    "Acting" -> "Actor"
    "Directing" -> "Director"
    "Writing" -> "Writer"
    "Production" -> "Producer"
    else -> d
}

private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault())

private fun parse(d: String?): LocalDate? = d?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

internal fun dateLabel(d: String): String = parse(d)?.format(DATE) ?: d

/** "11 November 1974 (age 52)"; the age at death when TMDB has a date of death. */
internal fun bornLine(birthday: String?, deathday: String?, today: LocalDate = LocalDate.now()): String? {
    val born = parse(birthday) ?: return birthday
    val until = parse(deathday) ?: today
    val age = Period.between(born, until).years
    return "${born.format(DATE)} (${if (deathday != null) "aged" else "age"} $age)"
}

/** Share on a TV: a QR code of the TMDB page for a phone to scan; nothing leaves the TV. */
@Composable
internal fun ShareDialog(name: String, url: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        val close = remember { FocusRequester() }
        LaunchedEffect(Unit) { close.requestWhenReady() }
        GlassPanel(Modifier.width(420.dp), padding = androidx.compose.foundation.layout.PaddingValues(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Share $name", style = MaterialTheme.typography.titleLarge, color = MagColors.Text)
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).padding(14.dp)) { QrCode(url, Modifier.size(220.dp)) }
                Text("Scan with a phone to open this page on TMDB.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                Text(url, style = MaterialTheme.typography.labelMedium, color = MagColors.Mute)
                MagButton("Close", onDismiss, Modifier.focusRequester(close))
            }
        }
    }
}

@Composable
private fun PhotoDialog(url: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val close = remember { FocusRequester() }
        LaunchedEffect(Unit) { close.requestWhenReady() }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f))) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(32.dp))
            MagButton("Close", onDismiss, Modifier.align(Alignment.TopEnd).padding(24.dp).focusRequester(close))
        }
    }
}
