package com.magstrem.core.model

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Which on-demand tab a title belongs to. */
enum class VodContentType {
    MOVIE, SERIES;

    companion object {
        /** The content type a media type implies on its own (seasons and episodes belong to series). */
        fun of(type: MediaType): VodContentType = if (type == MediaType.SERIES || type == MediaType.SEASON || type == MediaType.EPISODE) SERIES else MOVIE
    }
}

/** Where a title came from, for the classifier's first rule. */
enum class VodSourceKind { XTREAM, JELLYFIN, PLEX, ADDON, SMB, M3U, STALKER }

/** What a source said about one title, before classification. */
data class VodRaw(
    val source: VodSourceKind,
    val title: String,
    /** Xtream: the API action the title came from (`get_vod_streams`, `get_series`, `get_series_info`). */
    val endpoint: String? = null,
    /** The source's own type flag: Jellyfin `Type`, Plex `type`, add-on `type`, Stalker `is_series` / `vod_type`. */
    val declaredType: String? = null,
    /** M3U `group-title`. */
    val group: String? = null,
    /** M3U `tvg-type` / series tag. */
    val tag: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** File path (network shares): folder names count too ("Season 2"). */
    val path: String? = null,
    /** Who to count it under in diagnostics (the source id), if anyone. */
    val sourceKey: String? = null,
)

/**
 * One deterministic rule set for every way titles arrive, applied once when a source's answer is read, never
 * when a screen asks. First rule that fires wins:
 *
 * 1. The API says so: Xtream endpoint (`get_vod_streams` → movie; `get_series`, `get_series_info` → series);
 *    the source's declared type (Jellyfin Movie/Series/Season/Episode/Video, `movies`/`tvshows` collections;
 *    Plex movie/show/season/episode; add-on movie/series; Stalker `is_series` 1/true or `vod_type` series).
 * 2. M3U markers: `tvg-type="series"` (or `series` tag), or a `group-title` that starts with "Series",
 *    "TV Series", "TV Shows" or "Séries" (any case).
 * 3. Heuristics: a season or episode number, `S01E02` / `1x02` in the title or path, or a "Season 2" folder.
 * 4. Otherwise movie, and the title is counted as defaulted so diagnostics can show misclassifications.
 */
object VodContentClassifier {
    enum class Rule { API_ENDPOINT, API_FLAG, M3U_MARKER, HEURISTIC, DEFAULT }

    data class Result(val type: VodContentType, val rule: Rule)

    private val seriesDeclared = setOf("series", "tvshows", "show", "season", "episode", "tv", "1", "true")
    private val movieDeclared = setOf("movie", "movies", "film", "video", "musicvideo", "0", "false")
    private val groupMarkers = listOf("series", "tv series", "tv shows", "séries")
    private val episodePattern = Regex("""(?i)(?<![a-z0-9])s\d{1,2}\s?e\d{1,3}(?![0-9])|(?<![0-9])\d{1,2}x\d{2,3}(?![0-9])""")
    private val seasonFolder = Regex("""(?i)(^|[\\/])(season|saison|staffel|temporada)\s*\d{1,2}([\\/]|$)""")

    /** Called for every title that fell through to the default, with what was known about it. */
    @Volatile var onDefaulted: ((VodRaw) -> Unit)? = null

    fun classify(raw: VodRaw): Result {
        val r = decide(raw)
        raw.sourceKey?.let { stats.getOrPut(it) { Counts() }.add(r) }
        if (r.rule == Rule.DEFAULT) onDefaulted?.invoke(raw)
        return r
    }

    private fun decide(raw: VodRaw): Result {
        when (raw.endpoint?.lowercase()) {
            "get_vod_streams", "get_vod_info" -> return Result(VodContentType.MOVIE, Rule.API_ENDPOINT)
            "get_series", "get_series_info" -> return Result(VodContentType.SERIES, Rule.API_ENDPOINT)
        }
        raw.declaredType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { d ->
            if (d in seriesDeclared) return Result(VodContentType.SERIES, Rule.API_FLAG)
            if (d in movieDeclared) return Result(VodContentType.MOVIE, Rule.API_FLAG)
        }
        if (raw.tag?.trim()?.equals("series", ignoreCase = true) == true) return Result(VodContentType.SERIES, Rule.M3U_MARKER)
        raw.group?.trim()?.lowercase()?.let { g -> if (groupMarkers.any { g.startsWith(it) }) return Result(VodContentType.SERIES, Rule.M3U_MARKER) }
        if (raw.season != null || raw.episode != null) return Result(VodContentType.SERIES, Rule.HEURISTIC)
        if (episodePattern.containsMatchIn(raw.title) || raw.path?.let { episodePattern.containsMatchIn(it) || seasonFolder.containsMatchIn(it) } == true) {
            return Result(VodContentType.SERIES, Rule.HEURISTIC)
        }
        return Result(VodContentType.MOVIE, Rule.DEFAULT)
    }

    /** Titles classified per source since the app started: movies, series, and how many were defaulted. */
    class Counts {
        val movies = AtomicInteger(); val series = AtomicInteger(); val defaulted = AtomicInteger()
        internal fun add(r: Result) {
            if (r.type == VodContentType.MOVIE) movies.incrementAndGet() else series.incrementAndGet()
            if (r.rule == Rule.DEFAULT) defaulted.incrementAndGet()
        }
    }

    val stats = ConcurrentHashMap<String, Counts>()
}
