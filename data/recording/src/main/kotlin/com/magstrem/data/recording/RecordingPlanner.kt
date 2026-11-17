package com.magstrem.data.recording

/** A scheduled recording as the planner sees it (ids are opaque). */
data class PlannedRecording(
    val id: Long,
    val playlistId: Long,
    val channelRemoteId: String,
    val startMillis: Long,
    val stopMillis: Long,
    val prePaddingMs: Long,
    val postPaddingMs: Long,
    /** Episode tag ("S1 E5") when known, so repeats of an already scheduled episode are skipped. */
    val episode: String? = null,
) {
    val recordFrom: Long get() = startMillis - prePaddingMs
    val recordUntil: Long get() = stopMillis + postPaddingMs
}

data class RecordingConflict(val recording: PlannedRecording, val overlapping: List<PlannedRecording>)

/** Pure scheduling rules shared by the UI (warn before saving) and the service (what to start now). */
object RecordingPlanner {

    /**
     * Recordings whose padded windows overlap more than [maxConcurrentPerPlaylist] at once on the same
     * playlist. IPTV accounts allow a fixed number of simultaneous connections (Xtream reports it), and one
     * is reserved for watching, so the default is 1 concurrent recording.
     */
    fun conflicts(all: List<PlannedRecording>, maxConcurrentPerPlaylist: (playlistId: Long) -> Int = { 1 }): List<RecordingConflict> =
        all.groupBy { it.playlistId }.flatMap { (pid, list) ->
            val limit = maxConcurrentPerPlaylist(pid)
            list.mapNotNull { r ->
                val overlapping = list.filter { it.id != r.id && it.recordFrom < r.recordUntil && it.recordUntil > r.recordFrom }
                if (overlapping.size >= limit) RecordingConflict(r, overlapping) else null
            }
        }

    /** Recordings that should be running at [now]: started and not yet past their padded end. */
    fun due(all: List<PlannedRecording>, now: Long): List<PlannedRecording> = all.filter { now >= it.recordFrom && now < it.recordUntil }

    /**
     * Next moment the service has to wake up, or null when nothing is pending. While something records, never
     * more than [WATCHDOG_MS] away: if Android stops the app mid-recording, the alarm brings it back within a
     * couple of minutes and the recording carries on in the same file, instead of the rest being lost.
     */
    fun nextWake(all: List<PlannedRecording>, now: Long): Long? {
        val next = all.flatMap { listOf(it.recordFrom, it.recordUntil) }.filter { it > now }.minOrNull()
        return if (due(all, now).isEmpty()) next else minOf(next ?: Long.MAX_VALUE, now + WATCHDOG_MS)
    }

    const val WATCHDOG_MS = 2 * 60_000L

    /** Safe, unique-enough file name: `2026-11-06 2000 - Channel - Title.ts`. */
    fun fileName(startMillis: Long, channel: String, title: String, zoneOffsetMs: Long = 0): String {
        val t = java.time.Instant.ofEpochMilli(startMillis + zoneOffsetMs).atZone(java.time.ZoneOffset.UTC)
        val stamp = "%04d-%02d-%02d %02d%02d".format(t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
        fun clean(s: String) = s.replace(Regex("""[\\/:*?"<>|\x00-\x1f]"""), " ").replace(Regex("\\s+"), " ").trim().take(60)
        return "$stamp - ${clean(channel)} - ${clean(title).ifEmpty { "Recording" }}.ts"
    }
}

/** A guide programme as the series matcher sees it. */
data class GuideProgramme(val playlistId: Long, val channelRemoteId: String, val title: String, val episode: String?, val startMillis: Long, val stopMillis: Long, val isNew: Boolean)

/**
 * Series rule: record every airing of a title. Matches on normalised title (case, punctuation and
 * "(1)"-style suffixes ignored); optionally only on the original channel and only new episodes.
 */
data class SeriesRule(val id: Long, val title: String, val playlistId: Long, val channelRemoteId: String?, val newOnly: Boolean)

object SeriesMatcher {
    fun normalize(title: String): String = title.lowercase()
        .replace(Regex("""\s*[(\[]\s*(?:\d+|new|hd|live|repeat|r)\s*[)\]]"""), "")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    fun matches(rule: SeriesRule, p: GuideProgramme): Boolean =
        p.playlistId == rule.playlistId &&
            (rule.channelRemoteId == null || rule.channelRemoteId == p.channelRemoteId) &&
            (!rule.newOnly || p.isNew) &&
            normalize(p.title) == normalize(rule.title)

    /**
     * Airings the rule should record, excluding ones already scheduled and repeats of an episode already
     * scheduled (same episode tag, or same title+start when untagged).
     */
    fun newAirings(rule: SeriesRule, guide: List<GuideProgramme>, scheduled: List<PlannedRecording>, now: Long): List<GuideProgramme> {
        val scheduledStarts = scheduled.map { it.playlistId to it.startMillis }.toSet()
        val seenEpisodes = HashSet<String>().apply { scheduled.filter { it.playlistId == rule.playlistId }.mapNotNullTo(this) { it.episode?.lowercase() } }
        return guide.filter { it.startMillis > now && matches(rule, it) }
            .sortedBy { it.startMillis }
            .filter { p ->
                if ((p.playlistId to p.startMillis) in scheduledStarts) return@filter false
                val key = p.episode?.lowercase() ?: "${p.startMillis}"
                seenEpisodes.add(key)
            }
    }
}
