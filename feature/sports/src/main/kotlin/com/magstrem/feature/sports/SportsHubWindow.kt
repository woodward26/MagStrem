package com.magstrem.feature.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.ChannelLogo
import com.magstrem.core.designsystem.LiveBadge
import com.magstrem.core.designsystem.LocalHideScores
import com.magstrem.core.designsystem.LocalMagFocused
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.TeamCrest
import com.magstrem.core.designsystem.abbr
import com.magstrem.core.designsystem.isLiveNow
import com.magstrem.core.designsystem.statusText
import com.magstrem.core.model.ChannelSuggestion
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.Sport
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamLine
import com.magstrem.core.model.metaLine

/**
 * The game window: the featured game playing on one of the viewer's channels. OK opens it full screen (the running
 * player goes along); Back from full screen brings it back here still playing.
 */
@Composable
internal fun GameWindow(
    game: Fixture?,
    channel: ChannelSuggestion?,
    video: (@Composable () -> Unit)?,
    note: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MagFocusSurface(onClick = onClick, modifier = modifier.semantics { contentDescription = "Game window" }, shape = RoundedCornerShape(4.dp), container = MagColors.S1, focusedScale = 1.02f) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            video?.invoke()
            if (video == null || note != null) {
                Text(
                    note ?: if (game == null) "No game on right now" else "None of your channels shows this game",
                    style = MaterialTheme.typography.bodyLarge, color = MagColors.Mute, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
            if (game?.isLiveNow == true) LiveBadge(Modifier.align(Alignment.TopStart).padding(12.dp))
            if (channel != null || game != null) {
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.85f))))
                        .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 12.dp),
                ) {
                    // Over the picture the text stays light (the focus-aware tokens darken on a focused surface).
                    channel?.let { Text(it.channelName, style = MaterialTheme.typography.titleLarge, color = MagColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    game?.let { g ->
                        Text(
                            "${g.away.name} at ${g.home.name}\u2003${g.statusDetail ?: g.statusText()}",
                            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (LocalMagFocused.current && channel != null) Text("OK: full screen", style = MaterialTheme.typography.bodySmall, color = MagColors.Sky)
                }
            }
        }
    }
}

/** Periods a scoreboard shows for a sport while its game is on, so the ones still to come have their column. */
internal fun periodColumns(sport: Sport, published: Int): Int = maxOf(
    published,
    when (sport) {
        Sport.AMERICAN_FOOTBALL, Sport.BASKETBALL -> 4
        Sport.ICE_HOCKEY -> 3
        Sport.BASEBALL -> 9
        else -> 0
    },
)

/**
 * The featured game's scoreboard: each side with its ranking, crest, name and record, its points per period and its
 * total; then league · state · channel, and the last play. Spoiler-free mode shows who plays and the state only.
 * OK opens the match centre.
 */
@Composable
internal fun GameScoreboard(game: Fixture, channel: ChannelSuggestion?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val hide = LocalHideScores.current
    val started = game.homeScore != null && game.awayScore != null && !hide
    val columns = if (hide) 0 else periodColumns(game.sport, maxOf(game.homeLine?.periods?.size ?: 0, game.awayLine?.periods?.size ?: 0))
        .takeIf { game.homeLine != null || game.awayLine != null } ?: 0
    MagFocusSurface(onClick = onClick, modifier = modifier.semantics { contentDescription = "Scoreboard" }, shape = RoundedCornerShape(4.dp), container = MagColors.S1, border = MagColors.Line, focusedScale = 1.01f) {
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp), verticalArrangement = Arrangement.Center) {
            if (columns > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    (1..columns).forEach { Text(periodLabel(game.sport, it), style = MagType.Tag, color = MagColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.width(PERIOD_W)) }
                    Text("T", style = MagType.Tag, color = MagColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.width(TOTAL_W))
                }
            }
            // Away first, as scoreboards for these sports list them.
            val ranked = game.homeLine?.rank != null || game.awayLine?.rank != null
            BoardLine(game.away, game.awayLine, game.awayScore, columns, started, leads = started && game.awayScore!! > game.homeScore!!, ranked)
            BoardLine(game.home, game.homeLine, game.homeScore, columns, started, leads = started && game.homeScore!! > game.awayScore!!, ranked)
            Text(
                listOfNotNull(game.league.name, game.statusDetail ?: game.statusText(), channel?.channelName).metaLine(),
                style = MaterialTheme.typography.titleMedium, color = MagColors.Sky, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp),
            )
            if (!hide) game.lastPlay?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

private val PERIOD_W = 30.dp
private val TOTAL_W = 52.dp

private fun periodLabel(sport: Sport, i: Int): String = if (sport == Sport.BASEBALL || i <= 4) i.toString() else "OT${if (i > 5) i - 4 else ""}"

@Composable
private fun BoardLine(team: Team, line: TeamLine?, score: Int?, columns: Int, started: Boolean, leads: Boolean, ranked: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (ranked) Text(line?.rank?.let { "#$it" }.orEmpty(), style = MagType.Tag, color = MagColors.TextSecondary, modifier = Modifier.width(34.dp))
        TeamCrest(team.abbr(), team.badgeUrl, size = 48.dp, teamColor = team.color)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            // Beside four or more period columns the short name ("Lakers") fits where the full one would be cut.
            Text(if (columns >= 4) team.shortName ?: team.name else team.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            line?.record?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary) }
        }
        (0 until columns).forEach { i ->
            Text(line?.periods?.getOrNull(i)?.toString().orEmpty(), style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.width(PERIOD_W))
        }
        Text(
            if (started) score.toString() else "–",
            style = MagType.Score.copy(fontSize = 26.sp), color = if (leads) MagColors.Sky else MagColors.TextPrimary,
            textAlign = TextAlign.Center, modifier = Modifier.width(TOTAL_W),
        )
    }
}

/**
 * Every channel of the viewer's showing the featured game. OK plays one in the window; the one playing there is
 * marked. Empty when no channel was found (nothing is guessed).
 */
@Composable
internal fun SameGameChannels(
    channels: List<ChannelSuggestion>,
    playingId: Long?,
    onPick: (ChannelSuggestion) -> Unit,
    modifier: Modifier = Modifier,
    entry: androidx.compose.ui.focus.FocusRequester? = null,
) {
    Column(modifier) {
        Text(
            if (channels.size == 1) "On 1 of your channels" else "On ${channels.size} of your channels",
            style = MaterialTheme.typography.titleMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(channels, key = { it.channelId }) { c ->
                val playing = c.channelId == playingId
                MagFocusSurface(
                    onClick = { onPick(c) }, shape = RoundedCornerShape(4.dp), focusedScale = 1.04f,
                    container = if (playing) MagColors.Sky.copy(alpha = 0.18f) else MagColors.S1, border = if (playing) MagColors.Sky else MagColors.Line,
                    modifier = Modifier.width(230.dp).height(56.dp).then(if (playing && entry != null) Modifier.focusRequester(entry) else Modifier),
                ) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        ChannelLogo(c.logoUrl, c.channelName, size = 30.dp)
                        Column(Modifier.weight(1f)) {
                            Text(c.channelName, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (playing) "Playing above" else "${c.channelNumber}\u2003${c.shortReason()}",
                                style = MaterialTheme.typography.bodySmall, color = if (playing) MagColors.Sky else MagColors.TextSecondary, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Why the channel is on the list, in a few words. */
private fun ChannelSuggestion.shortReason(): String = when {
    reason == com.magstrem.core.data.sports.SportsRepository.WORKED -> "worked last time"
    reason.startsWith("Your choice") -> "your choice"
    fromGuide -> "in your guide"
    reason.startsWith("Event channel") -> "named after the game"
    else -> "listed broadcaster"
}
