package com.magstrem.data.mediaservers

import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaLibrary

data class MediaPage(val items: List<MediaItem>, val total: Int, val nextOffset: Int?)

/** What the player needs to open an item. Never log [url]: it can carry a token. */
data class StreamInfo(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long? = null,
    val subtitles: List<ExternalSubtitle> = emptyList(),
    /** A live channel (e.g. an add-on `tv` item): played at the live edge, no resume. */
    val isLive: Boolean = false,
) {
    override fun toString() = "StreamInfo(url=<redacted>, durationMs=$durationMs, subtitles=${subtitles.size})"
}

enum class PlaybackState { STARTED, PROGRESS, PAUSED, STOPPED }

class MediaServerException(message: String, val kind: Kind, cause: Throwable? = null) : java.io.IOException(message, cause) {
    enum class Kind { AUTH, NOT_FOUND, HTTP, MALFORMED, UNREACHABLE }
}

/**
 * The contract every on-demand source implements. Blocking calls: run on an IO dispatcher.
 * Keeping servers behind this interface isolates them from the IPTV core and from each other.
 */
interface MediaServerClient {
    fun libraries(): List<MediaLibrary>
    fun items(libraryId: String, offset: Int, limit: Int): MediaPage
    /** Seasons of a series, episodes of a season, entries of a folder. */
    fun children(item: MediaItem): List<MediaItem>
    fun item(itemId: String): MediaItem
    fun search(query: String, limit: Int = 40): List<MediaItem>
    fun recentlyAdded(limit: Int = 20): List<MediaItem> = emptyList()

    /** Newest films ([com.magstrem.core.model.MediaType.MOVIE]) or series ([com.magstrem.core.model.MediaType.SERIES]) only. */
    fun recentlyAdded(limit: Int, type: com.magstrem.core.model.MediaType): List<MediaItem> =
        recentlyAdded(limit * 3).filter { it.type == type }.take(limit)
    fun stream(item: MediaItem): StreamInfo
    /**
     * A server-transcoded stream (H.264/AAC HLS) for files this device cannot decode; null when the source
     * cannot transcode (SMB, Xtream).
     */
    fun transcode(item: MediaItem): StreamInfo? = null

    /**
     * Whether a second simultaneous read of a file is harmless (seek-preview thumbnails open one). False for
     * IPTV accounts, where a second connection can count against a one-stream limit and stop playback.
     */
    val allowsParallelReads: Boolean get() = true

    /** Episodes of followed series that have not aired yet (with [MediaItem.premiereAt]); empty when unsupported. */
    fun upcoming(limit: Int = 40): List<MediaItem> = emptyList()

    /** Trailers the source itself has for [item] (its own trailer files, or the YouTube links it keeps). */
    fun trailers(item: MediaItem): List<com.magstrem.core.model.Trailer> = emptyList()
    /** Reports progress to the server. Sources without server-side state ignore it. */
    fun report(item: MediaItem, state: PlaybackState, positionMs: Long, durationMs: Long?) = Unit
}
