package com.magstrem.core.data.people

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.common.TrimLevel
import com.magstrem.core.common.Trimmable
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.database.FollowedPersonDao
import com.magstrem.core.database.FollowedPersonEntity
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.VodContentType
import com.magstrem.data.metadata.PersonCreditDto
import com.magstrem.data.metadata.PersonDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** One title in a person's filmography: every role they had in it, and whether the viewer's library has it. */
data class FilmographyItem(
    val tmdbId: Long,
    val isTv: Boolean,
    val title: String,
    val year: Int?,
    val releaseDate: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val rating: Double?,
    val popularity: Double,
    /** TMDB vote count: how widely seen it is (popularity is what is trending now). */
    val votes: Int = 0,
    /** "Character" for acting, the job for crew ("Director", "Screenplay"); several when they did more than one. */
    val roles: List<String>,
    /** Acting, Directing, Writing, Production… */
    val departments: Set<String>,
    val match: LibraryMatch?,
) {
    val inLibrary: Boolean get() = match != null
    /** Stable key for lists and focus restore. */
    val key: String get() = "${if (isTv) "tv" else "movie"}:$tmdbId"
}

/** A person's profile: TMDB details and their merged filmography, matched against the viewer's library. */
data class PersonProfile(
    val id: Long,
    val name: String,
    val biography: String?,
    val birthday: String?,
    val deathday: String?,
    val placeOfBirth: String?,
    val knownForDepartment: String?,
    val profileUrl: String?,
    val profileUrlLarge: String?,
    val images: List<String>,
    val filmography: List<FilmographyItem>,
) {
    /** The departments they worked in, most credits first (Acting, Directing…). */
    val departments: List<String> get() = filmography.flatMap { it.departments }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    /** What they are best known for: their most-voted titles in their main department (TMDB's own "Known for" idea). */
    val knownFor: List<FilmographyItem> get() {
        val main = knownForDepartment ?: departments.firstOrNull()
        return filmography.filter { main == null || main in it.departments }.sortedByDescending { it.votes }.take(12)
    }
    /** Their most popular credits with a backdrop, for the hero; never an unrelated image. */
    val heroBackdrop: String? get() = filmography.filter { it.backdropUrl != null }.maxByOrNull { it.popularity }?.backdropUrl
}

/**
 * Actor and crew profiles. TMDB details come through [MetadataRepository] (the viewer's key; cached 7 days, so a
 * profile seen before opens offline); the library index is rebuilt at most every few minutes, so availability
 * follows source refreshes rather than the TMDB cache. Following is a local list.
 */
@Singleton
class PersonRepository @Inject constructor(
    private val metadata: MetadataRepository,
    private val library: LibraryRepository,
    private val follows: FollowedPersonDao,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : Trimmable {
    internal var clock: () -> Long = System::currentTimeMillis
    private val indexLock = Mutex()
    @Volatile private var index: Pair<Long, LibraryIndex>? = null

    override val trimName = "Library index for profiles"
    override fun trim(level: TrimLevel) { if (level.atLeast(TrimLevel.LOW)) index = null }

    /** The viewer's films and series, indexed (rebuilt after [INDEX_TTL_MS]). */
    suspend fun libraryIndex(): LibraryIndex = indexLock.withLock {
        index?.takeIf { clock() - it.first < INDEX_TTL_MS }?.second ?: run {
            val items = VodContentType.entries.flatMap { t -> runCatching { library.vodPool(t).all }.getOrDefault(emptyList()) }
            LibraryIndex(items).also { index = clock() to it }
        }
    }

    /** The profile, or null without a TMDB key or when TMDB has nothing. */
    suspend fun profile(personId: Long): PersonProfile? = withContext(io) {
        val dto = metadata.person(personId) ?: return@withContext null
        build(dto, libraryIndex())
    }

    /** Whether a TMDB key is set (profiles come from TMDB). */
    suspend fun hasTmdbKey(): Boolean = metadata.hasTmdbKey()

    fun isFollowing(personId: Long): Flow<Boolean> = follows.observeFollowing(personId)
    fun followed(): Flow<List<FollowedPersonEntity>> = follows.observeAll()

    suspend fun setFollowing(profile: PersonProfile, follow: Boolean) = withContext(io) {
        if (follow) follows.follow(FollowedPersonEntity(profile.id, profile.name, profile.profileUrl, clock())) else follows.unfollow(profile.id)
    }

    companion object {
        const val INDEX_TTL_MS = 5 * 60_000L

        /** Merges each title's credits (a director who also wrote it is one card) and matches it to the library. */
        fun build(dto: PersonDto, index: LibraryIndex): PersonProfile {
            val merged = dto.credits.groupBy { it.isTv to it.tmdbId }.map { (_, credits) -> merge(credits, index) }
            return PersonProfile(
                dto.id, dto.name, dto.biography, dto.birthday, dto.deathday, dto.placeOfBirth, dto.knownForDepartment,
                dto.profileUrl, dto.profileUrlLarge, dto.images, merged.sortedByDescending { it.popularity },
            )
        }

        private fun merge(credits: List<PersonCreditDto>, index: LibraryIndex): FilmographyItem {
            val first = credits.maxBy { it.popularity }
            val roles = credits.mapNotNull { c -> c.character?.takeIf { it.isNotBlank() } ?: c.job }.distinct()
            return FilmographyItem(
                tmdbId = first.tmdbId, isTv = first.isTv, title = first.title, year = first.year, releaseDate = first.releaseDate,
                posterUrl = credits.firstNotNullOfOrNull { it.posterUrl }, backdropUrl = credits.firstNotNullOfOrNull { it.backdropUrl },
                rating = first.rating, popularity = first.popularity, votes = credits.maxOf { it.voteCount }, roles = roles, departments = credits.map { it.department }.toSet(),
                match = index.match(first.isTv, first.tmdbId, null, first.title, first.year),
            )
        }

        /** Filmography filters with something in them, in a fixed order. */
        fun filters(items: List<FilmographyItem>): List<FilmographyFilter> = FilmographyFilter.entries.filter { f -> f == FilmographyFilter.ALL || items.any(f::accepts) }

        fun sorted(items: List<FilmographyItem>, sort: FilmographySort): List<FilmographyItem> = when (sort) {
            FilmographySort.POPULAR -> items.sortedByDescending { it.popularity }
            FilmographySort.NEWEST -> items.sortedWith(compareByDescending<FilmographyItem> { it.releaseDate ?: "" })
            FilmographySort.OLDEST -> items.sortedWith(compareBy<FilmographyItem> { it.releaseDate.isNullOrEmpty() }.thenBy { it.releaseDate ?: "" })
            FilmographySort.RATING -> items.sortedByDescending { it.rating ?: -1.0 }
            FilmographySort.TITLE -> items.sortedBy { it.title.lowercase() }
            FilmographySort.IN_LIBRARY -> items.sortedWith(compareByDescending<FilmographyItem> { it.inLibrary }.thenByDescending { it.popularity })
        }
    }
}

enum class FilmographyFilter(val label: String) {
    ALL("All"), MOVIES("Movies"), TV("TV shows"), ACTING("Acting"), DIRECTING("Directing"), WRITING("Writing"), PRODUCTION("Production"), OTHER("Other crew"), IN_LIBRARY("In library");

    fun accepts(i: FilmographyItem): Boolean = when (this) {
        ALL -> true
        MOVIES -> !i.isTv
        TV -> i.isTv
        ACTING -> "Acting" in i.departments
        DIRECTING -> "Directing" in i.departments
        WRITING -> "Writing" in i.departments
        PRODUCTION -> "Production" in i.departments
        OTHER -> i.departments.any { it !in setOf("Acting", "Directing", "Writing", "Production") }
        IN_LIBRARY -> i.inLibrary
    }
}

enum class FilmographySort(val label: String) { POPULAR("Popular"), NEWEST("Newest"), OLDEST("Oldest"), RATING("Rating"), TITLE("Title"), IN_LIBRARY("In library first") }
