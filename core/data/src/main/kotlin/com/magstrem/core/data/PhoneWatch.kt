package com.magstrem.core.data

import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.media.LibraryRepository
import com.magstrem.core.data.media.MyListRepository
import com.magstrem.core.data.media.ProgressRepository
import com.magstrem.core.model.Channel
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import com.magstrem.core.model.ProgrammeHit
import com.magstrem.core.model.ResumeEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** What a paired phone chose to watch. The app shell opens it: the player for a channel, a film, or a title page. */
sealed interface PhonePick {
    /** Shown on the TV for a moment ("From your phone: …"). */
    val label: String

    data class Channel(val channelId: Long, override val label: String) : PhonePick

    /** [play] starts (or resumes) it; otherwise its title page opens. */
    data class Title(val key: MediaKey, override val label: String, val play: Boolean) : PhonePick
}

@Singleton
class PhonePicks @Inject constructor() {
    private val _picks = MutableSharedFlow<PhonePick>(extraBufferCapacity = 4)
    val picks: SharedFlow<PhonePick> = _picks.asSharedFlow()

    /** False when the app shell is not listening (nothing on screen to open it with). */
    fun send(pick: PhonePick): Boolean = _picks.subscriptionCount.value > 0 && _picks.tryEmit(pick)
}

/** The viewer's lists and search, read for the phone. The repositories in the app; fakes in tests. */
interface WatchSource {
    suspend fun continueWatching(): List<ResumeEntry>
    suspend fun myList(): List<MediaItem>
    suspend fun favorites(): List<Channel>
    suspend fun recent(): List<Channel>
    /** What each of [channels] shows now (by channel id), where the guide knows. */
    suspend fun onNow(channels: List<Channel>): Map<Long, String>
    suspend fun searchChannels(query: String): List<Channel>
    suspend fun searchProgrammes(query: String): List<ProgrammeHit>
    suspend fun searchTitles(query: String): List<MediaItem>
}

class RepositoryWatchSource @Inject constructor(
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val library: LibraryRepository,
    private val myList: MyListRepository,
    private val progress: ProgressRepository,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) : WatchSource {
    override suspend fun continueWatching() = progress.observeContinueWatching(PhoneWatch.LIST_SIZE).first()
    override suspend fun myList() = myList.observe().first()
    override suspend fun favorites() = channels.favorites()
    override suspend fun recent() = channels.observeRecent(PhoneWatch.LIST_SIZE).first()
    override suspend fun onNow(channels: List<Channel>): Map<Long, String> = withContext(io) {
        channels.groupBy { it.playlistId }.flatMap { (pid, list) ->
            val playing = runCatching { epg.nowPlaying(pid) }.getOrDefault(emptyMap())
            list.mapNotNull { c -> playing[c.remoteId]?.let { c.id to it.title } }
        }.toMap()
    }
    override suspend fun searchChannels(query: String) = channels.search(query, PhoneWatch.SEARCH_SIZE)
    override suspend fun searchProgrammes(query: String) = epg.searchProgrammes(query, 60)
    override suspend fun searchTitles(query: String) = library.search(query)
}

/**
 * "Choose on the phone": the companion page's Watch tab. It reads the viewer's lists and search results and sends
 * the TV what to open.
 *
 * The phone never gets a stream address, a media key, a file path or an artwork address (server artwork carries
 * tokens): every row carries a random handle that only this TV can turn back into a channel or title, and only for
 * the last [MAX_HANDLES] rows it handed out.
 */
@Singleton
class PhoneWatch @Inject constructor(private val source: WatchSource, private val picks: PhonePicks) {
    private class Row(val pick: PhonePick, val canPlay: Boolean, val canOpen: Boolean)

    private val random = SecureRandom()
    private val rows = object : LinkedHashMap<String, Row>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Row>?) = size > MAX_HANDLES
    }

    suspend fun call(method: String, params: JsonObject): JsonElement = when (method) {
        // Sent by the page every few minutes while it is on screen (keeps the session from ending as unused).
        "watch.ping" -> JsonPrimitive(true)
        "watch.lists" -> lists()
        "watch.search" -> search((params["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty())
        "watch.pick" -> pick((params["h"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (params["action"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        else -> throw IllegalArgumentException("Unknown action")
    }

    private suspend fun lists(): JsonObject {
        val favourites = runCatching { source.favorites() }.getOrDefault(emptyList()).take(LIST_SIZE)
        val recent = runCatching { source.recent() }.getOrDefault(emptyList()).filter { r -> favourites.none { it.id == r.id } }.take(LIST_SIZE)
        val now = runCatching { source.onNow(favourites + recent) }.getOrDefault(emptyMap())
        return buildJsonObject {
            put("continue", buildJsonArray { runCatching { source.continueWatching() }.getOrDefault(emptyList()).take(LIST_SIZE).forEach { add(resumeRow(it)) } })
            put("myList", buildJsonArray { runCatching { source.myList() }.getOrDefault(emptyList()).take(LIST_SIZE).forEach { add(titleRow(it)) } })
            put("favorites", buildJsonArray { favourites.forEach { add(channelRow(it, now[it.id])) } })
            put("recent", buildJsonArray { recent.forEach { add(channelRow(it, now[it.id])) } })
        }
    }

    private suspend fun search(query: String): JsonObject {
        require(query.length >= 2) { "Type at least 2 letters" }
        val nowMs = System.currentTimeMillis()
        val onAir = runCatching { source.searchProgrammes(query) }.getOrDefault(emptyList())
            .filter { it.programme.startMillis <= nowMs && it.programme.stopMillis > nowMs }.distinctBy { it.channelId }.take(SEARCH_SIZE)
        val chans = runCatching { source.searchChannels(query) }.getOrDefault(emptyList()).take(SEARCH_SIZE)
        val now = runCatching { source.onNow(chans) }.getOrDefault(emptyMap())
        val titles = runCatching { source.searchTitles(query) }.getOrDefault(emptyList())
            .filter { it.type == MediaType.MOVIE || it.type == MediaType.SERIES }.distinctBy { it.key }.take(SEARCH_SIZE)
        return buildJsonObject {
            put("onNow", buildJsonArray {
                onAir.forEach { h ->
                    add(row(PhonePick.Channel(h.channelId, h.channelName), canPlay = true, canOpen = false, kind = "channel", title = h.programme.title, sub = "On ${h.channelName} now"))
                }
            })
            put("channels", buildJsonArray { chans.forEach { add(channelRow(it, now[it.id])) } })
            put("titles", buildJsonArray { titles.forEach { add(titleRow(it)) } })
        }
    }

    private fun pick(handle: String, action: String): JsonPrimitive {
        val r = synchronized(rows) { rows[handle] } ?: throw IllegalArgumentException("That list is out of date; refresh it")
        val pick = when (action) {
            "play" -> { require(r.canPlay) { "This one opens on the TV instead" }; (r.pick as? PhonePick.Title)?.copy(play = true) ?: r.pick }
            "open" -> { require(r.canOpen) { "This one plays on the TV instead" }; (r.pick as? PhonePick.Title)?.copy(play = false) ?: r.pick }
            else -> throw IllegalArgumentException("Unknown action")
        }
        require(picks.send(pick)) { "Open MagStrem on the TV first" }
        return JsonPrimitive(if (action == "play") "Playing on the TV" else "Open on the TV")
    }

    private fun channelRow(c: Channel, now: String?) = row(
        PhonePick.Channel(c.id, c.name), canPlay = true, canOpen = false, kind = "channel",
        title = if (c.number > 0) "${c.number}  ${c.name}" else c.name, sub = now.orEmpty(),
    )

    private fun resumeRow(e: ResumeEntry): JsonObject {
        val episode = if (e.seasonNumber != null && e.episodeNumber != null) "S${e.seasonNumber} E${e.episodeNumber}  ${e.title}" else null
        val left = e.progress.durationMs.takeIf { it > 0 }?.let { ((it - e.progress.positionMs) / 60_000).coerceAtLeast(1) }
        val sub = listOfNotNull(episode, left?.let { "$it min left" }).joinToString("   ")
        return row(PhonePick.Title(e.key, e.seriesTitle ?: e.title, play = true), canPlay = true, canOpen = true, kind = "title", title = e.seriesTitle ?: e.title, sub = sub)
    }

    private fun titleRow(m: MediaItem): JsonObject {
        val playable = m.type == MediaType.MOVIE || m.type == MediaType.EPISODE
        val kind = when (m.type) { MediaType.SERIES -> "Series"; MediaType.MOVIE -> "Film"; else -> "" }
        val sub = listOfNotNull(kind.ifEmpty { null }, m.year?.toString()).joinToString("   ")
        return row(PhonePick.Title(m.key, m.title, play = playable), canPlay = playable, canOpen = true, kind = "title", title = m.title, sub = sub)
    }

    private fun row(pick: PhonePick, canPlay: Boolean, canOpen: Boolean, kind: String, title: String, sub: String): JsonObject {
        val handle = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        synchronized(rows) { rows[handle] = Row(pick, canPlay, canOpen) }
        return buildJsonObject {
            put("h", handle); put("kind", kind); put("title", title); put("sub", sub)
            put("play", canPlay); put("open", canOpen)
        }
    }

    companion object {
        const val LIST_SIZE = 20
        const val SEARCH_SIZE = 30
        const val MAX_HANDLES = 600
    }
}

