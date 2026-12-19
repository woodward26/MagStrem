package com.magstrem.feature.livetv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.data.sports.SportsDataProvider
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SportsPalette
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.BaseballSituation
import com.magstrem.core.model.BattedResult
import com.magstrem.core.model.FieldGeometry
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.LiveGameFeed
import com.magstrem.core.model.LiveGameState
import com.magstrem.core.model.PitchResult
import com.magstrem.core.model.PlayerStat
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamSide
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.cos
import kotlin.math.sin
import com.magstrem.core.model.metaLine

/**
 * Live data for Fan View, apart from the player's own state: a pitch arriving here recomposes the panel's readers and
 * nothing of the player. Polls only while the panel is on screen ([bind] with null stops it).
 */
@HiltViewModel
class FanViewViewModel @Inject constructor(private val data: SportsDataProvider) : ViewModel() {
    private val _game = MutableStateFlow<LiveGameState?>(null)
    val game: StateFlow<LiveGameState?> = _game.asStateFlow()
    private val _players = MutableStateFlow<List<PlayerStat>>(emptyList())
    val players: StateFlow<List<PlayerStat>> = _players.asStateFlow()

    /** Live stats cannot be shown right now (no answer, or one that could not be read): the panel says so. */
    private val _unavailable = MutableStateFlow(false)
    val unavailable: StateFlow<Boolean> = _unavailable.asStateFlow()
    private var job: Job? = null
    private var bound: String? = null

    fun bind(gameId: String?) {
        if (gameId == bound) return
        bound = gameId
        job?.cancel()
        _game.value = null
        _players.value = emptyList()
        _unavailable.value = false
        if (gameId == null) return
        job = viewModelScope.launch {
            launch {
                try {
                    data.getLiveGame(gameId).collect { feed ->
                        when (feed) {
                            is LiveGameFeed.Live -> { _game.value = feed.state; _unavailable.value = false }
                            // No stale or half-read numbers: the panel shows the notice until a good answer arrives.
                            is LiveGameFeed.Unavailable -> { _game.value = null; _players.value = emptyList(); _unavailable.value = true }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _game.value = null
                    _unavailable.value = true
                }
            }
            launch { runCatching { data.getPlayerStats(gameId).collect { if (!_unavailable.value) _players.value = it } } }
        }
    }
}

/** Which team the spray chart and the players list show. */
enum class TeamFilter { AWAY, BOTH, HOME }

/** What a focused chip points out on the field. */
enum class FieldHighlight {
    NONE, RUNNERS, COUNT, LAST_PITCH, LAST_BALL,
    /** American football: the line of scrimmage, the line to gain, the drive so far, the latest snap. */
    BALL, LINE_TO_GAIN, DRIVE, LAST_PLAY,
    /** Basketball and hockey: three-point attempts, the latest shot, shots on goal, goals. */
    THREES, LAST_SHOT, ON_GOAL, GOALS,
}

/**
 * Fan View around the picture: [split] of the width is the picture (16:9, top left), the rest a column of game data on
 * the right; under the picture, the game card and the players. Live data comes from [FanViewViewModel], bound to
 * [gameId] while this is on screen.
 */
@Composable
fun FanViewPanels(
    gameId: String,
    split: Float,
    sideFocus: FocusRequester,
    playersFocus: FocusRequester,
    videoFocus: FocusRequester,
    onPanelFocus: (Boolean) -> Unit,
    viewModel: FanViewViewModel = hiltViewModel(),
) {
    DisposableEffect(gameId) {
        viewModel.bind(gameId)
        onDispose { viewModel.bind(null) }
    }
    val game = viewModel.game.collectAsStateWithLifecycle()
    val players = viewModel.players.collectAsStateWithLifecycle()
    val unavailable = viewModel.unavailable.collectAsStateWithLifecycle()
    FanViewContent(game, players, split, sideFocus, playersFocus, videoFocus, onPanelFocus, unavailable)
}

/** The panels for a given state (no view model: used directly by tests and renders). */
@Composable
fun FanViewContent(
    game: State<LiveGameState?>,
    players: State<List<PlayerStat>>,
    split: Float,
    sideFocus: FocusRequester,
    playersFocus: FocusRequester,
    videoFocus: FocusRequester,
    onPanelFocus: (Boolean) -> Unit = {},
    unavailable: State<Boolean> = remember { mutableStateOf(false) },
) {
    val filter = remember { mutableStateOf(TeamFilter.BOTH) }
    val highlight = remember { mutableStateOf(FieldHighlight.NONE) }
    // The list row in focus under a picture (its index among the picture's marks), or -1.
    val focusedMark = remember { mutableStateOf(-1) }
    // Leaving a panel on the side of the picture puts the cursor back on the picture.
    val toVideo = Modifier.focusProperties {
        // Requesting focus here redirects the move; it must not also be cancelled (a cancelled move carries on to the
        // next candidate, see Modifier.tvRow).
        onExit = { if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Up) runCatching { videoFocus.requestFocus() } }
    }
    // Read here, not in each panel: it changes rarely, and then the whole panel layout changes with it.
    val notice = unavailable.value
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val videoHeight = maxWidth * split * 9f / 16f
        if (notice) {
            // A clean notice instead of empty or half-filled widgets; the picture beside it is untouched.
            Box(
                Modifier.align(Alignment.BottomStart).width(maxWidth * split).height(maxHeight - videoHeight).background(MagColors.Night)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .focusRequester(playersFocus)
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) runCatching { videoFocus.requestFocus() } } }
                    .onFocusChanged { onPanelFocus(it.hasFocus) }.focusGroup(),
            ) { UnavailableNotice(Modifier.fillMaxWidth()) }
            Column(
                Modifier.align(Alignment.TopEnd).width(maxWidth * (1f - split)).fillMaxHeight().background(MagColors.Night).padding(12.dp)
                    .focusRequester(sideFocus).then(toVideo).onFocusChanged { onPanelFocus(it.hasFocus) }.focusGroup(),
            ) { UnavailableNotice(Modifier.fillMaxWidth()) }
            return@BoxWithConstraints
        }
        // Under the picture: the game and the players.
        Row(
            Modifier.align(Alignment.BottomStart).width(maxWidth * split).height(maxHeight - videoHeight)
                .background(MagColors.Night).padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GameCard(game, Modifier.weight(1f).fillMaxHeight())
            PlayersList(
                game, players, filter,
                Modifier.weight(1f).fillMaxHeight().focusRequester(playersFocus)
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) runCatching { videoFocus.requestFocus() } } }
                    .onFocusChanged { onPanelFocus(it.hasFocus) }.focusGroup(),
            )
        }
        // Beside the picture: score, the field, the matchup.
        SideColumn(
            game, filter, highlight, focusedMark,
            Modifier.align(Alignment.TopEnd).width(maxWidth * (1f - split)).fillMaxHeight().background(MagColors.Night)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .focusRequester(sideFocus).then(toVideo).onFocusChanged { onPanelFocus(it.hasFocus) }.focusGroup(),
        )
    }
}

/** Shown in place of the panels while live stats cannot be shown; focusable so the remote can reach it and come back. */
@Composable
private fun UnavailableNotice(modifier: Modifier) {
    MagFocusSurface(onClick = {}, shape = RoundedCornerShape(4.dp), border = MagColors.overlay(0.12f), container = MagColors.overlay(0.06f), focusedScale = 1f, modifier = modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Live stats temporarily unavailable", style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
            Text("The picture keeps playing. Fan View tries again every few seconds.", style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.75f))
        }
    }
}

// ---------------- the right column ----------------

@Composable
private fun SideColumn(game: State<LiveGameState?>, filter: MutableState<TeamFilter>, highlight: MutableState<FieldHighlight>, focusedMark: MutableState<Int>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScoreHeader(game)
        val fixture = game.value?.fixture
        if (fixture != null) Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MagChip(teamAbbr(fixture.away), filter.value == TeamFilter.AWAY, { filter.value = TeamFilter.AWAY })
            MagChip("Both", filter.value == TeamFilter.BOTH, { filter.value = TeamFilter.BOTH })
            MagChip(teamAbbr(fixture.home), filter.value == TeamFilter.HOME, { filter.value = TeamFilter.HOME })
        }
        // Only a change of sport recomposes this choice; plays within it are read by the pictures and lists below.
        val sport by remember { derivedStateOf { fanSport(game.value) } }
        when (sport) {
            FanSport.BASEBALL -> {
                BaseballField(game, filter, highlight, Modifier.fillMaxWidth().aspectRatio(1.8f))
                FieldChips(game, highlight)
                MatchupCard(game)
            }
            FanSport.FOOTBALL -> {
                FootballField(game, filter, highlight, focusedMark, Modifier.fillMaxWidth().aspectRatio(2.25f))
                Legend(FootballLegend)
                FootballChips(game, highlight)
                val rows = remember { derivedStateOf { footballRows(game.value?.football) } }
                MarkList("This drive", rows, focusedMark, Modifier.weight(1f))
            }
            FanSport.BASKETBALL -> {
                BasketballCourt(game, filter, highlight, focusedMark, Modifier.fillMaxWidth().aspectRatio(94f / 50f))
                Legend(ShotLegend)
                BasketballChips(game, highlight)
                val rows = remember { derivedStateOf { basketballRows(game.value) } }
                MarkList("Shots", rows, focusedMark, Modifier.weight(1f))
            }
            FanSport.HOCKEY -> {
                HockeyRink(game, filter, highlight, focusedMark, Modifier.fillMaxWidth().aspectRatio(200f / 85f))
                Legend(RinkLegend)
                HockeyChips(game, highlight)
                val rows = remember { derivedStateOf { hockeyRows(game.value) } }
                MarkList("Shots", rows, focusedMark, Modifier.weight(1f))
            }
            FanSport.OTHER -> LastPlay(game)
        }
    }
}

@Composable
private fun ScoreHeader(game: State<LiveGameState?>) {
    val g = game.value ?: run {
        Text("Loading the game…", style = MaterialTheme.typography.bodyLarge, color = MagColors.Mute)
        return
    }
    val f = g.fixture
    val paints = teamPaints(g)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.overlay(0.06f)).border(1.dp, MagColors.overlay(0.12f), RoundedCornerShape(4.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TeamBadge(f.away, paints.away, 30, g.awayLogoUrl)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${f.awayScore ?: "–"}  –  ${f.homeScore ?: "–"}", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = Color.White)
            Text(
                listOfNotNull(f.league.name, g.baseball?.inningLabel ?: periodLabel(g) ?: f.clock).metaLine(),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = if (f.status.isLive) MagColors.Live else MagColors.Mute, maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        TeamBadge(f.home, paints.home, 30, g.homeLogoUrl)
    }
}

/**
 * A team's logo on a light disc when one loads; until then, or when there is none or it fails, the team's short name
 * in a disc of its colour (outlined when the colour would vanish into the panel).
 */
@Composable
private fun TeamBadge(team: Team, paint: TeamPaint, sizeDp: Int, logoUrl: String? = null) {
    var loaded by remember(logoUrl) { mutableStateOf(false) }
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(if (loaded) MagColors.overlay(0.92f) else paint.fill)
            .then(if (!loaded && paint.ring != null) Modifier.border(1.5.dp, paint.ring, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) Text(teamAbbr(team).take(3), style = MaterialTheme.typography.labelSmall.copy(fontSize = (sizeDp / 2.8f).sp, fontWeight = FontWeight.Bold), color = paint.onFill, maxLines = 1)
        if (logoUrl != null) {
            coil3.compose.AsyncImage(
                model = logoUrl, contentDescription = team.name, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                onSuccess = { loaded = true }, onError = { loaded = false },
                modifier = Modifier.fillMaxSize().padding((sizeDp / 7).dp),
            )
        }
    }
}

internal fun teamAbbr(team: Team): String =
    team.alternates.firstOrNull { it.length in 2..4 && it.all { c -> c.isUpperCase() || c.isDigit() } }
        ?: team.name.split(' ').filter { it.isNotBlank() }.joinToString("") { it.take(1) }.uppercase().take(3)


/**
 * The field, drawn on one canvas: the park (built once per size and kept), then the runners, the balls in play and
 * what a focused chip points at, all read while drawing so a new pitch redraws the canvas without recomposing it.
 */
@Composable
private fun BaseballField(game: State<LiveGameState?>, filter: State<TeamFilter>, highlight: State<FieldHighlight>, modifier: Modifier) {
    val description by remember { derivedStateOf { game.value?.baseball?.let { "Field. ${it.runnersLabel}. ${it.battedBalls.size} balls in play" } ?: "Field" } }
    Box(
        modifier.clip(RoundedCornerShape(4.dp)).semantics { contentDescription = description }
            .drawWithCache {
                val home = Offset(size.width / 2f, size.height * 0.93f)
                // Units of the spray chart to pixels: 440 ft of depth fills the height.
                val scale = (size.height * 0.88f) / (440f / FieldGeometry.FEET_PER_UNIT)
                fun at(feet: Float, degrees: Float): Offset {
                    val r = feet / FieldGeometry.FEET_PER_UNIT * scale
                    val rad = Math.toRadians(degrees.toDouble())
                    return Offset(home.x + (r * sin(rad)).toFloat(), home.y - (r * cos(rad)).toFloat())
                }
                val wall = Path().apply {
                    moveTo(home.x, home.y)
                    for (d in -45..45 step 3) at(330f + 70f * cos(Math.toRadians(d * 2.0)).toFloat(), d.toFloat()).let { lineTo(it.x, it.y) }
                    close()
                }
                val dirt = Path().apply {
                    moveTo(home.x, home.y)
                    for (d in -45..45 step 5) at(95f, d.toFloat()).let { lineTo(it.x, it.y) }
                    close()
                }
                val first = at(90f, 45f); val second = at(127f, 0f); val third = at(90f, -45f)
                val diamond = Path().apply { moveTo(home.x, home.y); lineTo(first.x, first.y); lineTo(second.x, second.y); lineTo(third.x, third.y); close() }
                val bases = listOf(first, second, third)
                val baseSize = 7.dp.toPx()
                onDrawBehind {
                    drawRect(SportsPalette.Backdrop)
                    drawPath(wall, SportsPalette.Outfield)
                    drawPath(wall, Color.White.copy(alpha = 0.55f), style = Stroke(1.5.dp.toPx()))
                    drawPath(dirt, SportsPalette.Infield)
                    drawPath(diamond, SportsPalette.InfieldGrass)
                    drawPath(diamond, Color.White.copy(alpha = 0.8f), style = Stroke(1.dp.toPx()))
                    // Read while drawing: a new pitch or runner only redraws this canvas.
                    val s = game.value?.baseball
                    val hl = highlight.value
                    val occupied = listOf(s?.onFirst != null, s?.onSecond != null, s?.onThird != null)
                    bases.forEachIndexed { i, b ->
                        val on = occupied[i]
                        val half = baseSize / 2
                        rotate(45f, b) {
                            drawRect(if (on) MagColors.Amber else Color.White, topLeft = Offset(b.x - half, b.y - half), size = Size(baseSize, baseSize))
                        }
                        if (on && hl == FieldHighlight.RUNNERS) drawCircle(MagColors.Amber, radius = baseSize * 1.6f, center = b, style = Stroke(2.dp.toPx()))
                    }
                    drawCircle(Color.White, radius = 3.dp.toPx(), center = home)
                    // Balls in play, by result; the team filter picks whose.
                    val f = filter.value
                    val balls = s?.battedBalls.orEmpty().filter { f == TeamFilter.BOTH || (f == TeamFilter.HOME) == (it.side == TeamSide.HOME) }
                    balls.forEachIndexed { i, b ->
                        val p = Offset(home.x + (b.x - FieldGeometry.HOME_X) * scale, home.y + (b.y - FieldGeometry.HOME_Y) * scale)
                        val color = when (b.result) {
                            BattedResult.HOME_RUN -> MagColors.Amber
                            BattedResult.HIT -> Color.White
                            BattedResult.OUT -> SportsPalette.Out
                            BattedResult.OTHER -> SportsPalette.Miss
                        }
                        val latest = i == balls.lastIndex
                        drawLine(color.copy(alpha = if (latest) 0.9f else 0.28f), home, p, strokeWidth = if (latest) 2.dp.toPx() else 1.dp.toPx())
                        if (b.result == BattedResult.OUT) drawCircle(color, radius = 3.5.dp.toPx(), center = p, style = Stroke(1.5.dp.toPx()))
                        else drawCircle(color, radius = 3.5.dp.toPx(), center = p)
                        if (latest && hl == FieldHighlight.LAST_BALL) drawCircle(MagColors.Sky, radius = 9.dp.toPx(), center = p, style = Stroke(2.dp.toPx()))
                    }
                    // Count and outs in the corner, as dots.
                    if (s != null) {
                        val r = 3.5.dp.toPx(); val gap = 10.dp.toPx(); val x0 = 24.dp.toPx(); var y = 14.dp.toPx()
                        if (hl == FieldHighlight.COUNT) drawRoundRect(MagColors.Sky.copy(alpha = 0.25f), Offset(4.dp.toPx(), y - 9.dp.toPx()), Size(x0 + gap * 3, gap * 3 + 8.dp.toPx() + 4.dp.toPx() * 2), CornerRadius(6.dp.toPx()))
                        listOf(s.balls to 4 to SportsPalette.Ball, s.strikes to 3 to MagColors.Amber, s.outs to 3 to SportsPalette.Out).forEach { (pair, c) ->
                            val (n, max) = pair
                            for (k in 0 until max - 1) drawCircle(if (k < n) c else Color.White.copy(alpha = 0.25f), r, Offset(x0 + gap * k, y))
                            y += gap + 4.dp.toPx()
                        }
                    }
                }
            },
    ) {
        // Labels for the count dots (static text; the dots are drawn).
        if (game.value?.baseball != null) Column(Modifier.align(Alignment.TopStart).padding(start = 7.dp, top = 7.dp)) {
            listOf("B", "S", "O").forEach { Text(it, Modifier.height(14.dp), style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, lineHeight = 14.sp), color = Color.White) }
        }
        // Legend (static text, drawn once).
        Column(Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            LegendRow(Color.White, "Hit"); LegendRow(SportsPalette.Out, "Out"); LegendRow(MagColors.Amber, "Home run")
        }
    }
}

@Composable
internal fun LegendRow(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = Color.White)
    }
}

/**
 * What the field shows, as words the remote can reach: each chip, when focused, points its part out on the field.
 * (A field cannot be explored with arrows; these can.)
 */
@Composable
private fun FieldChips(game: State<LiveGameState?>, highlight: MutableState<FieldHighlight>) {
    val s = game.value?.baseball ?: return
    @Composable
    fun chip(text: String, what: FieldHighlight) {
        MagChip(text, highlight.value == what, {}, Modifier.onFocusChanged { if (it.isFocused) highlight.value = what else if (highlight.value == what) highlight.value = FieldHighlight.NONE })
    }
    // The chips wrap onto a second line rather than cut a label short.
    androidx.compose.foundation.layout.FlowRow(
        Modifier.tvRowGroup(atScreenEdge = false),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chip(s.runnersLabel, FieldHighlight.RUNNERS)
        chip("${s.balls}-${s.strikes}\u2003${s.outs} out${if (s.outs == 1) "" else "s"}", FieldHighlight.COUNT)
        s.lastPitch?.let { chip("Pitch: ${it.label}", FieldHighlight.LAST_PITCH) }
        s.battedBalls.lastOrNull()?.let { b -> chip("In play: " + (b.batter ?: when (b.result) { BattedResult.HOME_RUN -> "home run"; BattedResult.HIT -> "hit"; BattedResult.OUT -> "out"; BattedResult.OTHER -> "in play" }), FieldHighlight.LAST_BALL) }
    }
}

/** The pitcher against the batter, with this at-bat's pitches in the strike zone. */
@Composable
private fun MatchupCard(game: State<LiveGameState?>) {
    val s = game.value?.baseball ?: return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.overlay(0.06f)).border(1.dp, MagColors.overlay(0.12f), RoundedCornerShape(4.dp)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        StrikeZone(game, Modifier.width(78.dp).height(86.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            s.pitcher?.let { MatchupLine("Pitching", it.name, it.line, MagColors.Live) }
            s.batter?.let { MatchupLine("At bat", it.name, it.line, Color.White) }
        }
    }
}

@Composable
private fun MatchupLine(role: String, name: String, line: String, roleColor: Color) {
    Column {
        Text(role, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = roleColor)
        Text(name, style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** This at-bat's pitches against an approximate strike zone (from the catcher's view), last pitch ringed. */
@Composable
private fun StrikeZone(game: State<LiveGameState?>, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(3.dp)).background(Color.Black.copy(alpha = 0.35f)).drawBehind {
            val z = FieldGeometry.STRIKE_ZONE
            // Show the zone with a margin of one zone width either side and half a height above and below.
            val zw = z[2] - z[0]; val zh = z[3] - z[1]
            val view = Rect(z[0] - zw * 0.9f, z[1] - zh * 0.7f, z[2] + zw * 0.9f, z[3] + zh * 0.7f)
            fun map(x: Float, y: Float) = Offset((x - view.left) / view.width * size.width, (y - view.top) / view.height * size.height)
            val tl = map(z[0], z[1]); val br = map(z[2], z[3])
            drawRect(Color.White.copy(alpha = 0.7f), topLeft = tl, size = Size(br.x - tl.x, br.y - tl.y), style = Stroke(1.dp.toPx()))
            for (k in 1..2) {
                val x = tl.x + (br.x - tl.x) * k / 3; val y = tl.y + (br.y - tl.y) * k / 3
                drawLine(Color.White.copy(alpha = 0.25f), Offset(x, tl.y), Offset(x, br.y))
                drawLine(Color.White.copy(alpha = 0.25f), Offset(tl.x, y), Offset(br.x, y))
            }
            val pitches = game.value?.baseball?.atBatPitches.orEmpty()
            pitches.forEachIndexed { i, p ->
                val x = p.x ?: return@forEachIndexed; val y = p.y ?: return@forEachIndexed
                val c = map(x, y)
                val color = when (p.result) { PitchResult.BALL -> SportsPalette.Ball; PitchResult.STRIKE -> SportsPalette.Out; PitchResult.FOUL -> MagColors.Amber; PitchResult.IN_PLAY -> MagColors.Sky }
                drawCircle(color, radius = 4.dp.toPx(), center = c)
                if (i == pitches.lastIndex) drawCircle(Color.White, radius = 6.5.dp.toPx(), center = c, style = Stroke(1.5.dp.toPx()))
            }
        },
    )
}

@Composable
private fun LastPlay(game: State<LiveGameState?>) {
    val g = game.value ?: return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        g.lastPlay?.let { Text(it, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), color = Color.White, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        g.leaders.take(6).forEach { l -> Text("${l.category}: ${l.player} ${l.value}", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp), color = MagColors.Mute, maxLines = 1) }
    }
}

// ---------------- under the picture ----------------

@Composable
private fun GameCard(game: State<LiveGameState?>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("Game", style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp), color = MagColors.Mute)
        val s = game.value?.baseball
        if (s != null) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.overlay(0.06f)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text("B ${s.balls}\u2003S ${s.strikes}\u2003O ${s.outs}   ${s.inningLabel}", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
            s.pitcher?.let { Text("Pitching ${it.name}\u2003${it.line}", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            s.batter?.let { Text("At bat ${it.name}\u2003${it.line}", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Sky, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        SituationSummary(game)
        WinProbability(game)
    }
}

/**
 * The win-probability bar. The number moves by animation in the draw phase only: a new value redraws the bar, the
 * percentages recompose two small texts, nothing else.
 */
@Composable
private fun WinProbability(game: State<LiveGameState?>) {
    val fixture by remember { derivedStateOf { game.value?.fixture } }
    val f = fixture ?: return
    val home = remember { Animatable(0.5f) }
    LaunchedEffect(Unit) { snapshotFlow { game.value?.winProbabilityHome }.filterNotNull().collect { home.animateTo(it, tween(600)) } }
    val known by remember { derivedStateOf { game.value?.winProbabilityHome != null } }
    if (!known) return
    val pct by remember { derivedStateOf { ((game.value?.winProbabilityHome ?: 0.5f) * 100).toInt() } }
    // Only a change of colours recomposes these (not each new probability).
    val paints by remember { derivedStateOf { teamPaints(game.value) } }
    val logos by remember { derivedStateOf { game.value?.awayLogoUrl to game.value?.homeLogoUrl } }
    val awayColor = paints.away.fill; val homeColor = paints.home.fill
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.overlay(0.06f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamBadge(f.away, paints.away, 22, logos.first)
            Text("${100 - pct}%", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Color.White)
            Text("Win probability", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Mute, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
            Text("$pct%", Modifier.padding(end = 6.dp), style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Color.White)
            TeamBadge(f.home, paints.home, 22, logos.second)
        }
        Box(
            // A faint outline keeps a dark team's share of the bar visible on the panel.
            Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(2.dp)).border(1.dp, MagColors.overlay(0.18f), RoundedCornerShape(2.dp)).drawBehind {
                val awayShare = 1f - home.value
                drawRect(awayColor, size = Size(size.width * awayShare, size.height))
                drawRect(homeColor, topLeft = Offset(size.width * awayShare, 0f), size = Size(size.width * (1f - awayShare), size.height))
            },
        )
    }
}

@Composable
private fun PlayersList(game: State<LiveGameState?>, players: State<List<PlayerStat>>, filter: MutableState<TeamFilter>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("Players", style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp), color = MagColors.Mute)
        val fixture = game.value?.fixture
        if (fixture != null) Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MagChip(teamAbbr(fixture.away), filter.value == TeamFilter.AWAY, { filter.value = TeamFilter.AWAY })
            MagChip("Both", filter.value == TeamFilter.BOTH, { filter.value = TeamFilter.BOTH })
            MagChip(teamAbbr(fixture.home), filter.value == TeamFilter.HOME, { filter.value = TeamFilter.HOME })
        }
        val paints by remember { derivedStateOf { teamPaints(game.value) } }
        val shown by remember { derivedStateOf { players.value.filter { p -> filter.value == TeamFilter.BOTH || (filter.value == TeamFilter.HOME) == (p.side == TeamSide.HOME) } } }
        if (shown.isEmpty()) Text("No player lines published yet", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Mute)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { "${it.side}|${it.pitcher}|${it.name}" }) { p ->
                MagFocusSurface(onClick = {}, shape = RoundedCornerShape(4.dp), border = null, container = MagColors.overlay(0.05f), focusedScale = 1.02f, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val paint = paints.of(p.side)
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(paint.fill).then(if (paint.ring != null) Modifier.border(1.5.dp, paint.ring, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(p.initials, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = paint.onFill)
                        }
                        Column(Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                p.position?.let { Text(it, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = MagColors.Mute) }
                            }
                            Text(p.line, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** True when [fixture] can be shown in Fan View (it has two teams to name; the panel copes with any sport). */
internal fun fanViewSupports(fixture: Fixture?): Boolean = fixture != null
