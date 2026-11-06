package com.magstrem.core.matching

import com.magstrem.core.model.EpgChannel
import com.magstrem.core.model.EpgMappingStatus
import com.magstrem.core.model.EpgMatch

/** A playlist channel as seen by the matcher. [key] is opaque to the matcher (e.g. "playlistId:remoteId"). */
data class ChannelDescriptor(
    val key: String,
    val name: String,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val logoUrl: String? = null,
)

data class MatchThresholds(
    /** At or above this confidence a fuzzy match is applied automatically. */
    val auto: Double = 0.93,
    /** At or above this (but below [auto]) the match is stored as a suggestion for the user to confirm. */
    val suggest: Double = 0.72,
    /** If the runner-up is within this margin of the best, the best is never auto-applied. */
    val ambiguityMargin: Double = 0.03,
)

/**
 * Links playlist channels to XMLTV channels.
 *
 * Signals, strongest first:
 *  1. tvg-id equal to an XMLTV id (case-insensitive) → [EpgMappingStatus.EXACT].
 *  2. Normalised compact name equality ("BBC One HD" ≈ "BBC 1") → high confidence.
 *  3. Jaro-Winkler over compact names blended with token Dice.
 * Penalties: different "+N" timeshift, conflicting country. Weak bonus: logo file name agrees.
 *
 * Uncertain results are returned as SUGGESTED, never silently applied. Ambiguous ties are downgraded.
 * Candidate retrieval uses an inverted token index so matching 20k × 20k stays sub-quadratic.
 */
class EpgMatcher(
    epgChannels: List<EpgChannel>,
    private val thresholds: MatchThresholds = MatchThresholds(),
) {
    /** [country] comes from whichever name carries one (usually the XMLTV id suffix) and applies to all names. */
    private class Entry(val id: String, val names: List<NormalizedName>, val country: String?)

    private val byIdLower = HashMap<String, String>(epgChannels.size * 2)
    private val byCompact = HashMap<String, MutableList<Entry>>()
    private val byToken = HashMap<String, MutableList<Entry>>()

    init {
        for (epg in epgChannels) {
            byIdLower.putIfAbsent(epg.id.lowercase(), epg.id)
            val names = buildList {
                epg.displayNames.forEach { add(NameNormalizer.normalize(it)) }
                add(NameNormalizer.normalizeXmltvId(epg.id))
            }.filter { it.compact.isNotEmpty() }.distinct()
            val entry = Entry(epg.id, names, names.firstNotNullOfOrNull { it.country })
            names.forEach { n ->
                byCompact.getOrPut(n.compact) { mutableListOf() } += entry
                n.tokens.forEach { t -> if (t.length > 1 || t.first().isDigit()) byToken.getOrPut(t) { mutableListOf() } += entry }
            }
        }
    }

    fun match(channel: ChannelDescriptor): EpgMatch? {
        channel.tvgId?.trim()?.takeIf { it.isNotEmpty() }?.let { tvgId ->
            byIdLower[tvgId.lowercase()]?.let { id ->
                return EpgMatch(channel.key, id, 1.0, EpgMappingStatus.EXACT, "tvg-id")
            }
        }

        val queries = listOfNotNull(channel.name, channel.tvgName, channel.tvgId?.takeIf { it.contains('.') })
            .map { if (it == channel.tvgId) NameNormalizer.normalizeXmltvId(it) else NameNormalizer.normalize(it) }
            .filter { it.compact.isNotEmpty() }
            .distinct()
        if (queries.isEmpty()) return null
        val logoStem = channel.logoUrl?.let(::logoStem)

        val scores = HashMap<String, Pair<Double, String>>()
        for (q in queries) {
            for (entry in candidates(q)) {
                for (n in entry.names) {
                    val (score, reason) = score(q, n, n.country ?: entry.country, logoStem)
                    val prev = scores[entry.id]
                    if (prev == null || score > prev.first) scores[entry.id] = score to reason
                }
            }
        }
        val ranked = scores.entries.sortedByDescending { it.value.first }
        val best = ranked.firstOrNull() ?: return null
        val confidence = best.value.first.coerceIn(0.0, 1.0)
        if (confidence < thresholds.suggest) return null

        val runnerUp = ranked.getOrNull(1)?.value?.first ?: 0.0
        val ambiguous = confidence < 0.99 && confidence - runnerUp < thresholds.ambiguityMargin
        val status = when {
            confidence >= thresholds.auto && !ambiguous -> EpgMappingStatus.AUTO
            else -> EpgMappingStatus.SUGGESTED
        }
        val reason = best.value.second + if (ambiguous) " (ambiguous)" else ""
        return EpgMatch(channel.key, best.key, round(confidence), status, reason)
    }

    fun matchAll(channels: Sequence<ChannelDescriptor>): Sequence<EpgMatch> = channels.mapNotNull(::match)

    private fun candidates(q: NormalizedName): Set<Entry> {
        val out = LinkedHashSet<Entry>()
        byCompact[q.compact]?.let(out::addAll)
        for (t in q.tokens) {
            val posting = byToken[t] ?: continue
            // Extremely common tokens ("sports", "news") alone would explode the candidate set.
            if (posting.size <= MAX_POSTING || q.tokens.size == 1) out.addAll(posting)
        }
        return out
    }

    private fun score(q: NormalizedName, n: NormalizedName, entryCountry: String?, logoStem: String?): Pair<Double, String> {
        var reason: String
        var s = if (q.compact == n.compact) {
            reason = "name"
            0.96
        } else {
            reason = "fuzzy"
            0.55 * Similarity.jaroWinkler(q.compact, n.compact) + 0.45 * Similarity.tokenDice(q.tokens, n.tokens)
        }
        if (q.timeshiftHours != n.timeshiftHours) {
            s -= 0.35
            reason += "-timeshift"
        }
        if (q.country != null && entryCountry != null) {
            if (q.country == entryCountry) s += 0.03 else {
                s -= 0.25
                reason += "-country"
            }
        }
        if (logoStem != null && logoStem == n.compact) {
            s += 0.05
            reason += "+logo"
        }
        return s to reason
    }

    private fun logoStem(url: String): String? {
        val file = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        return NameNormalizer.normalize(file.replace('_', ' ').replace('-', ' ')).compact.takeIf { it.length >= 3 }
    }

    private fun round(v: Double) = Math.round(v * 1000) / 1000.0

    private companion object {
        const val MAX_POSTING = 400
    }
}
