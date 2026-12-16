package com.magstrem.feature.sports

import com.magstrem.core.designsystem.tvRowGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.designsystem.AmbientBackground
import com.magstrem.core.designsystem.Badge
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LoadingSpinner
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.StateMessage
import com.magstrem.core.designsystem.TvTextField
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.MatchEvidence
import com.magstrem.core.model.MatchStatus
import com.magstrem.core.model.SportsProviderId
import com.magstrem.core.model.Team
import kotlinx.serialization.Serializable
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

@Serializable data object SportsRoute
@Serializable data class FixtureRoute(val id: String)
@Serializable data class LeagueTableRoute(val leagueId: String, val name: String)
@Serializable data object SportsSettingsRoute

fun NavGraphBuilder.sportsScreens(
    onOpenFixture: (String) -> Unit,
    onOpenTable: (String, String) -> Unit,
    onPlayChannel: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    /** Plays an add-on title (an encoded media key) in the on-demand player: a highlight or replay. */
    onPlayMedia: (String) -> Unit = {},
) {
    composable<SportsRoute> { SportsHubScreen(onOpenFixture, onOpenSettings, onPlayMedia, onPlayChannel) }
    composable<FixtureRoute> { MatchCentreScreen(onPlayChannel, onOpenTable) }
    composable<LeagueTableRoute> { LeagueTableScreen() }
    composable<SportsSettingsRoute> { SportsSettingsScreen() }
}

private val timeFmt: DateFormat get() = DateFormat.getTimeInstance(DateFormat.SHORT)

fun statusLabel(f: Fixture): String = when (f.status) {
    MatchStatus.LIVE -> f.clock ?: "LIVE"
    MatchStatus.HALFTIME -> "HT"
    MatchStatus.FINISHED -> "FT"
    MatchStatus.POSTPONED -> "Postponed"
    MatchStatus.CANCELLED -> "Cancelled"
    MatchStatus.SCHEDULED -> timeFmt.format(Date(f.startMillis))
    MatchStatus.UNKNOWN -> timeFmt.format(Date(f.startMillis))
}

@Composable
fun Crest(t: Team, size: Int) {
    if (t.badgeUrl != null) AsyncImage(t.badgeUrl, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size.dp))
    else Box(Modifier.size(size.dp).clip(RoundedCornerShape(6.dp)).background(MagColors.SurfaceRaised), contentAlignment = Alignment.Center) {
        Text(t.name.take(1), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun LeagueTableScreen(viewModel: LeagueTableViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    AmbientBackground {
        val list = rows ?: run { LoadingSpinner(Modifier.align(Alignment.Center)); return@AmbientBackground }
        LazyColumn(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text(viewModel.name, style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(bottom = 12.dp)) }
            if (list.isEmpty()) item { Text(error ?: "No table published for this competition.", color = MagColors.TextSecondary) }
            else item { TableRow("#", null, "Team", "P", "W", "D", "L", "GD", "Pts", header = true) }
            items(list, key = { it.team.id }) { r ->
                val gd = if (r.goalsFor != null && r.goalsAgainst != null) "%+d".format(r.goalsFor!! - r.goalsAgainst!!) else ""
                TableRow(r.position.toString(), r.team, r.team.name, "${r.played}", "${r.won}", "${r.drawn}", "${r.lost}", gd, "${r.points}")
            }
        }
    }
}

@Composable
private fun TableRow(pos: String, team: Team?, name: String, p: String, w: String, d: String, l: String, gd: String, pts: String, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge
    MagFocusSurface(onClick = {}, modifier = Modifier.fillMaxWidth(), focusedScale = 1.01f) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pos, Modifier.width(48.dp), style = style)
            if (team != null) Crest(team, 24) else Spacer(Modifier.width(24.dp))
            Text(name, Modifier.weight(1f).padding(start = 12.dp), style = style, maxLines = 1)
            listOf(p, w, d, l, gd).forEach { Text(it, Modifier.width(64.dp), style = style, textAlign = TextAlign.End) }
            Text(pts, Modifier.width(72.dp), style = style.copy(color = LocalMagAccent.current.color), textAlign = TextAlign.End)
        }
    }
}

@Composable
fun SportsSettingsScreen(viewModel: SportsSettingsViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val error by viewModel.lastError.collectAsStateWithLifecycle()
    AmbientBackground {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = com.magstrem.core.designsystem.Spacing.PageHorizontal, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Sports data", style = MaterialTheme.typography.displaySmall)
            Text(
                "Keyed sources: football-data.org (free plan: top football leagues, 10 requests/min, no live minute or statistics). " +
                    "TheSportsDB (many sports; free public key \"123\" with 30 requests/min; live scores need a premium key).",
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, modifier = Modifier.width(1000.dp),
            )
            SettingRow(
                "ESPN (unofficial feed)", if (s.settings.espnEnabled) "On" else "Off", viewModel::toggleEspn,
                subtitle = "No key needed. Live clocks, stats, broadcasters, and down & distance for American football. " +
                    "This is ESPN's undocumented website data: it can change or stop without notice, and ESPN's terms restrict commercial reuse.",
            )
            SettingRow(
                "MLB and NHL league feeds", if (s.settings.leagueFeedsEnabled) "On" else "Off", viewModel::toggleLeagueFeeds,
                subtitle = "No key needed. Straight from the two leagues' own app feeds: every regional and national TV network per game, " +
                    "the count, outs and runners in baseball, goals, assists and shots in hockey, and standings. Like ESPN's, these feeds are undocumented, " +
                    "can change without notice, and the leagues allow personal, non-commercial use only.",
            )
            val w = Modifier.width(640.dp)
            Row(Modifier.tvRowGroup(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.footballData, viewModel::setFootballData, "football-data.org token" + if (s.settings.footballDataKey) " (saved)" else "", w, isPassword = true)
                if (s.settings.footballDataKey) MagButton("Clear", { viewModel.clear(SportsProviderId.FOOTBALL_DATA) })
            }
            Row(Modifier.tvRowGroup(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.sportsDb, viewModel::setSportsDb, "TheSportsDB key" + if (s.settings.sportsDbKey) " (saved)" else "", w, isPassword = true)
                MagButton("Use free public key", viewModel::useFreeSportsDbKey)
                if (s.settings.sportsDbKey) MagButton("Clear", { viewModel.clear(SportsProviderId.THESPORTSDB) })
            }
            TvTextField(s.feeds, viewModel::setFeeds, "Preferred feeds (country codes, e.g. uk, us, ar)", w, placeholder = "uk, us")
            Text("Channels whose names carry these prefixes (\"UK:\", \"|US|\") are listed first under Where to watch.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            SettingRow("Live score overlay on channels", if (s.settings.overlayEnabled) "On" else "Off", viewModel::toggleOverlay,
                subtitle = "Shows the score in a corner when the guide shows you are watching a live match. Only data your provider publishes is shown.")
            SettingRow(
                "Auto-open Fan View on matched games", if (s.fanViewAutoOpen) "On" else "Off", viewModel::toggleFanViewAutoOpen,
                subtitle = "Fan View puts the live game's stats beside a smaller picture when the programme you watch is a game we can match. Off: it is offered with a short note; open it with the green button or Fan View in the controls.",
            )
            SettingRow(
                "Fan View split", "${s.fanViewSplit} / ${100 - s.fanViewSplit}", viewModel::cycleFanViewSplit,
                subtitle = "How much of the width the picture keeps in Fan View; the stats get the rest.",
            )
            SettingRow(
                "Spoiler-free", if (s.hideScores) "On: scores hidden" else "Off", viewModel::toggleHideScores,
                subtitle = "Hides every score: the ticker (games only, no headlines), sports pages, Home, the player's score and live games, and goal alerts. " +
                    "The match page still lists the channels showing the game.",
            )
            SettingRow(
                "Score ticker", if (s.tickerEnabled) "On" else "Off", viewModel::toggleTicker,
                subtitle = "Scores and headlines scrolling across Home, the guide, Live TV and Sports. Hidden while you watch full screen, " +
                    "unless it is set to show over live channels. From ESPN's public site data, so it needs the ESPN source on.",
            )
            if (s.tickerEnabled) {
                SettingRow(
                    "Ticker over live channels", if (s.tickerLook.overChannels) "On" else "Off", viewModel::toggleTickerOverChannels,
                    subtitle = "Keeps the ticker on while you watch a channel full screen (not films, series or catch-up). It steps aside while " +
                        "the player's controls, lists or channel banner are up. Fetches scores once a minute while showing.",
                )
                SettingRow(
                    "Ticker position", s.tickerLook.position.label, viewModel::cycleTickerPosition,
                    subtitle = "Across the bottom or the top, or a shorter box in the bottom left or right corner. Over a channel, the top keeps it clear of subtitles.",
                )
                SettingRow(
                    "Ticker background", s.tickerLook.opacity.label, viewModel::cycleTickerOpacity,
                    subtitle = "Solid, or see-through so the picture shows behind it. The text is brightened when see-through, so it stays readable even on a white picture.",
                )
                Text("Show in the ticker", style = MaterialTheme.typography.titleSmall, color = MagColors.TextSecondary)
                com.magstrem.core.designsystem.TvLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)) {
                    items(com.magstrem.core.model.TickerFeed.entries.size) { i ->
                        val f = com.magstrem.core.model.TickerFeed.entries[i]
                        com.magstrem.core.designsystem.MagChip((if (f in s.tickerFeeds) "✓  " else "") + f.label, selected = f in s.tickerFeeds, onClick = { viewModel.toggleTickerFeed(f) })
                    }
                }
            }
            error?.let { Text("Last provider error: $it", color = MagColors.Live) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MagButton("Save", { viewModel.save() })
                if (s.saved) Text("Saved", color = MagColors.Success)
            }
        }
    }
}
