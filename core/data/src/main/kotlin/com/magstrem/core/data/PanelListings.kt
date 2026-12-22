package com.magstrem.core.data

import com.magstrem.core.common.BoundedMap
import com.magstrem.core.database.EpgDao
import com.magstrem.core.database.PanelListingEntity
import com.magstrem.core.model.EpgProgramme
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What an Xtream panel answered about single channels' programmes, kept in the database so opening the app again does
 * not ask for the same days once more. [memory] saves the reading; it can be dropped at any time.
 */
internal class PanelListings(private val dao: EpgDao, private val kind: String, memoryEntries: Int) {
    class Kept(val at: Long, val programmes: List<EpgProgramme>)

    private val memory = BoundedMap<String, Kept>(memoryEntries)

    fun trim() = memory.clear()

    suspend fun get(playlistId: Long, remoteIds: List<String>): Map<String, Kept> {
        val out = HashMap<String, Kept>()
        val unread = remoteIds.filter { id -> memory["$playlistId:$id"]?.let { out[id] = it } == null }
        unread.chunked(900).forEach { ids ->
            runCatching { dao.panelListings(playlistId, kind, ids) }.getOrDefault(emptyList()).forEach { row ->
                val kept = Kept(row.fetchedAt, decode(row.remoteId, row.entries) ?: return@forEach)
                memory["$playlistId:${row.remoteId}"] = kept
                out[row.remoteId] = kept
            }
        }
        return out
    }

    /** Keeps the answer for one channel. A failed write (the playlist was just removed) only means it is asked again. */
    suspend fun put(playlistId: Long, remoteId: String, at: Long, programmes: List<EpgProgramme>) {
        memory["$playlistId:$remoteId"] = Kept(at, programmes)
        val text = encode(programmes)
        if (text.length <= MAX_CHARS) runCatching { dao.keepPanelListing(PanelListingEntity(playlistId, remoteId, kind, at, text)) }
    }

    @Serializable
    private data class Entry(val s: Long, val e: Long, val t: String, val d: String? = null)

    companion object {
        /** A channel's past days, from the panel's archive listing. */
        const val ARCHIVE = "ARCHIVE"
        /** Now and next. */
        const val NOW = "NOW"
        /** A row must stay well below what Android reads in one piece (2 MB). */
        private const val MAX_CHARS = 600_000
        private const val MAX_DESCRIPTION = 600
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        private val entries = ListSerializer(Entry.serializer())

        fun encode(l: List<EpgProgramme>): String = json.encodeToString(entries, l.map { Entry(it.startMillis, it.stopMillis, it.title, it.description?.take(MAX_DESCRIPTION)) })

        fun decode(remoteId: String, text: String): List<EpgProgramme>? = runCatching {
            json.decodeFromString(entries, text).map { EpgProgramme(channelId = remoteId, startMillis = it.s, stopMillis = it.e, title = it.t, description = it.d) }
        }.getOrNull()
    }
}
