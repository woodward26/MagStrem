package com.magstrem.feature.sports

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
) {
    composable<SportsRoute> { SportsHubScreen(onOpenFixture, onOpenSettings) }
    composable<FixtureRoute> { FixtureScreen(onPlayChannel, onOpenTable) }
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
fun SportsHubScreen(onOpenFixture: (String) -> Unit, onOpenSettings: () -> Unit, viewModel: SportsHubViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        when (s.configured) {
            null -> LoadingSpinner(Modifier.align(Alignment.Center))
            false -> StateMessage(
                "Set up sports data",
                "Scores and fixtures come from ESPN (unofficial, no key), football-data.org and/or TheSportsDB with your own key. Turn a source on in Sports settings.",
                Modifier.align(Alignment.Center), actionLabel = "Sports settings", onAction = onOpenSettings,
            )
            true -> LazyColumn(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item { Header(s, viewModel, onOpenSettings) }
                s.error?.let { e -> item { Text(e, color = MagColors.Warning, style = MaterialTheme.typography.bodyMedium) } }
                if (s.loading && s.fixtures.isEmpty()) item { LoadingSpinner() }
                val visible = s.visible
                val live = visible.filter { it.status.isLive }
                val mine = visible.filter { f -> viewModel.isFavorite(f.home, s.favorites) || viewModel.isFavorite(f.away, s.favorites) }
                if (live.isNotEmpty()) item { FixtureRow("Live now", live, s, onOpenFixture) }
                if (mine.isNotEmpty()) item { FixtureRow("My teams", mine, s, onOpenFixture) }
                visible.groupBy { it.league.name to it.sport }.forEach { (key, list) ->
                    item(key = "${key.first}-${key.second}") { FixtureRow("${key.first} · ${key.second.label}", list, s, onOpenFixture) }
                }
                if (!s.loading && visible.isEmpty()) item { Text("No fixtures on this day from your sports providers.", color = MagColors.TextSecondary) }
            }
        }
    }
}

@Composable
private fun Header(s: HubUiState, vm: SportsHubViewModel, onOpenSettings: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sports", style = MaterialTheme.typography.displaySmall, color = LocalMagAccent.current.color)
            Text(
                if (s.date == LocalDate.now()) "Today" else s.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)),
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
            )
            MagButton("◀ Previous day", { vm.shiftDay(-1) })
            MagButton("Today", vm::today)
            MagButton("Next day ▶", { vm.shiftDay(1) })
            MagButton("Settings", onOpenSettings)
        }
        if (s.sports.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { MagButton((if (s.sport == null) "● " else "") + "All sports", { vm.selectSport(null) }) }
                items(s.sports) { sp -> MagButton((if (s.sport == sp) "● " else "") + sp.label, { vm.selectSport(sp) }) }
            }
        }
    }
}

@Composable
private fun FixtureRow(title: String, fixtures: List<Fixture>, s: HubUiState, onOpen: (String) -> Unit) {
    Column {
        SectionTitle(title)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            items(fixtures, key = { it.id }) { f -> FixtureCard(f, f.id in s.reminders) { onOpen(f.id) } }
        }
    }
}

@Composable
fun FixtureCard(f: Fixture, reminded: Boolean, onClick: () -> Unit) {
    MagFocusSurface(onClick = onClick, modifier = Modifier.width(340.dp).height(130.dp)) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.league.name, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (reminded) Text("⏰ ", style = MaterialTheme.typography.labelMedium)
                Badge(statusLabel(f), color = if (f.status.isLive) MagColors.Live else MagColors.SurfaceRaised)
            }
            TeamLine(f.home, f.homeScore)
            TeamLine(f.away, f.awayScore)
        }
    }
}

@Composable
private fun TeamLine(t: Team, score: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Crest(t, 26)
        Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(score?.toString() ?: "", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun Crest(t: Team, size: Int) {
    if (t.badgeUrl != null) AsyncImage(t.badgeUrl, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size.dp))
    else Box(Modifier.size(size.dp).clip(RoundedCornerShape(6.dp)).background(MagColors.SurfaceRaised), contentAlignment = Alignment.Center) {
        Text(t.name.take(1), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun FixtureScreen(onPlayChannel: (Long) -> Unit, onOpenTable: (String, String) -> Unit, viewModel: FixtureViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AmbientBackground {
        val d = s.detail
        if (d == null) {
            if (s.error != null) StateMessage("Match unavailable", s.error, Modifier.align(Alignment.Center)) else LoadingSpinner(Modifier.align(Alignment.Center))
            return@AmbientBackground
        }
        val f = d.fixture
        LazyColumn(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            item {
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(listOfNotNull(f.league.name, f.round).joinToString(" · "), color = MagColors.TextSecondary)
                        if (f.broadcasts.isNotEmpty()) Text("TV: " + f.broadcasts.joinToString { it.name + (it.region?.let { r -> " (${r.uppercase()})" } ?: "") }, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            TeamBlock(f.home, viewModel.isFavorite(f.home)) { viewModel.toggleFavorite(f.home) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(f.scoreLine ?: "vs", style = MaterialTheme.typography.displaySmall)
                                Badge(statusLabel(f), color = if (f.status.isLive) MagColors.Live else MagColors.SurfaceRaised)
                            }
                            TeamBlock(f.away, viewModel.isFavorite(f.away)) { viewModel.toggleFavorite(f.away) }
                        }
                        f.venue?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MagColors.TextSecondary) }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (f.status == MatchStatus.SCHEDULED && f.startMillis > System.currentTimeMillis()) {
                                MagButton(if (f.id in s.reminders) "Cancel reminder" else "Remind me at kick-off", { viewModel.toggleReminder() })
                            }
                            MagButton("League table", { onOpenTable(f.league.id, f.league.name) })
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Where to watch")
                    when {
                        s.where == null -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { LoadingSpinner(size = 22.dp); Text("Checking your channels and guide…", color = MagColors.TextSecondary) }
                        s.where!!.isEmpty() -> Text(
                            "No channel in your playlists shows evidence of this match (guide listing or event channel). MagStrem does not guess from channel names alone.",
                            color = MagColors.TextSecondary, modifier = Modifier.width(900.dp),
                        )
                        else -> s.where!!.forEach { w ->
                            MagFocusSurface(onClick = { onPlayChannel(w.channelId) }, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ChannelLogo(w.logoUrl, w.channelName, size = 44.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text("${w.channelNumber}  ${w.channelName}", style = MaterialTheme.typography.titleMedium)
                                        Text(w.reason, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Badge(
                                        when (w.evidence) { MatchEvidence.STRONG -> "Confirmed by guide"; MatchEvidence.LIKELY -> "Likely"; MatchEvidence.POSSIBLE -> "Possible" },
                                        color = when (w.evidence) { MatchEvidence.STRONG -> MagColors.Success; MatchEvidence.LIKELY -> MagColors.SurfaceRaised; MatchEvidence.POSSIBLE -> MagColors.Surface },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Statistics")
                    d.possessionHome?.let { p -> StatBar("Possession", "$p%", "${100 - p}%", p / 100f) }
                    d.downAndDistance?.let { Text("Down & distance: $it") }
                    d.ballPossession?.let { Text("Ball: $it") }
                    if (d.stats.isEmpty()) Text("Your sports data provider does not publish statistics for this match.", color = MagColors.TextSecondary)
                    d.stats.filterNot { it.name.contains("possession", true) }.forEach { st ->
                        val h = st.home.toFloatOrNull(); val a = st.away.toFloatOrNull()
                        StatBar(st.name, st.home, st.away, if (h != null && a != null && h + a > 0) h / (h + a) else 0.5f)
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamBlock(t: Team, favorite: Boolean, onFavorite: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Crest(t, 72)
        Text(t.name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2)
        MagButton(if (favorite) "★ My team" else "☆ Follow", onFavorite)
    }
}

@Composable
private fun StatBar(name: String, home: String, away: String, homeShare: Float) {
    Column(Modifier.width(900.dp)) {
        Row { Text(home, Modifier.width(80.dp)); Text(name, Modifier.weight(1f), textAlign = TextAlign.Center, color = MagColors.TextSecondary); Text(away, Modifier.width(80.dp), textAlign = TextAlign.End) }
        Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) {
            Box(Modifier.weight(homeShare.coerceIn(0.01f, 0.99f)).fillMaxSize().background(LocalMagAccent.current.color))
            Box(Modifier.weight((1 - homeShare).coerceIn(0.01f, 0.99f)).fillMaxSize().background(MagColors.SurfaceRaised))
        }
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
            val w = Modifier.width(640.dp)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.footballData, viewModel::setFootballData, "football-data.org token" + if (s.settings.footballDataKey) " (saved)" else "", w, isPassword = true)
                if (s.settings.footballDataKey) MagButton("Clear", { viewModel.clear(SportsProviderId.FOOTBALL_DATA) })
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(s.sportsDb, viewModel::setSportsDb, "TheSportsDB key" + if (s.settings.sportsDbKey) " (saved)" else "", w, isPassword = true)
                MagButton("Use free public key", viewModel::useFreeSportsDbKey)
                if (s.settings.sportsDbKey) MagButton("Clear", { viewModel.clear(SportsProviderId.THESPORTSDB) })
            }
            TvTextField(s.feeds, viewModel::setFeeds, "Preferred feeds (country codes, e.g. uk, us, ar)", w, placeholder = "uk, us")
            Text("Channels whose names carry these prefixes (\"UK:\", \"|US|\") are listed first under Where to watch.", style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
            SettingRow("Live score overlay on channels", if (s.settings.overlayEnabled) "On" else "Off", viewModel::toggleOverlay,
                subtitle = "Shows the score in a corner when the guide shows you are watching a live match. Only data your provider publishes is shown.")
            error?.let { Text("Last provider error: $it", color = MagColors.Live) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MagButton("Save", { viewModel.save() })
                if (s.saved) Text("Saved", color = MagColors.Success)
            }
        }
    }
}
