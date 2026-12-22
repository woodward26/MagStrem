package com.magstrem.core.matching

import com.magstrem.core.model.Fixture
import com.magstrem.core.model.League
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.Team
import java.text.Normalizer

/** A channel as the fixture matcher sees it. */
data class SportsChannel(
    val channelId: Long,
    val name: String,
    val number: Int,
    val logoUrl: String?,
    val group: String? = null,
    /** The picture it really played at here ("1080p50"), when it has. */
    val played: String? = null,
)

/** A guide programme on a channel near kick-off. */
data class SportsGuideEntry(
    val channelId: Long,
    val title: String,
    val subTitle: String?,
    val description: String?,
    val categories: List<String>,
    val startMillis: Long,
    val stopMillis: Long,
)

data class FixtureChannelMatch(
    val channelId: Long,
    val confidence: Double,
    val evidence: MatchEvidence,
    val reason: String,
    /** True when the channel's own guide shows the game (the strongest kind of evidence the app has). */
    val fromGuide: Boolean = false,
)

/**
 * Finds channels that are actually showing a fixture, from evidence only:
 *  - a guide programme airing at kick-off that names both teams (strong), one team plus the
 *    competition or a sports category (likely), or only the competition (possible);
 *  - an IPTV "event channel" whose name names both teams (strong);
 *  - a broadcaster the sports data lists for the fixture, matching the channel name and region (likely,
 *    below any guide evidence).
 * A channel is never suggested because of its brand alone ("Sports Network 1"): that would be a guess.
 * The guide outranks a listed broadcaster, and a listed broadcaster whose own guide shows something else at
 * that time (a news programme, another game) is not suggested at all. Event channels keep their place: their
 * guide is often a placeholder.
 *
 * For a game in progress, [now] also counts: whatever the guide has on air now, even when the programme
 * started well before the provider's kick-off time (pre-game shows run into the game).
 * Channels from the viewer's preferred feeds (country/language prefixes) rank first among equals. Radio stations are
 * left out whatever they broadcast: a game is something to watch.
 */
class FixtureChannelMatcher(private val preferredFeeds: Set<String> = emptySet()) {

    fun match(fixture: Fixture, channels: List<SportsChannel>, guide: List<SportsGuideEntry>, now: Long = System.currentTimeMillis()): List<FixtureChannelMatch> {
        val home = TeamForms.of(fixture.home)
        val away = TeamForms.of(fixture.away)
        val league = TeamForms.league(fixture.league)
        val windowStart = fixture.startMillis - 15 * 60_000
        val windowEnd = fixture.startMillis + 30 * 60_000
        val best = HashMap<Long, FixtureChannelMatch>()
        val radio = channels.filter { RadioChannels.isRadio(it.name, it.group, it.played) }.mapTo(HashSet()) { it.channelId }

        fun offer(m: FixtureChannelMatch) {
            if (m.channelId in radio) return
            val prev = best[m.channelId]
            if (prev == null || m.confidence > prev.confidence) best[m.channelId] = m
        }

        val live = fixture.status.isLive
        // Channels whose guide has something on at the moment that matters, and whether it is this game.
        val guideSays = HashMap<Long, Boolean>()
        for (g in guide) {
            val atKickOff = g.startMillis <= fixture.startMillis + 10 * 60_000 && g.stopMillis > fixture.startMillis &&
                g.stopMillis > windowStart && g.startMillis < windowEnd
            val onNow = live && g.startMillis <= now && g.stopMillis > now
            // The programme must cover kick-off (or, for a game in progress, be on now), not merely touch it.
            if (!atKickOff && !onNow) continue
            val text = TeamForms.tokens(listOfNotNull(g.title, g.subTitle, g.description).joinToString(" "))
            val h = home.any { text.containsPhrase(it) }
            val a = away.any { text.containsPhrase(it) }
            val l = league.any { text.containsPhrase(it) }
            val sporty = g.categories.any { c -> SPORT_CATEGORIES.any { c.contains(it, ignoreCase = true) } }
            val label = "Guide: “${g.title}”"
            guideSays[g.channelId] = (guideSays[g.channelId] ?: false) || h || a
            when {
                h && a -> offer(FixtureChannelMatch(g.channelId, 0.95, MatchEvidence.STRONG, label, fromGuide = true))
                (h || a) && (l || sporty) -> offer(FixtureChannelMatch(g.channelId, if (l) 0.8 else 0.7, MatchEvidence.LIKELY, label, fromGuide = true))
                l && !h && !a -> offer(FixtureChannelMatch(g.channelId, 0.5, MatchEvidence.POSSIBLE, "$label (competition only)", fromGuide = true))
            }
        }
        // A channel whose guide shows something else then is not showing this game, whatever its name says.
        fun contradicted(channelId: Long) = guideSays[channelId] == false
        val broadcasters = fixture.broadcasts.mapNotNull { b ->
            NameNormalizer.normalize(b.name).compact.takeIf { it.length >= 2 }?.let { it to b }
        }
        for (c in channels) {
            val text = TeamForms.tokens(c.name)
            if (home.any { text.containsPhrase(it) } && away.any { text.containsPhrase(it) }) {
                offer(FixtureChannelMatch(c.channelId, 0.9, MatchEvidence.STRONG, "Event channel: ${c.name}"))
            }
            // The data source names this broadcaster for the fixture: evidence, not a brand guess.
            val n = NameNormalizer.normalize(c.name)
            broadcasters.firstOrNull { (compact, b) ->
                compact == n.compact && (b.region == null || n.country == null || b.region.equals(n.country, ignoreCase = true))
            }?.takeUnless { contradicted(c.channelId) }?.let { (_, b) -> offer(FixtureChannelMatch(c.channelId, 0.68, MatchEvidence.LIKELY, "Listed broadcaster: ${b.name}" + (b.region?.let { " (${it.uppercase()})" } ?: ""))) }
        }

        val byId = channels.associateBy { it.channelId }
        return best.values
            .map { m ->
                val feed = byId[m.channelId]?.let { NameNormalizer.normalize(it.name).country }
                if (feed != null && feed in preferredFeeds) m.copy(confidence = minOf(1.0, m.confidence + 0.03)) else m
            }
            .sortedWith(
                compareByDescending<FixtureChannelMatch> { it.confidence }
                    .thenBy { m -> if (byId[m.channelId]?.let { NameNormalizer.normalize(it.name).country } in preferredFeeds) 0 else 1 }
                    .thenBy { byId[it.channelId]?.number ?: Int.MAX_VALUE },
            )
    }

    private companion object {
        val SPORT_CATEGORIES = listOf("sport", "football", "soccer", "basketball", "hockey", "baseball", "tennis", "rugby", "cricket", "motor", "fútbol", "fußball", "calcio")
    }
}

/** Normalised name forms used for whole-phrase matching in free text. */
internal object TeamForms {
    private val generic = setOf("fc", "afc", "cf", "sc", "ac", "club", "calcio", "the", "sv", "fk", "bk", "if", "cd", "ud", "ssc", "ss", "as", "vfl", "vfb", "1")
    private val countryAdjectives = setOf("english", "spanish", "german", "italian", "french", "dutch", "portuguese", "scottish", "american", "uefa", "fifa")
    private val separators = Regex("""[^\p{L}\p{N}]+""")
    private val marks = Regex("""\p{Mn}+""")

    /** "N.E.C.", "A.C. Milan", "A.C.Milan": single letters, each with a dot (the last one may go without). */
    private val initials = Regex("""(?<![\p{L}\p{N}])(?:\p{L}\.){2,}(?:\p{L}(?![\p{L}\p{N}]))?""")

    /** Lower-case words without accents; dotted initials are one word ("N.E.C." and "NEC" are the same). */
    fun tokens(text: String): List<String> =
        initials.replace(Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "")) { it.value.replace(".", "") + " " }
            .lowercase().split(separators).filter { it.isNotEmpty() }

    /** A whole name written as initials ("N.E.C."): short, but no accident, unlike a three-letter code. */
    private fun isInitials(name: String) = name.trim().let { n -> n.length >= 5 && initials.matchEntire(n) != null }

    fun of(team: Team): Set<List<String>> {
        val names = listOf(team.name) + listOfNotNull(team.shortName) + team.alternates
        return names.flatMap { n ->
            val t = tokens(n)
            val core = t.filter { it !in generic }
            // Single short tokens ("ARS", "Inter") are too ambiguous on their own unless 4+ letters.
            listOf(t, core).filter { it.isNotEmpty() && (it.size > 1 || it.first().length >= 4 || isInitials(n)) }
        }.toSet()
    }

    fun league(league: League): Set<List<String>> {
        val t = tokens(league.name)
        val forms = mutableSetOf(t)
        if (t.size > 2 && t.first() in countryAdjectives) forms += t.drop(1)
        return forms.filter { it.size > 1 || (it.firstOrNull()?.length ?: 0) >= 5 }.toSet()
    }
}

/** True when [phrase] appears as consecutive whole tokens. */
internal fun List<String>.containsPhrase(phrase: List<String>): Boolean {
    if (phrase.isEmpty() || phrase.size > size) return false
    for (i in 0..size - phrase.size) {
        var ok = true
        for (j in phrase.indices) if (this[i + j] != phrase[j]) { ok = false; break }
        if (ok) return true
    }
    return false
}
