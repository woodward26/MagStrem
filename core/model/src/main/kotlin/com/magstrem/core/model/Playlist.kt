package com.magstrem.core.model

/** Where a playlist's channels come from. */
enum class PlaylistSourceType { M3U_URL, M3U_FILE, XTREAM }

/**
 * A user-configured playlist account. Credentials (Xtream password, tokenised M3U URLs)
 * are never part of this model: they live in the encrypted SecretStore, keyed by [id].
 */
data class Playlist(
    val id: Long,
    val name: String,
    val type: PlaylistSourceType,
    val epgUrlHint: String?,
    val userAgent: String?,
    val autoRefreshHours: Int,
    val lastRefreshedAt: Long?,
    val lastError: String?,
    val channelCount: Int,
)

/** Supported playlist container formats. */
enum class PlaylistFormat { M3U, XSPF, PLS, TXT }

/**
 * One raw entry produced by a playlist parser, before it is grouped or persisted.
 * [attributes] keeps every EXTINF attribute verbatim so nothing the provider sent is lost.
 */
data class PlaylistEntry(
    val title: String,
    val url: String,
    val group: String? = null,
    val logoUrl: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val channelNumber: Int? = null,
    val durationSeconds: Long? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val catchup: CatchupInfo? = null,
    val attributes: Map<String, String> = emptyMap(),
    val drm: StreamDrm? = null,
)

data class CatchupInfo(
    val type: String?,
    val days: Int?,
    val source: String?,
)

/** Header-level metadata a playlist may carry (e.g. `#EXTM3U url-tvg="..."`). */
data class PlaylistHeader(
    val epgUrls: List<String> = emptyList(),
    val userAgent: String? = null,
    val attributes: Map<String, String> = emptyMap(),
)

/** Outcome of a streaming parse: entries were emitted to a sink, this is the summary. */
data class ParseReport(
    val format: PlaylistFormat,
    val charset: String,
    val header: PlaylistHeader,
    val entryCount: Int,
    val skippedCount: Int,
    val problems: List<ParseProblem>,
    /** Which parser read it: "native" (rust_core) or "kotlin". */
    val engine: String = "kotlin",
)

data class ParseProblem(val line: Int, val reason: String)
