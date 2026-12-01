package com.magstrem.core.data.customtv

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.database.CustomChannelDao
import com.magstrem.core.database.CustomChannelEntity
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.VodContentType
import com.magstrem.core.playback.CustomSchedule
import com.magstrem.core.playback.LineupEntry
import com.magstrem.core.playback.Slot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** What a custom channel plays: films of a genre, films whose title has a word, a folder of a source, or a series. */
sealed interface ChannelRecipe {
    val summary: String

    data class Genre(val genre: String) : ChannelRecipe { override val summary get() = "$genre films" }
    data class Keyword(val word: String) : ChannelRecipe { override val summary get() = "Films with \"$word\" in the title" }
    data class Folder(val sourceId: Long, val libraryId: String, val label: String) : ChannelRecipe { override val summary get() = "Everything in $label" }

    /** Every episode of one series from a source: in order from the first (specials left out), or shuffled. */
    data class Series(val sourceId: Long, val seriesId: String, val title: String, val shuffled: Boolean) : ChannelRecipe {
        override val summary get() = if (shuffled) "Episodes of $title, shuffled" else "Every episode of $title, in order"
    }

    companion object {
        fun of(kind: String, value: String, sourceId: Long?, label: String?): ChannelRecipe? = when (kind) {
            GENRE -> Genre(value)
            KEYWORD -> Keyword(value)
            FOLDER -> sourceId?.let { Folder(it, value, label ?: value) }
            SERIES, SERIES_SHUFFLED -> sourceId?.let { Series(it, value, label ?: value, kind == SERIES_SHUFFLED) }
            else -> null
        }
        const val GENRE = "GENRE"
        const val KEYWORD = "KEYWORD"
        const val FOLDER = "FOLDER"
        const val SERIES = "SERIES"
        const val SERIES_SHUFFLED = "SERIES_SHUFFLED"
    }
}

data class CustomChannel(val id: Long, val name: String, val recipe: ChannelRecipe, val epochMs: Long)

/** What a custom channel shows now: the title, the slot, and how far into it to start. */
data class OnCustomChannel(val channel: CustomChannel, val item: MediaItem, val slot: Slot, val offsetMs: Long, val next: Slot?)

/**
 * The viewer's own channels, made from their on-demand library: each loops its titles end to end on a fixed schedule
 * ([CustomSchedule]) that starts when the channel is created, so tuning in lands mid-film like live TV and every screen
 * agrees on what is on. Nothing is fetched beyond the library itself; titles without a length count as 100 minutes and
 * are marked approximate.
 */
/** Where a recipe's titles come from (the viewer's on-demand library). */
interface CustomTvTitles {
    suspend fun titles(recipe: ChannelRecipe): List<MediaItem>
}

/** Titles from [LibraryRepository]: films by genre or title word from the movie catalogue, a source's folder, or a series' episodes. */
class LibraryCustomTvTitles @Inject constructor(private val library: LibraryRepository) : CustomTvTitles {
    override suspend fun titles(recipe: ChannelRecipe): List<MediaItem> = when (recipe) {
        is ChannelRecipe.Genre -> library.getByGenre(VodContentType.MOVIE, recipe.genre)
        is ChannelRecipe.Keyword -> {
            val w = recipe.word.trim().lowercase()
            if (w.isEmpty()) emptyList() else library.vodPool(VodContentType.MOVIE).all.filter { it.title.lowercase().contains(w) }
        }
        is ChannelRecipe.Folder -> {
            val out = ArrayList<MediaItem>()
            var offset: Int? = 0
            while (offset != null && out.size < CustomTvRepository.MAX_TITLES) {
                val page = runCatching { library.page(recipe.sourceId, recipe.libraryId, offset) }.getOrNull() ?: break
                out += page.items
                offset = page.nextOffset?.takeIf { page.items.isNotEmpty() }
            }
            out
        }
        is ChannelRecipe.Series -> {
            val show = library.item(com.magstrem.core.model.MediaKey(recipe.sourceId, recipe.seriesId))
            episodesInOrder(library.children(show)) { season -> runCatching { library.children(season) }.getOrDefault(emptyList()) }
        }
    }

    companion object {
        /**
         * A series' episodes from first to last: [top] is what the source lists under the series (seasons, or the
         * episodes themselves); [episodes] lists a season. Season 0 (specials) is left out; episodes keep the source's
         * order where they have no number.
         */
        suspend fun episodesInOrder(top: List<MediaItem>, episodes: suspend (MediaItem) -> List<MediaItem>): List<MediaItem> {
            val seasons = top.filter { it.type == com.magstrem.core.model.MediaType.SEASON && it.seasonNumber != 0 }
            val all = if (seasons.isEmpty()) top else seasons.sortedBy { it.seasonNumber ?: Int.MAX_VALUE }.flatMap { episodes(it) }
            return all.filter { it.type == com.magstrem.core.model.MediaType.EPISODE && it.seasonNumber != 0 }
                .sortedWith(compareBy({ it.seasonNumber ?: Int.MAX_VALUE }, { it.episodeNumber ?: Int.MAX_VALUE }))
        }
    }
}

@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
abstract class CustomTvModule {
    @dagger.Binds abstract fun titles(impl: LibraryCustomTvTitles): CustomTvTitles
}

@Singleton
class CustomTvRepository @Inject constructor(
    private val dao: CustomChannelDao,
    private val source: CustomTvTitles,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : com.magstrem.core.common.Trimmable {
    internal var clock: () -> Long = System::currentTimeMillis
    private class Lineup(val at: Long, val entries: List<LineupEntry>, val items: Map<String, MediaItem>)
    private val lineups = ConcurrentHashMap<Long, Lineup>()

    override val trimName = "Custom channel line-ups"
    override fun trim(level: com.magstrem.core.common.TrimLevel) { if (level.atLeast(com.magstrem.core.common.TrimLevel.BACKGROUND)) lineups.clear() }

    fun observe(): Flow<List<CustomChannel>> = dao.observeAll().map { rows -> rows.mapNotNull { it.toModel() } }

    suspend fun channel(id: Long): CustomChannel? = withContext(io) { dao.get(id)?.toModel() }

    suspend fun create(name: String, given: ChannelRecipe): Long = withContext(io) {
        val now = clock()
        val recipe = if (given is ChannelRecipe.Keyword) ChannelRecipe.Keyword(given.word.trim()) else given
        val (kind, value, folderSource, label) = when (recipe) {
            is ChannelRecipe.Genre -> Quad(ChannelRecipe.GENRE, recipe.genre, null, null)
            is ChannelRecipe.Keyword -> Quad(ChannelRecipe.KEYWORD, recipe.word.trim(), null, null)
            is ChannelRecipe.Folder -> Quad(ChannelRecipe.FOLDER, recipe.libraryId, recipe.sourceId, recipe.label)
            is ChannelRecipe.Series -> Quad(if (recipe.shuffled) ChannelRecipe.SERIES_SHUFFLED else ChannelRecipe.SERIES, recipe.seriesId, recipe.sourceId, recipe.title)
        }
        dao.insert(CustomChannelEntity(name = name.trim().ifEmpty { recipe.summary }, kind = kind, value = value, sourceId = folderSource, label = label, epochMs = now, createdAt = now))
    }

    suspend fun rename(id: Long, name: String) { withContext(io) { if (name.isNotBlank()) dao.rename(id, name.trim()) } }

    suspend fun delete(id: Long) { withContext(io) { dao.delete(id); lineups.remove(id) } }

    private data class Quad(val a: String, val b: String, val c: Long?, val d: String?)

    /** The channel's titles in play order (kept for a few hours; a library change shows up after that). */
    suspend fun lineup(channel: CustomChannel, refresh: Boolean = false): List<LineupEntry> = lineupFull(channel, refresh).entries

    private suspend fun lineupFull(channel: CustomChannel, refresh: Boolean): Lineup = withContext(io) {
        val now = clock()
        lineups[channel.id]?.takeIf { !refresh && now - it.at < LINEUP_TTL_MS }?.let { return@withContext it }
        val recipe = channel.recipe
        val items = titles(recipe).filter { it.isPlayable }
        // An episode without a listed length counts as 45 minutes, a film as 100; both marked approximate.
        val fallback = if (recipe is ChannelRecipe.Series) EPISODE_DURATION_MS else CustomSchedule.DEFAULT_DURATION_MS
        val entries = items.map { LineupEntry(it.key.encode(), it.displayTitle, it.runtimeMs?.takeIf { r -> r > 0 } ?: fallback, it.runtimeMs?.takeIf { r -> r > 0 } == null) }
        // A series in order plays S1 E1 onwards as listed; everything else is a fixed shuffle.
        val ordered = if (recipe is ChannelRecipe.Series && !recipe.shuffled) entries.distinctBy { it.id } else CustomSchedule.order(entries, channel.id * 7919 + channel.epochMs)
        Lineup(now, ordered, items.associateBy { it.key.encode() }).also { lineups[channel.id] = it }
    }

    private suspend fun titles(recipe: ChannelRecipe): List<MediaItem> = source.titles(recipe).take(if (recipe is ChannelRecipe.Series) MAX_EPISODES else MAX_TITLES)

    /** What is on [channel] at [nowMs]; null when its recipe matches nothing. */
    suspend fun onNow(channel: CustomChannel, nowMs: Long = clock()): OnCustomChannel? {
        val l = lineupFull(channel, refresh = false)
        val slot = CustomSchedule.slotAt(l.entries, channel.epochMs, nowMs) ?: return null
        val item = l.items[slot.entry.id] ?: return null
        val next = CustomSchedule.slotAt(l.entries, channel.epochMs, slot.stopMs)
        return OnCustomChannel(channel, item, slot, slot.offsetAt(nowMs), next)
    }

    /** The channel's guide from [fromMs] to [toMs]. */
    suspend fun schedule(channel: CustomChannel, fromMs: Long, toMs: Long): List<Slot> =
        CustomSchedule.slots(lineupFull(channel, refresh = false).entries, channel.epochMs, fromMs, toMs)

    private fun CustomChannelEntity.toModel(): CustomChannel? = ChannelRecipe.of(kind, value, sourceId, label)?.let { CustomChannel(id, name, it, epochMs) }

    companion object {
        private const val LINEUP_TTL_MS = 6 * 3_600_000L
        internal const val MAX_TITLES = 600
        private const val MAX_EPISODES = 3_000
        private const val EPISODE_DURATION_MS = 45 * 60_000L
    }
}
