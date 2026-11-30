package com.magstrem.core.data.people

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MetadataRepository
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MetadataTitle
import com.magstrem.core.model.VodContentType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** A TMDB title on a studio or genre page, with the viewer's copy when the library has it. */
data class ProfileTitle(val title: MetadataTitle, val match: LibraryMatch?) {
    val key: String get() = "${if (title.isTv) "tv" else "movie"}:${title.tmdbId}"
}

/** A studio's page: TMDB's company details and its most popular films and series. */
data class StudioProfile(
    val id: Long,
    val name: String,
    val description: String?,
    val headquarters: String?,
    val country: String?,
    val logoUrl: String?,
    val parent: String?,
    val films: List<ProfileTitle>,
    val series: List<ProfileTitle>,
)

/** A film genre's page: TMDB's most popular films in it, and the viewer's own films TMDB or the source file under it. */
data class GenreProfile(val id: Long, val name: String, val popular: List<ProfileTitle>, val library: List<MediaItem>)

/**
 * Studio and genre pages. Everything comes from TMDB's documented `company` and `discover` endpoints (the viewer's
 * key, cached by [MetadataRepository]) and the viewer's own library; nothing is invented when TMDB has no answer.
 */
@Singleton
class DiscoveryRepository @Inject constructor(
    private val metadata: MetadataRepository,
    private val library: LibraryRepository,
    private val people: PersonRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Whether a TMDB key is set (studio and genre pages come from TMDB). */
    suspend fun hasTmdbKey(): Boolean = metadata.hasTmdbKey()

    /** Null when TMDB knows nothing about the company (or no key is set). */
    suspend fun studio(id: Long, name: String): StudioProfile? = withContext(io) {
        coroutineScope {
            val company = async { metadata.company(id) }
            val films = async { metadata.discover(false, companyId = id) }
            val series = async { metadata.discover(true, companyId = id) }
            val index = people.libraryIndex()
            val c = company.await()
            val f = titles(films.await(), index)
            val s = titles(series.await(), index)
            if (c == null && f.isEmpty() && s.isEmpty()) return@coroutineScope null
            StudioProfile(id, c?.name ?: name, c?.description?.takeIf { it.isNotBlank() }, c?.headquarters?.takeIf { it.isNotBlank() }, c?.originCountry?.takeIf { it.isNotBlank() }, c?.logoUrl, c?.parentName, f, s)
        }
    }

    /** Null when neither TMDB nor the library has anything for the genre. */
    suspend fun genre(id: Long, name: String): GenreProfile? = withContext(io) {
        val popular = titles(metadata.discover(false, genreId = id), people.libraryIndex())
        val mine = inGenre(runCatching { library.vodPool(VodContentType.MOVIE).all }.getOrDefault(emptyList()), name)
        if (popular.isEmpty() && mine.isEmpty()) null else GenreProfile(id, name, popular, mine)
    }

    companion object {
        fun titles(list: List<MetadataTitle>, index: LibraryIndex): List<ProfileTitle> =
            list.map { t -> ProfileTitle(t, index.match(t.isTv, t.tmdbId, null, t.title, t.year)) }

        /** Library films filed under [genre] (exact name, any case), one per film however many sources have it. */
        fun inGenre(items: List<MediaItem>, genre: String): List<MediaItem> =
            items.filter { i -> i.genres.any { it.trim().equals(genre, ignoreCase = true) } }
                .distinctBy { it.tmdbId?.let { id -> "t$id" } ?: (LibraryIndex.normalize(it.title) + ":" + it.year) }
    }
}
