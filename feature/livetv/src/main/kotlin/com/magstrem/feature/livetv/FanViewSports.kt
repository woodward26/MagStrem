package com.magstrem.feature.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.MagChip
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SportsPalette
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.CourtGeometry
import com.magstrem.core.model.Fixture
import com.magstrem.core.model.FootballSituation
import com.magstrem.core.model.HockeyShotKind
import com.magstrem.core.model.LiveGameState
import com.magstrem.core.model.RinkGeometry
import com.magstrem.core.model.Team
import com.magstrem.core.model.TeamSide
import kotlin.math.asin
import kotlin.math.cos
import com.magstrem.core.model.metaLine

/*
 * Fan View for American football, basketball and ice hockey. Same rules as the baseball field: each picture is one
 * canvas whose fixed lines are built once per size (drawWithCache) and whose live marks are read while drawing, so a
 * new play redraws the canvas and recomposes nothing; every mark on it can also be reached as a chip or a list row.
 */

private val Miss = SportsPalette.Miss
private val Red = SportsPalette.Out
private val Gold = SportsPalette.Gold

private fun shows(filter: TeamFilter, side: TeamSide) = filter == TeamFilter.BOTH || (filter == TeamFilter.HOME) == (side == TeamSide.HOME)

private fun side(f: Fixture, s: TeamSide): Team = if (s == TeamSide.HOME) f.home else f.away
private fun other(s: TeamSide) = if (s == TeamSide.HOME) TeamSide.AWAY else TeamSide.HOME

/** A spot in the offense's frame as a broadcast says it: "KC 35" (own half), "NYJ 20" (opponent's), "50". */
internal fun yardLine(on: Int, offense: Team, defense: Team): String = when {
    on < 50 -> "${teamAbbr(offense)} $on"
    on > 50 -> "${teamAbbr(defense)} ${100 - on}"
    else -> "50"
}

/** "Q4 2:03", "P3 9:11": the period and clock of a sport with its own situation, or null. */
internal fun periodLabel(g: LiveGameState): String? = when {
    g.football != null -> g.football!!.quarter?.let { q -> (if (q > 4) "OT" else "Q$q") + (g.football!!.clock?.let { " $it" } ?: "") }
    g.basketball != null -> g.basketball!!.period?.let { q -> (if (q > 4) "OT" else "Q$q") + (g.basketball!!.clock?.let { " $it" } ?: "") }
    g.hockey != null -> g.hockey!!.period?.let { p -> (if (p > 3) "OT" else "P$p") + (g.hockey!!.clock?.let { " $it" } ?: "") }
    else -> null
}

// ---------------- the list under each picture ----------------

/**
 * The marks of the picture as rows, newest first: focusing one rings it on the picture ([focused] holds its index in
 * the oldest-first list the picture draws).
 */
@Composable
internal fun MarkList(title: String, rows: State<List<String>>, focused: MutableState<Int>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Mute)
        val newestFirst by remember { derivedStateOf { rows.value.withIndex().reversed().take(12) } }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // No keys: a list keyed by play would hold its scroll on the row on top, and each new play would arrive
            // above the view. By position, the newest is always the top row.
            itemsIndexed(newestFirst) { _, r ->
                MagFocusSurface(
                    onClick = {}, shape = RoundedCornerShape(3.dp), border = null, container = MagColors.overlay(0.05f), focusedScale = 1.02f,
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) focused.value = r.index else if (focused.value == r.index) focused.value = -1 },
                ) {
                    Text(r.value, Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis) // the surface's colour: dark when focused
                }
            }
        }
    }
}

@Composable
private fun HighlightChip(text: String, what: FieldHighlight, highlight: MutableState<FieldHighlight>) {
    MagChip(text, what != FieldHighlight.NONE && highlight.value == what, {}, Modifier.onFocusChanged { if (it.isFocused) highlight.value = what else if (highlight.value == what) highlight.value = FieldHighlight.NONE })
}

// ---------------- American football ----------------

/**
 * The field across the column, the offense always driving left to right: its end zone on the left in its colour, the
 * line of scrimmage (blue), the line to gain (yellow), and the drive's snaps as hops stacked from the top.
 */
@Composable
internal fun FootballField(game: State<LiveGameState?>, filter: State<TeamFilter>, highlight: State<FieldHighlight>, focused: State<Int>, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val description by remember { derivedStateOf { game.value?.football?.let { "Field. ${it.downDistanceText ?: ""} ${it.drive?.description ?: ""}".trim() } ?: "Field" } }
    Box(
        modifier.clip(RoundedCornerShape(4.dp)).semantics { contentDescription = description }.drawWithCache {
            val yd = size.width / 120f
            fun x(on: Float) = (10f + on) * yd
            val numbers = listOf(10, 20, 30, 40, 50, 40, 30, 20, 10).map { measurer.measure(it.toString(), TextStyle(color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp, fontWeight = FontWeight.Bold)) }
            val lineW = 1.dp.toPx()
            onDrawBehind {
                drawRect(SportsPalette.Turf)
                for (k in 0..20) {
                    val px = x(k * 5f)
                    drawLine(Color.White.copy(alpha = if (k % 2 == 0) 0.45f else 0.18f), Offset(px, 0f), Offset(px, size.height), lineW)
                }
                numbers.forEachIndexed { i, t -> drawText(t, topLeft = Offset(x((i + 1) * 10f) - t.size.width / 2f, size.height - t.size.height - 2.dp.toPx())) }
                val g = game.value ?: return@onDrawBehind
                val s = g.football ?: return@onDrawBehind
                val d = s.drive
                val offense = d?.side ?: s.possession ?: TeamSide.HOME
                val paints = teamPaints(g, SportsPalette.Turf)
                drawRect(paints.of(offense).fill.copy(alpha = 0.85f), size = Size(x(0f), size.height))
                drawRect(paints.of(other(offense)).fill.copy(alpha = 0.85f), topLeft = Offset(x(100f), 0f), size = Size(size.width - x(100f), size.height))
                val hl = highlight.value
                val visible = shows(filter.value, offense)
                if (visible && d != null && hl == FieldHighlight.DRIVE && d.startOn != null && s.ballOn != null) {
                    drawRect(MagColors.Sky.copy(alpha = 0.22f), Offset(x(d.startOn!!.toFloat()), 0f), Size(x(s.ballOn!!.toFloat()) - x(d.startOn!!.toFloat()), size.height))
                }
                s.ballOn?.let { on ->
                    drawLine(SportsPalette.Scrimmage, Offset(x(on.toFloat()), 0f), Offset(x(on.toFloat()), size.height), if (hl == FieldHighlight.BALL) 4.dp.toPx() else 2.dp.toPx())
                }
                s.lineToGain?.takeIf { s.down != null }?.let { lg ->
                    drawLine(Gold, Offset(x(lg.toFloat()), 0f), Offset(x(lg.toFloat()), size.height), if (hl == FieldHighlight.LINE_TO_GAIN) 4.dp.toPx() else 2.dp.toPx())
                }
                if (!visible || d == null) return@onDrawBehind
                // The snaps: each from where the last ended to where it ended, one row each (the last rows when many).
                val plays = d.plays
                val shown = plays.takeLast(8)
                val first = plays.size - shown.size
                val rowH = (size.height - 22.dp.toPx()) / (shown.size + 1).coerceAtLeast(2)
                var from = (if (first == 0) d.startOn else plays[first - 1].endOn ?: d.startOn)?.toFloat()
                shown.forEachIndexed { k, p ->
                    val i = first + k
                    val to = p.endOn?.toFloat() ?: from
                    val y = 6.dp.toPx() + rowH * (k + 0.5f)
                    if (from != null && to != null) {
                        val color = when { p.scoring -> Gold; (p.yards ?: 0) < 0 -> Red; else -> Color.White }
                        val last = i == plays.lastIndex
                        val ring = focused.value == i || (last && hl == FieldHighlight.LAST_PLAY)
                        drawLine(color.copy(alpha = if (last || ring) 0.95f else 0.6f), Offset(x(from), y), Offset(x(to), y), (if (ring) 3.5f else 2f).dp.toPx())
                        drawCircle(color, 3.dp.toPx(), Offset(x(to), y))
                        if (ring) drawCircle(MagColors.Sky, 8.dp.toPx(), Offset(x(to), y), style = Stroke(2.dp.toPx()))
                    }
                    from = to
                }
                // The ball where it is now.
                s.ballOn?.let { on -> drawOval(SportsPalette.Football, Offset(x(on.toFloat()) - 6.dp.toPx(), size.height / 2 - 3.5.dp.toPx()), Size(12.dp.toPx(), 7.dp.toPx())) }
            }
        },
    )
}

@Composable
internal fun FootballChips(game: State<LiveGameState?>, highlight: MutableState<FieldHighlight>) {
    val g = game.value ?: return
    val s = g.football ?: return
    val offense = s.drive?.side ?: s.possession ?: return
    val o = side(g.fixture, offense); val dTeam = side(g.fixture, other(offense))
    FlowRow(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val ball = s.ballOn?.let { yardLine(it, o, dTeam) }
        HighlightChip(s.downDistanceText ?: ball?.let { "Ball on $it" } ?: "Ball", FieldHighlight.BALL, highlight)
        if (s.down != null) s.lineToGain?.let { HighlightChip("To gain: " + if (it >= 100) "goal" else yardLine(it, o, dTeam), FieldHighlight.LINE_TO_GAIN, highlight) }
        s.drive?.let { d -> HighlightChip("${teamAbbr(o)} drive" + (d.description.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "") + (d.result?.let { "\u2003$it" } ?: ""), FieldHighlight.DRIVE, highlight) }
        if (s.drive?.plays?.isNotEmpty() == true) HighlightChip("Last snap", FieldHighlight.LAST_PLAY, highlight)
    }
}

internal fun footballRows(s: FootballSituation?): List<String> = s?.drive?.plays.orEmpty().map { p -> listOfNotNull(p.yards?.takeIf { p.type != null }?.let { if (it >= 0) "+$it" else "$it" }, p.text).joinToString("  ") }

// ---------------- Basketball ----------------

/**
 * The full court, each team's shots at the end it attacks (home on the right): made filled, missed hollow. The lines
 * come from the rule book (94 × 50 ft, three-point arc 23.75 ft, 22 ft in the corners).
 */
@Composable
internal fun BasketballCourt(game: State<LiveGameState?>, filter: State<TeamFilter>, highlight: State<FieldHighlight>, focused: State<Int>, modifier: Modifier) {
    val description by remember { derivedStateOf { game.value?.basketball?.let { "Shot chart. ${it.shots.size} shots" } ?: "Shot chart" } }
    Box(
        modifier.clip(RoundedCornerShape(4.dp)).semantics { contentDescription = description }.drawWithCache {
            val ft = minOf(size.width / 94f, size.height / 50f)
            val left = (size.width - 94f * ft) / 2f; val top = (size.height - 50f * ft) / 2f
            fun p(l: Float, w: Float) = Offset(left + l * ft, top + w * ft)
            val line = Color.White.copy(alpha = 0.6f)
            val stroke = Stroke(1.dp.toPx())
            val rimFromBaseline = -CourtGeometry.BASELINE_Y
            val cornerAngle = Math.toDegrees(asin(22.0 / 23.75)).toFloat()
            val arcEnd = rimFromBaseline + 23.75f * cos(Math.toRadians(cornerAngle.toDouble())).toFloat()
            onDrawBehind {
                drawRect(SportsPalette.Hardwood, p(0f, 0f), Size(94f * ft, 50f * ft))
                drawRect(line, p(0f, 0f), Size(94f * ft, 50f * ft), style = stroke)
                drawLine(line, p(47f, 0f), p(47f, 50f), 1.dp.toPx())
                drawCircle(line, 6f * ft, p(47f, 25f), style = stroke)
                for (end in 0..1) {
                    // end 0: the left basket (away attacks it); end 1: the right one (home).
                    fun l(fromBaseline: Float) = if (end == 0) fromBaseline else 94f - fromBaseline
                    val key = if (end == 0) p(0f, 17f) else p(94f - 19f, 17f)
                    drawRect(Color.White.copy(alpha = 0.08f), key, Size(19f * ft, 16f * ft))
                    drawRect(line, key, Size(19f * ft, 16f * ft), style = stroke)
                    drawCircle(line, 6f * ft, p(l(19f), 25f), style = stroke)
                    drawCircle(SportsPalette.Rim, 0.75f * ft, p(l(rimFromBaseline), 25f), style = Stroke(1.5.dp.toPx()))
                    drawLine(line, p(l(0f), 3f), p(l(arcEnd), 3f), 1.dp.toPx())
                    drawLine(line, p(l(0f), 47f), p(l(arcEnd), 47f), 1.dp.toPx())
                    val rim = p(l(rimFromBaseline), 25f)
                    val r = 23.75f * ft
                    drawArc(line, if (end == 0) -cornerAngle else 180f - cornerAngle, 2 * cornerAngle, false, Offset(rim.x - r, rim.y - r), Size(2 * r, 2 * r), style = stroke)
                }
                val g = game.value ?: return@onDrawBehind
                val shots = g.basketball?.shots ?: return@onDrawBehind
                val hl = highlight.value
                val dot = 3.dp.toPx()
                val paints = teamPaints(g, SportsPalette.Hardwood)
                shots.forEachIndexed { i, s ->
                    if (!shows(filter.value, s.side)) return@forEachIndexed
                    // Half-court feet to the full court: home attacks the right basket, away the left (turned round).
                    val at = if (s.side == TeamSide.HOME) p(94f - rimFromBaseline - s.y, s.x) else p(rimFromBaseline + s.y, CourtGeometry.WIDTH - s.x)
                    val c = paints.of(s.side).fill
                    val dim = (hl == FieldHighlight.THREES && s.points != 3)
                    val alpha = if (dim) 0.25f else 1f
                    if (s.made) { drawCircle(c.copy(alpha = alpha), dot, at); drawCircle(Color.White.copy(alpha = alpha), dot, at, style = Stroke(1.dp.toPx())) }
                    else drawCircle(Miss.copy(alpha = alpha * 0.8f), dot, at, style = Stroke(1.2.dp.toPx()))
                    if (focused.value == i || (i == shots.lastIndex && hl == FieldHighlight.LAST_SHOT)) drawCircle(MagColors.Sky, 7.dp.toPx(), at, style = Stroke(2.dp.toPx()))
                }
            }
        },
    )
}

@Composable
internal fun BasketballChips(game: State<LiveGameState?>, highlight: MutableState<FieldHighlight>) {
    val g = game.value ?: return
    val s = g.basketball ?: return
    FlowRow(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        fun fg(side: TeamSide) = s.shots.filter { it.side == side }.let { "${teamAbbr(side(g.fixture, side))} FG ${it.count { s -> s.made }}/${it.size}" }
        HighlightChip(fg(TeamSide.AWAY) + "\u2003" + fg(TeamSide.HOME), FieldHighlight.NONE, highlight)
        val threes = s.shots.filter { it.points == 3 }
        HighlightChip("3PT ${threes.count { it.made }}/${threes.size}", FieldHighlight.THREES, highlight)
        s.shots.lastOrNull()?.let { HighlightChip("Last: " + (it.shooter ?: "shot") + if (it.made) " ✓" else " ✗", FieldHighlight.LAST_SHOT, highlight) }
    }
}

internal fun basketballRows(g: LiveGameState?): List<String> = g?.basketball?.shots.orEmpty().map { s -> s.description.ifBlank { listOfNotNull(s.shooter, if (s.made) "makes" else "misses", "${s.points}-pt").joinToString(" ") } }

// ---------------- Ice hockey ----------------

/**
 * The rink, each team's attempts at the goal it attacks (home on the right): goals gold, shots on goal filled, missed
 * hollow, blocked as small crosses. Lines from the rule book (200 × 85 ft, blue lines 25 ft from centre).
 */
@Composable
internal fun HockeyRink(game: State<LiveGameState?>, filter: State<TeamFilter>, highlight: State<FieldHighlight>, focused: State<Int>, modifier: Modifier) {
    val description by remember { derivedStateOf { game.value?.hockey?.let { "Shot map. ${it.shots.size} attempts" } ?: "Shot map" } }
    Box(
        modifier.semantics { contentDescription = description }.drawWithCache {
            val ft = minOf(size.width / (2 * RinkGeometry.HALF_LENGTH), size.height / (2 * RinkGeometry.HALF_WIDTH))
            val cx = size.width / 2f; val cy = size.height / 2f
            fun p(x: Float, y: Float) = Offset(cx + x * ft, cy - y * ft)
            val boards = Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(p(-100f, 42.5f).x, p(-100f, 42.5f).y, p(100f, -42.5f).x, p(100f, -42.5f).y, CornerRadius(28f * ft)))
            }
            val stroke = Stroke(1.dp.toPx())
            onDrawBehind {
                drawPath(boards, SportsPalette.Ice)
                drawPath(boards, SportsPalette.Boards, style = Stroke(1.5.dp.toPx()))
                drawLine(Red.copy(alpha = 0.8f), p(0f, 42.5f), p(0f, -42.5f), 2.dp.toPx())
                for (b in listOf(-RinkGeometry.BLUE_LINE, RinkGeometry.BLUE_LINE)) drawLine(SportsPalette.BlueLine, p(b, 42.5f), p(b, -42.5f), 2.dp.toPx())
                for (gl in listOf(-RinkGeometry.GOAL_LINE, RinkGeometry.GOAL_LINE)) {
                    val inset = 8f // the goal line meets the rounded corner a little in from the side
                    drawLine(Red.copy(alpha = 0.7f), p(gl, 42.5f - inset), p(gl, -42.5f + inset), 1.dp.toPx())
                    val crease = 6f * ft
                    val g = p(gl, 0f)
                    drawArc(SportsPalette.Crease, if (gl > 0) 90f else -90f, 180f, true, Offset(g.x - crease, g.y - crease), Size(2 * crease, 2 * crease))
                }
                drawCircle(SportsPalette.BlueLine, 15f * ft, p(0f, 0f), style = stroke)
                for (fx in listOf(-69f, 69f)) for (fy in listOf(-22f, 22f)) drawCircle(Red.copy(alpha = 0.6f), 15f * ft, p(fx, fy), style = stroke)
                val g = game.value ?: return@onDrawBehind
                val shots = g.hockey?.shots ?: return@onDrawBehind
                val hl = highlight.value
                val dot = 3.dp.toPx()
                val rinkPaints = teamPaints(g, SportsPalette.Ice)
                shots.forEachIndexed { i, s ->
                    if (!shows(filter.value, s.side)) return@forEachIndexed
                    val at = if (s.side == TeamSide.HOME) p(s.x, s.y) else p(-s.x, -s.y)
                    val paint = rinkPaints.of(s.side)
                    val c = paint.fill
                    val dim = (hl == FieldHighlight.ON_GOAL && s.kind != HockeyShotKind.ON_GOAL && s.kind != HockeyShotKind.GOAL) ||
                        (hl == FieldHighlight.GOALS && s.kind != HockeyShotKind.GOAL)
                    val a = if (dim) 0.2f else 1f
                    when (s.kind) {
                        HockeyShotKind.GOAL -> { drawCircle(Gold.copy(alpha = a), dot * 1.6f, at); drawCircle(Color.Black.copy(alpha = a), dot * 1.6f, at, style = Stroke(1.dp.toPx())) }
                        HockeyShotKind.ON_GOAL -> {
                            drawCircle(c.copy(alpha = a), dot, at)
                            // A team colour as pale as the ice gets an outline.
                            paint.ring?.let { drawCircle(it.copy(alpha = it.alpha * a), dot, at, style = Stroke(1.dp.toPx())) }
                        }
                        HockeyShotKind.MISSED -> drawCircle(c.copy(alpha = a * 0.8f), dot, at, style = Stroke(1.2.dp.toPx()))
                        HockeyShotKind.BLOCKED -> cross(c.copy(alpha = a * 0.7f), at, dot * 0.8f)
                    }
                    if (focused.value == i || (i == shots.lastIndex && hl == FieldHighlight.LAST_SHOT)) drawCircle(MagColors.Sky, 7.dp.toPx(), at, style = Stroke(2.dp.toPx()))
                }
            }
        },
    )
}

private fun DrawScope.cross(c: Color, at: Offset, r: Float) {
    drawLine(c, Offset(at.x - r, at.y - r), Offset(at.x + r, at.y + r), 1.2.dp.toPx())
    drawLine(c, Offset(at.x - r, at.y + r), Offset(at.x + r, at.y - r), 1.2.dp.toPx())
}

@Composable
internal fun HockeyChips(game: State<LiveGameState?>, highlight: MutableState<FieldHighlight>) {
    val g = game.value ?: return
    val s = g.hockey ?: return
    FlowRow(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HighlightChip("Shots ${teamAbbr(g.fixture.away)} ${s.onGoal(TeamSide.AWAY)}\u2003${teamAbbr(g.fixture.home)} ${s.onGoal(TeamSide.HOME)}", FieldHighlight.ON_GOAL, highlight)
        val goals = s.shots.count { it.kind == HockeyShotKind.GOAL }
        if (goals > 0) HighlightChip("Goals ($goals)", FieldHighlight.GOALS, highlight)
        s.strength?.let { HighlightChip(it, FieldHighlight.NONE, highlight) }
        s.shots.lastOrNull()?.let { HighlightChip("Last: " + (it.shooter ?: "shot"), FieldHighlight.LAST_SHOT, highlight) }
    }
}

internal fun hockeyRows(g: LiveGameState?): List<String> = g?.hockey?.shots.orEmpty().map { s ->
    s.description.ifBlank { listOfNotNull(s.shooter, s.kind.name.lowercase().replace('_', ' ')).joinToString(" ") }
}

// ---------------- the game card under the picture ----------------

/** Two or three lines summing up the game for the sports with their own situation. */
@Composable
internal fun SituationSummary(game: State<LiveGameState?>) {
    val lines by remember { derivedStateOf { game.value?.let { summaryLines(it) }.orEmpty() } }
    if (lines.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MagColors.overlay(0.06f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        lines.forEachIndexed { i, t ->
            Text(
                t, style = if (i == 0) MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold) else MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = if (i == 0) Color.White else MagColors.Mute, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun summaryLines(g: LiveGameState): List<String> {
    val f = g.fixture
    g.football?.let { s ->
        val offense = s.drive?.side ?: s.possession
        val o = offense?.let { side(f, it) }; val d = offense?.let { side(f, other(it)) }
        val head = listOfNotNull(periodLabel(g), s.downDistanceText ?: s.ballOn?.takeIf { o != null }?.let { "Ball on " + yardLine(it, o!!, d!!) }).metaLine()
        val drive = s.drive?.let { dr -> "${teamAbbr(side(f, dr.side))} drive: " + dr.description.ifBlank { "${dr.plays.size} plays" } + (dr.result?.let { "\u2003$it" } ?: "") }
        val earlier = s.drives.takeLast(4).takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Earlier: ") { "${teamAbbr(side(f, it.side))} ${it.result}" }
        return listOfNotNull(head.ifBlank { null }, drive, earlier)
    }
    g.basketball?.let { s ->
        fun pct(side: TeamSide): String {
            val t = s.shots.filter { it.side == side }
            val m = t.count { it.made }
            return "${teamAbbr(side(f, side))} $m/${t.size}" + if (t.isNotEmpty()) " ${m * 100 / t.size}%" else ""
        }
        fun threes(side: TeamSide) = s.shots.filter { it.side == side && it.points == 3 }.let { "${teamAbbr(side(f, side))} ${it.count { x -> x.made }}/${it.size}" }
        return listOfNotNull(periodLabel(g), "FG ${pct(TeamSide.AWAY)}\u2003${pct(TeamSide.HOME)}", "3PT ${threes(TeamSide.AWAY)}\u2003${threes(TeamSide.HOME)}")
    }
    g.hockey?.let { s ->
        val goals = s.shots.filter { it.kind == HockeyShotKind.GOAL }.takeLast(3).joinToString(", ") { "${teamAbbr(side(f, it.side))} ${it.shooter ?: "goal"}" }
        return listOfNotNull(
            listOfNotNull(periodLabel(g), s.strength).metaLine().ifBlank { null },
            "Shots on goal ${teamAbbr(f.away)} ${s.onGoal(TeamSide.AWAY)}\u2003${teamAbbr(f.home)} ${s.onGoal(TeamSide.HOME)}",
            goals.takeIf { it.isNotBlank() }?.let { "Goals: $it" },
        )
    }
    return emptyList()
}

/** Which picture the side column draws. */
internal enum class FanSport { BASEBALL, FOOTBALL, BASKETBALL, HOCKEY, OTHER }

internal fun fanSport(g: LiveGameState?): FanSport = when {
    g?.baseball != null -> FanSport.BASEBALL
    g?.football != null -> FanSport.FOOTBALL
    g?.basketball != null -> FanSport.BASKETBALL
    g?.hockey != null -> FanSport.HOCKEY
    else -> FanSport.OTHER
}

/** Legend under a picture, as text (static). */
@Composable
internal fun Legend(items: List<Pair<Color, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (c, t) -> LegendRow(c, t) }
    }
}

internal val FootballLegend = listOf(SportsPalette.Scrimmage to "Scrimmage", Gold to "To gain", Red to "Loss")
internal val ShotLegend = listOf(Color.White to "Made", Miss to "Missed")
internal val RinkLegend = listOf(Gold to "Goal", Color.White to "On goal", Miss to "Missed")
