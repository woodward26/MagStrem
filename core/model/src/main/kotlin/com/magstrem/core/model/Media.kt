package com.magstrem.core.model

/** Where on-demand media comes from. IPTV live channels are not media sources. */
enum class MediaSourceType(val label: String) {
    XTREAM("Xtream VOD"),
    JELLYFIN("Jellyfin"),
    EMBY("Emby"),
    PLEX("Plex"),
    SMB("Network share"),
    /** Stremio-protocol add-on (declarative JSON; no code runs on the TV). */
    ADDON("Add-on"),
}

/** Verified technical badges: only set from a media server's stream analysis of the actual file. */
data class MediaQuality(val uhd: Boolean = false, val hdr: HdrFormat? = null, val atmos: Boolean = false) {
    val badges: List<String> get() = listOfNotNull("4K".takeIf { uhd }, hdr?.label, "Dolby Atmos".takeIf { atmos })
    val isEmpty: Boolean get() = badges.isEmpty()
}

enum class HdrFormat(val label: String) { DOLBY_VISION("Dolby Vision"), HDR10_PLUS("HDR10+"), HDR10("HDR10"), HLG("HLG") }

/** What an add-on would add, shown before installing it. */
data class AddonPreview(val manifestUrl: String, val name: String, val version: String, val description: String?, val permissions: List<String>, val adult: Boolean)

data class MediaSourceInfo(
    val id: Long,
    val type: MediaSourceType,
    val name: String,
    /** Display-safe address (credentials redacted). */
    val address: String?,
    val lastError: String?,
)

enum class MediaType { MOVIE, SERIES, SEASON, EPISODE, FOLDER, VIDEO }

/** Stable identity of an item: the source plus that source's own id. */
data class MediaKey(val sourceId: Long, val itemId: String) {
    fun encode(): String = "$sourceId:$itemId"

    companion object {
        /** Reserved source id for local DVR recordings (real media sources have positive ids). */
        const val RECORDINGS_SOURCE = -2L

        fun recording(id: Long) = MediaKey(RECORDINGS_SOURCE, id.toString())

        fun decode(raw: String): MediaKey? {
            val i = raw.indexOf(':')
            if (i <= 0) return null
            return raw.substring(0, i).toLongOrNull()?.let { MediaKey(it, raw.substring(i + 1)) }
        }
    }
}

/** A browsable collection inside a source (Jellyfin view, Plex section, Xtream VOD category, share folder). */
data class MediaLibrary(val sourceId: Long, val id: String, val name: String, val kind: MediaType)

data class MediaItem(
    val key: MediaKey,
    val type: MediaType,
    val title: String,
    val year: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val runtimeMs: Long? = null,
    val genres: List<String> = emptyList(),
    /** Rating reported by the server itself (e.g. Jellyfin community rating), 0–10. */
    val serverRating: Double? = null,
    val contentRating: String? = null,
    val tmdbId: Long? = null,
    val imdbId: String? = null,
    val parentKey: MediaKey? = null,
    val seriesKey: MediaKey? = null,
    val seriesTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    /** Watch state reported by the server (Jellyfin/Plex), merged with local progress by the repository. */
    val serverPositionMs: Long? = null,
    val serverPlayedAt: Long? = null,
    val serverCompleted: Boolean = false,
    val progress: WatchProgress? = null,
    /** First air date (epoch ms) when the server knows it; used by the upcoming-episodes calendar. */
    val premiereAt: Long? = null,
    /** Technical quality read from the file's own media info (never guessed from the title). */
    val quality: MediaQuality? = null,
) {
    val isPlayable: Boolean get() = type == MediaType.MOVIE || type == MediaType.EPISODE || type == MediaType.VIDEO

    /** "S2 E5 · Title" style label for episodes. */
    val displayTitle: String
        get() = if (type == MediaType.EPISODE && seasonNumber != null && episodeNumber != null) "S$seasonNumber E$episodeNumber · $title" else title
}

data class WatchProgress(
    val key: MediaKey,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val completed: Boolean,
) {
    val fraction: Float get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    companion object {
        /** Past this fraction an item counts as watched (credits). */
        const val COMPLETE_AT = 0.92f

        /** Positions this close to the start are not worth resuming. */
        const val MIN_RESUME_MS = 60_000L
    }
}

/** A "Continue watching" entry, self-contained so it renders without contacting the server. */
data class ResumeEntry(
    val key: MediaKey,
    val type: MediaType,
    val title: String,
    val seriesTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val progress: WatchProgress,
)

enum class RatingSource(val label: String) {
    IMDB("IMDb"),
    ROTTEN_TOMATOES("Rotten Tomatoes"),
    METACRITIC("Metacritic"),
    TMDB("TMDB users"),
    SERVER("Library"),
}

/** One rating as published by its source. [display] is the source's own format ("7.8/10", "87%"). */
data class Rating(val source: RatingSource, val display: String, val percent: Int?)

data class Credit(val name: String, val role: String?, val imageUrl: String?, val tmdbPersonId: Long?)

/** Everything the details page shows. Missing parts are empty, never invented. */
data class MediaDetails(
    val item: MediaItem,
    val ratings: List<Rating> = emptyList(),
    val cast: List<Credit> = emptyList(),
    val directors: List<Credit> = emptyList(),
    val writers: List<Credit> = emptyList(),
    val similar: List<MetadataTitle> = emptyList(),
    val tagline: String? = null,
    val releaseDate: String? = null,
    val metadataSource: String? = null,
    val studioName: String? = null,
    val studioLogoUrl: String? = null,
)

/** A title known from the metadata provider (may or may not exist in the user's libraries). */
data class MetadataTitle(val tmdbId: Long, val isTv: Boolean, val title: String, val year: Int?, val posterUrl: String?)

data class PlexLinkCode(val pinId: Long, val code: String, val expiresAt: Long)
