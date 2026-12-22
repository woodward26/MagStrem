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
    /** The programme's title: which show it belongs to. */
    val title: String = "",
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
data class GuideProgramme(
    val playlistId: Long,
    val channelRemoteId: String,
    val title: String,
    val episode: String?,
    val startMillis: Long,
    val stopMillis: Long,
    val isNew: Boolean,
    /** The episode's own title, or what the guide adds to the title ("Harbour City v Riverside"). */
    val subTitle: String? = null,
)

/**
 * Series rule: record every airing of a title. Matches on normalised title (case, punctuation and
 * "(1)"-style suffixes ignored); optionally only on the original channel and only new episodes. [byWord]: [title] is a
 * word (or a few) that the programme's title or episode title has to contain instead.
 */
data class SeriesRule(
    val id: Long,
    val title: String,
    val playlistId: Long,
    val channelRemoteId: String?,
    val newOnly: Boolean,
    val byWord: Boolean = false,
    val prePaddingMs: Long = 0,
    val postPaddingMs: Long = 0,
)

object SeriesMatcher {
    fun normalize(title: String): String = title.lowercase()
        .replace(Regex("""\s*[(\[]\s*(?:\d+|new|hd|live|repeat|r)\s*[)\]]"""), "")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    fun matches(rule: SeriesRule, p: GuideProgramme): Boolean =
        p.playlistId == rule.playlistId &&
            (rule.channelRemoteId == null || rule.channelRemoteId == p.channelRemoteId) &&
            (!rule.newOnly || p.isNew) &&
            (if (rule.byWord) hasWord(p.title, rule.title) || p.subTitle?.let { hasWord(it, rule.title) } == true else normalize(p.title) == normalize(rule.title))

    /** [word] as whole words, in this order, somewhere in [text]. A blank word is in nothing. */
    private fun hasWord(text: String, word: String): Boolean {
        val w = normalize(word)
        return w.isNotEmpty() && " ${normalize(text)} ".contains(" $w ")
    }

    /**
     * Airings the rule should record. An airing is left out when [known] (scheduled, recorded, or cancelled by the
     * viewer) already holds the same show with the same episode tag, or the same show starting at the same time (one
     * show on an HD and an SD channel). Another show with the same tag or start time is no reason to leave one out.
     *
     * A word can match many programmes at once, so a word rule is held to [maxAtOnce] recordings running together,
     * counting what is planned already ([busy]). An airing left out for that is not used up: a later repeat is taken.
     */
    fun newAirings(
        rule: SeriesRule, guide: List<GuideProgramme>, known: List<PlannedRecording>, now: Long,
        busy: List<PlannedRecording> = emptyList(), maxAtOnce: Int = Int.MAX_VALUE,
    ): List<GuideProgramme> {
        val seen = HashSet<String>()
        for (k in known) if (k.playlistId == rule.playlistId) seen += keys(k.title, k.episode, k.startMillis)
        val windows = busy.filter { it.playlistId == rule.playlistId }.mapTo(ArrayList()) { it.recordFrom to it.recordUntil }
        return guide.filter { it.startMillis > now && matches(rule, it) }
            .sortedBy { it.startMillis }
            .filter { p ->
                val keys = keys(p.title, p.episode, p.startMillis)
                if (keys.any { it in seen }) return@filter false
                val from = p.startMillis - rule.prePaddingMs
                val until = p.stopMillis + rule.postPaddingMs
                if (windows.count { (a, b) -> a < until && b > from } >= maxAtOnce) return@filter false
                windows += from to until
                seen.addAll(keys)
            }
    }

    /** What tells one airing's programme from another: the show with its start, and with its episode tag when it has one. */
    private fun keys(title: String, episode: String?, start: Long): List<String> {
        val show = normalize(title)
        return listOfNotNull("$show@$start", episode?.trim()?.lowercase()?.ifEmpty { null }?.let { "$show#$it" })
    }
}
