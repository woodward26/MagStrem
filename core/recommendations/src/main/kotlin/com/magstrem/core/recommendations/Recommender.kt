package com.magstrem.core.recommendations

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

enum class WatchKind { CHANNEL, MEDIA }

/** One viewing session, as stored locally (never uploaded). [categories]: channel group or media genres. */
data class WatchEvent(
    val kind: WatchKind,
    val key: String,
    val title: String,
    val categories: List<String>,
    val startedAt: Long,
    val durationMs: Long,
)

/** Something that could be recommended (a channel in the playlist, a title in a library). */
data class Candidate(val kind: WatchKind, val key: String, val title: String, val categories: List<String>, val alreadyWatched: Boolean = false)

data class Recommendation(val key: String, val title: String, val score: Double, val reason: String)

/** Extension point: other engines (e.g. an opt-in cloud service) can implement this; the local one is the default. */
interface RecommendationProvider {
    val id: String
    fun channelsForNow(history: List<WatchEvent>, candidates: List<Candidate>, now: Long, zone: ZoneId, limit: Int): List<Recommendation>
    fun media(history: List<WatchEvent>, candidates: List<Candidate>, now: Long, limit: Int): List<Recommendation>
}

/**
 * Local recommendation engine. Everything is computed on the TV from the viewer's own history; no model, no
 * network. Signals:
 *  - **time of day**: a channel's past sessions near the current hour (circular distance, Gaussian kernel,
 *    weekday/weekend aware) weighted by minutes watched;
 *  - **recency**: every session decays with a 21-day half-life, so habits can change;
 *  - **taste**: category/genre affinity from what was watched (duration-weighted, capped per session so one
 *    long binge does not dominate), used to rank titles not yet watched;
 *  - **because you watched**: the most recent title sharing the most genres explains a recommendation.
 * Every recommendation carries a plain-language reason.
 */
class LocalRecommender(private val halfLifeDays: Double = 21.0) : RecommendationProvider {
    override val id = "local"

    private fun recency(event: WatchEvent, now: Long): Double {
        val days = (now - event.startedAt).coerceAtLeast(0) / 86_400_000.0
        return 0.5.pow(days / halfLifeDays)
    }

    /** Minutes, saturating: 10 min counts a lot more than 1, 3 h not much more than 1 h. */
    private fun engagement(event: WatchEvent): Double = ln(1.0 + min(event.durationMs, 3 * 3_600_000L) / 60_000.0)

    override fun channelsForNow(history: List<WatchEvent>, candidates: List<Candidate>, now: Long, zone: ZoneId, limit: Int): List<Recommendation> {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val hourNow = t.hour + t.minute / 60.0
        val weekendNow = t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY
        val byKey = candidates.filter { it.kind == WatchKind.CHANNEL }.associateBy { it.key }
        val scores = HashMap<String, Double>()
        val peakHour = HashMap<String, MutableMap<Int, Double>>()
        val dayType = HashMap<String, DoubleArray>() // [weekday, weekend] weight
        for (e in history) {
            if (e.kind != WatchKind.CHANNEL || e.key !in byKey || e.durationMs < MIN_SESSION_MS) continue
            val et = Instant.ofEpochMilli(e.startedAt).atZone(zone)
            val h = et.hour + et.minute / 60.0
            val d = abs(h - hourNow).let { min(it, 24 - it) }
            val kernel = exp(-(d * d) / (2 * 1.5 * 1.5)) // ~1.5 h width
            val sameDayType = ((et.dayOfWeek == DayOfWeek.SATURDAY || et.dayOfWeek == DayOfWeek.SUNDAY) == weekendNow)
            val w = engagement(e) * recency(e, now) * kernel * (if (sameDayType) 1.0 else 0.6)
            scores[e.key] = (scores[e.key] ?: 0.0) + w
            peakHour.getOrPut(e.key) { HashMap() }.merge(et.hour, engagement(e) * recency(e, now), Double::plus)
            val weekend = et.dayOfWeek == DayOfWeek.SATURDAY || et.dayOfWeek == DayOfWeek.SUNDAY
            dayType.getOrPut(e.key) { DoubleArray(2) }[if (weekend) 1 else 0] += engagement(e) * recency(e, now)
        }
        return scores.entries.filter { it.value >= MIN_CHANNEL_SCORE }.sortedByDescending { it.value }.take(limit).map { (key, score) ->
            val hour = peakHour[key]!!.maxBy { it.value }.key
            // The qualifier describes the habit itself, not today.
            val (wd, we) = dayType.getValue(key).let { it[0] to it[1] }
            val weekendShare = we / (wd + we)
            val qualifier = when {
                weekendShare >= 0.7 -> " at weekends"
                weekendShare <= 0.3 -> " on weekdays"
                else -> ""
            }
            Recommendation(key, byKey.getValue(key).title, score, "You often watch this around ${hourLabel(hour)}$qualifier")
        }
    }

    override fun media(history: List<WatchEvent>, candidates: List<Candidate>, now: Long, limit: Int): List<Recommendation> {
        val affinity = categoryAffinity(history, now)
        if (affinity.isEmpty()) return emptyList()
        val recentMedia = history.filter { it.kind == WatchKind.MEDIA && it.categories.isNotEmpty() && it.durationMs >= MIN_SESSION_MS }
            .sortedByDescending { it.startedAt }.distinctBy { it.key }.take(20)
        val watchedKeys = history.filter { it.kind == WatchKind.MEDIA }.map { it.key }.toSet()
        return candidates.asSequence()
            .filter { it.kind == WatchKind.MEDIA && !it.alreadyWatched && it.key !in watchedKeys && it.categories.isNotEmpty() }
            .map { c ->
                // Mean affinity of its genres, with a small bonus for matching several.
                val hits = c.categories.mapNotNull { affinity[it.lowercase()] }
                val score = if (hits.isEmpty()) 0.0 else hits.sum() / c.categories.size + 0.05 * (hits.size - 1)
                c to score
            }
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (c, score) ->
                val lower = c.categories.map { it.lowercase() }.toSet()
                val because = recentMedia.maxByOrNull { e -> e.categories.count { it.lowercase() in lower } }
                    ?.takeIf { e -> e.categories.count { it.lowercase() in lower } >= 2 }
                val top = c.categories.maxBy { affinity[it.lowercase()] ?: 0.0 }
                Recommendation(c.key, c.title, score, if (because != null) "Because you watched ${because.title}" else "Because you like $top")
            }.toList()
    }

    /** Normalised (max = 1) category weights from history. */
    fun categoryAffinity(history: List<WatchEvent>, now: Long): Map<String, Double> {
        val acc = HashMap<String, Double>()
        for (e in history) {
            if (e.durationMs < MIN_SESSION_MS || e.categories.isEmpty()) continue
            val share = engagement(e) * recency(e, now) / e.categories.size
            e.categories.forEach { acc.merge(it.lowercase(), share, Double::plus) }
        }
        val max = acc.values.maxOrNull() ?: return emptyMap()
        return acc.mapValues { it.value / max }
    }

    private fun hourLabel(h: Int): String = when (h) {
        0 -> "midnight"
        12 -> "noon"
        in 1..11 -> "$h am"
        else -> "${h - 12} pm"
    }

    companion object {
        /** Zapping past a channel is not a preference. */
        const val MIN_SESSION_MS = 2 * 60_000L
        private const val MIN_CHANNEL_SCORE = 0.5
    }
}

/**
 * The "Because you watched …" row: the largest group of recommendations that share that reason (at least [min] of
 * them), as the row's title and its items; null when there is none (no history yet, or only genre-based picks).
 */
object BecauseYouWatched {
    const val PREFIX = "Because you watched "

    fun <T> pick(items: List<T>, reason: (T) -> String, min: Int = 2): Pair<String, List<T>>? =
        items.groupBy(reason).filterKeys { it.startsWith(PREFIX) }.maxByOrNull { it.value.size }
            ?.takeIf { it.value.size >= min }?.toPair()
}
