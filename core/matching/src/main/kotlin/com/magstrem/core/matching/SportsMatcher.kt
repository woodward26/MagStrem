package com.magstrem.core.matching

import com.magstrem.core.model.Fixture
import com.magstrem.core.model.Team

/**
 * Which live game a guide programme is about, from its own words: "MLB Baseball: Yankees vs Red Sox", "Boston Red Sox
 * at New York Yankees", "NBA: Lakers @ Pistons". IPTV streams carry no game ids, so the programme title (else its
 * description) is split into its two sides and each side is matched against the teams of the games on the
 * schedule: full name, short name, alternates, or the nickname ("Yankees", "Red Sox"). Both sides must match the same
 * game, in either order; one side is never enough (half the guide says "Yankees" on a Yankees magazine show).
 */
object SportsMatcher {
    /** The separators between two sides, longest first; " v " needs spaces so "TV" or "Live" never split. */
    private val versus = Regex("""\s+(?:vs\.?|v\.?|versus|at|@|x|-|–|—)\s+""", RegexOption.IGNORE_CASE)
    private val trailing = Regex("""\s*(?:\(.*?\)|\[.*?]|\blive\b|\breplay\b|\bhighlights\b|\bpre-?game\b|\bpost-?game\b|,.*)\s*$""", RegexOption.IGNORE_CASE)

    /** The two sides a title names, or null when it does not read as "A vs B". */
    fun teamsIn(text: String): Pair<String, String>? {
        // "MLB Baseball: Yankees vs Red Sox" → the part after the league label.
        val body = text.substringAfterLast(':').trim().ifEmpty { return null }
        val parts = body.split(versus, limit = 2).map { it.replace(trailing, "").trim() }
        if (parts.size != 2 || parts.any { it.length < 3 }) return null
        return parts[0] to parts[1]
    }

    /**
     * The game in [fixtures] whose two teams the programme names; live games first when two games match (a
     * double-header), then the one starting closest to [now].
     */
    fun match(title: String, description: String?, fixtures: List<Fixture>, now: Long = System.currentTimeMillis()): Fixture? {
        val sides = teamsIn(title) ?: description?.let { d -> d.split('.', '\n').firstNotNullOfOrNull { teamsIn(it) } } ?: return null
        val a = TeamForms.tokens(sides.first)
        val b = TeamForms.tokens(sides.second)
        return fixtures.filter { f ->
            (names(f.home, a) && names(f.away, b)) || (names(f.away, a) && names(f.home, b))
        }.minWithOrNull(compareBy<Fixture> { if (it.status.isLive) 0 else 1 }.thenBy { kotlin.math.abs(it.startMillis - now) })
    }

    /** True when the words of one side ([side]) name [team]. */
    internal fun names(team: Team, side: List<String>): Boolean {
        if (side.isEmpty()) return false
        val forms = TeamForms.of(team) + nicknames(team)
        // The side contains a form ("New York Yankees" contains "yankees"), or the side is a whole part of the team's
        // name ("Red Sox" in "Boston Red Sox").
        return forms.any { side.containsPhrase(it) } ||
            (side.sumOf { it.length } >= 4 && TeamForms.tokens(team.name).containsPhrase(side))
    }

    /** "New York Yankees" → [yankees], [york yankees]; "Boston Red Sox" → [sox] is too short, [red sox] kept. */
    private fun nicknames(team: Team): Set<List<String>> {
        val t = TeamForms.tokens(team.name)
        if (t.size < 2) return emptySet()
        return setOf(t.takeLast(1), t.takeLast(2)).filter { it.size > 1 || it.first().length >= 4 }.toSet()
    }
}
