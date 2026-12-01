package com.magstrem.data.metadata

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** A part of a film or episode a viewer may want to skip. */
enum class SkipKind(val label: String) { INTRO("Skip intro"), RECAP("Skip recap"), CREDITS("Skip credits"), PREVIEW("Skip preview"), AD("Skip ad") }

/** One segment, in milliseconds from the start; an open end in the source is the end of the media. */
data class SkipSegment(val kind: SkipKind, val startMs: Long, val endMs: Long)

/**
 * TheIntroDB (theintrodb.org): community intro, recap, credits and preview timestamps, looked up by TMDB or IMDb
 * id. Its public API needs no key for lookups (`GET /v4/media`; 5,000 a day per address) and is meant for client
 * apps. One request per title played; a 404 means nobody has submitted times for it yet.
 */
class IntroDbClient(private val http: OkHttpClient, private val apiBase: HttpUrl = "https://api.theintrodb.org/v4/".toHttpUrl()) {
    /** Segments for a film ([season]/[episode] null) or an episode; empty when the database has none. */
    fun segments(tmdbId: Long?, imdbId: String?, season: Int?, episode: Int?, durationMs: Long?): List<SkipSegment> {
        if (tmdbId == null && imdbId.isNullOrBlank()) return emptyList()
        val url = apiBase.newBuilder().addPathSegment("media").apply {
            if (tmdbId != null) addQueryParameter("tmdb_id", tmdbId.toString()) else addQueryParameter("imdb_id", imdbId)
            if (season != null && episode != null) { addQueryParameter("season", season.toString()); addQueryParameter("episode", episode.toString()) }
            durationMs?.takeIf { it > 0 }?.let { addQueryParameter("duration_ms", it.toString()) }
        }.build()
        return http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            parse(r.body.string(), durationMs)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The v4 answer: arrays of {start_ms, end_ms} per kind; a missing start is 0, a missing end the media's end. */
        fun parse(body: String, durationMs: Long?): List<SkipSegment> {
            val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
            val out = ArrayList<SkipSegment>()
            for (kind in SkipKind.entries - SkipKind.AD) { // ads are found in recordings on this TV, not here
                val arr = o[kind.name.lowercase()] as? JsonArray ?: continue
                for (e in arr) {
                    val seg = e as? JsonObject ?: continue
                    val start = (seg["start_ms"] as? JsonPrimitive)?.longOrNull ?: 0L
                    val end = (seg["end_ms"] as? JsonPrimitive)?.longOrNull ?: durationMs ?: continue
                    if (end > start + 1_000) out += SkipSegment(kind, start, end)
                }
            }
            return out.sortedBy { it.startMs }
        }

        /** The segment the playhead is in (from its start to 1 s before its end), if any. */
        fun active(segments: List<SkipSegment>, positionMs: Long): SkipSegment? =
            segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 1_000 }
    }
}
