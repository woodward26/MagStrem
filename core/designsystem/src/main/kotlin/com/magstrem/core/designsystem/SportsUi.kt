package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.Team
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** Short code for a team ("KC", "MCI"): the provider's abbreviation when it has one. */
fun Team.abbr(): String =
    alternates.firstOrNull { a -> a.length in 2..4 && a.all { it.isUpperCase() || it.isDigit() } }
        ?: shortName?.takeIf { it.length <= 4 }?.uppercase()
        ?: name.filter { it.isLetter() }.take(3).uppercase()

/** "74'", "HT", "Final", "10:00 PM", "Sat 3:00 PM". */
fun Fixture.statusText(zone: ZoneId = ZoneId.systemDefault()): String = when (status) {
    MatchStatus.LIVE -> clock ?: "Live"
    MatchStatus.HALFTIME -> "HT"
    MatchStatus.FINISHED -> "Final"
    MatchStatus.POSTPONED -> "Postponed"
    MatchStatus.CANCELLED -> "Cancelled"
    else -> kickoffText(zone)
}

fun Fixture.kickoffText(zone: ZoneId = ZoneId.systemDefault()): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(startMillis))
    val day = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (day) {
        today -> time
        today.plusDays(1) -> "Tomorrow $time"
        else -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) + " $time"
    }
}

val Fixture.isLiveNow: Boolean get() = status == MatchStatus.LIVE || status == MatchStatus.HALFTIME

/** "Arsenal v Man City": short names keep the big titles readable. */
fun Fixture.shortTitle(): String = "${home.shortName ?: home.name} v ${away.shortName ?: away.name}"

/**
 * Score card from the sports hub reference: league + state on top, both teams with crests and scores (the
 * trailing side dimmed), and a footer with where to watch and what OK does.
 */
@Composable
fun ScoreCard(
    fixture: Fixture,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    footer: String? = null,
    action: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val started = fixture.homeScore != null && fixture.awayScore != null && !LocalHideScores.current
    val homeLeads = started && fixture.homeScore!! > fixture.awayScore!!
    val awayLeads = started && fixture.awayScore!! > fixture.homeScore!!
    MagFocusSurface(focusedScale = FocusSpec.CARD_SCALE, onClick = onClick, onLongClick = onLongClick, container = MagColors.S1, border = MagColors.Line, shape = RoundedCornerShape(4.dp), modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Tag(fixture.league.name, Modifier.weight(1f))
                if (fixture.isLiveNow) { LiveBadge(); Spacer(Modifier.width(5.dp)) }
                Tag(fixture.statusText())
            }
            TeamLine(fixture.home, fixture.homeScore, dim = awayLeads, started = started)
            TeamLine(fixture.away, fixture.awayScore, dim = homeLeads, started = started)
            if (footer != null || action != null) {
                Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(1.dp).background(if (LocalMagFocused.current) MagColors.scrim(0.13f) else MagColors.Line))
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(footer.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (action != null) Text(action, style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TeamLine(team: Team, score: Int?, dim: Boolean, started: Boolean) {
    // Big crests: the logo is how most viewers spot their team from the sofa, before reading the name.
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        TeamCrest(team.abbr(), team.badgeUrl, size = 36.dp, teamColor = team.color)
        Text(
            team.shortName ?: team.name, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
            color = if (dim) MagColors.TextSecondary else MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Text(if (started) score.toString() else "–", style = MagType.Score, color = if (dim) MagColors.TextSecondary else MagColors.TextPrimary)
    }
}

/**
 * Spoiler-free mode: true when the viewer asked never to see a score. Everything that shows a score, a
 * leader, a scoring play or a result headline reads it (provided by the app shell from the settings).
 */
val LocalHideScores = androidx.compose.runtime.compositionLocalOf { false }

/** How far Left / Right and Rewind / Fast forward skip in the players (provided by the app shell from the settings). */
val LocalSkipSteps = androidx.compose.runtime.compositionLocalOf { com.magstrem.core.model.SkipSteps() }

/** The fixture's score line, or null in spoiler-free mode. */
@androidx.compose.runtime.Composable
fun Fixture.visibleScoreLine(): String? = if (LocalHideScores.current) null else scoreLine

/** Compact score line for overlays: "KC 17 – 14 DEN". */
fun Fixture.scoreBug(): String =
    if (homeScore != null && awayScore != null) "${home.abbr()} $homeScore – $awayScore ${away.abbr()}" else "${home.abbr()} v ${away.abbr()}"

/**
 * A live game's score as a small pill: "LAL 94 – 97 DET · Q4 4:48". Spoiler-free: only that it is live and
 * who plays ("LIVE · LAL v DET").
 */
@androidx.compose.runtime.Composable
fun LiveScorePill(game: Fixture, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier, large: Boolean = false, logos: Boolean = false) {
    val hidden = LocalHideScores.current || game.scoreLine == null
    val score = if (hidden) "${game.home.abbr()} v ${game.away.abbr()}" else game.scoreBug()
    val fontSize = if (large) 13.sp else 12.sp
    // A distinct dark pill on any background: a red live dot, the score in white (tabular figures, so digits do not
    // jump as it changes), the game clock in the secondary colour.
    Row(
        modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f), androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(if (large) 7.dp else 6.dp).background(MagColors.Live, androidx.compose.foundation.shape.CircleShape))
        // The home team's crest before its code, the away team's after: "(crest) LAL 94 – 97 DET (crest)".
        if (logos) TeamCrest(game.home.abbr(), game.home.badgeUrl, size = if (large) 18.dp else 15.dp, teamColor = game.home.color)
        androidx.tv.material3.Text(
            score, maxLines = 1, softWrap = false,
            style = androidx.tv.material3.MaterialTheme.typography.labelSmall.copy(fontSize = fontSize, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = 0.sp),
            color = androidx.compose.ui.graphics.Color.White,
        )
        if (logos) TeamCrest(game.away.abbr(), game.away.badgeUrl, size = if (large) 18.dp else 15.dp, teamColor = game.away.color)
        if (!hidden) game.clock?.let {
            androidx.tv.material3.Text(
                it, maxLines = 1, softWrap = false,
                style = androidx.tv.material3.MaterialTheme.typography.labelSmall.copy(fontSize = fontSize, fontFeatureSettings = "tnum", letterSpacing = 0.sp),
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
            )
        }
    }
}

/** A team colour as published ("#rrggbb" or "rrggbb") as an opaque colour, or null. */
fun teamColorOrNull(hex: String?): androidx.compose.ui.graphics.Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    if (h.length != 6) return null
    return h.toLongOrNull(16)?.let { androidx.compose.ui.graphics.Color(0xFF000000L or it) }
}
