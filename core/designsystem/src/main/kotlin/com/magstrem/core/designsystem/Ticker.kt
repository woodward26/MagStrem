package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.magstrem.core.model.TickerItem
import java.text.DateFormat
import java.util.Date

val TickerHeight = 36.dp

/**
 * Score ticker: a strip along the bottom of the screen that scrolls continuously. It is not focusable, so it
 * never takes the remote away from the guide or the player, and new results are swapped in only when the
 * strip comes round to its start, so it never jumps. The scroll is drawn by the GPU (a translation in the
 * draw phase): no layout or recomposition per frame.
 */
@Composable
fun ScoreTicker(items: List<TickerItem>, modifier: Modifier = Modifier, label: String = "Latest scores") {
    var shown by remember { mutableStateOf(items) }
    var pending by remember { mutableStateOf<List<TickerItem>?>(null) }
    LaunchedEffect(items) { if (shown.isEmpty() || items.isEmpty()) shown = items else if (items != shown) pending = items }
    val offset = remember { mutableFloatStateOf(0f) }
    var loopWidth by remember { mutableIntStateOf(0) }
    val speed = with(LocalDensity.current) { 42.dp.toPx() } // px per second: readable at a glance from a sofa
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { t ->
                if (last != 0L && loopWidth > 0) {
                    var o = offset.floatValue - speed * ((t - last).coerceAtMost(100_000_000L)) / 1e9f
                    if (o <= -loopWidth) {
                        o += loopWidth
                        pending?.let { shown = it; pending = null }
                    }
                    offset.floatValue = o
                }
                last = t
            }
        }
    }
    Row(
        modifier.fillMaxWidth().height(TickerHeight)
            // A solid elevated strip with a hairline on top: content above never shows through it.
            .background(MagColors.S2)
            .drawBehind { drawRect(MagColors.Line, size = Size(size.width, 1.dp.toPx())) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(), style = MagType.Tag.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.OnSky, maxLines = 1,
            // Starts inside the TV's title-safe margin, so the label is never cut off by overscan.
            modifier = Modifier.padding(start = 48.dp, end = 4.dp).clip(RoundedCornerShape(6.dp)).background(MagColors.Sky).padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.CenterStart) {
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = offset.floatValue }, verticalAlignment = Alignment.CenterVertically) {
                // Two copies side by side: when the first has scrolled out, the second sits exactly where it began.
                Row(Modifier.onSizeChanged { loopWidth = it.width }, verticalAlignment = Alignment.CenterVertically) { shown.forEach { TickerEntry(it) } }
                Row(verticalAlignment = Alignment.CenterVertically) { shown.forEach { TickerEntry(it) } }
            }
        }
    }
}

@Composable
private fun TickerEntry(item: TickerItem) {
    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LeagueMark(item)
        when (item) {
            is TickerItem.Score -> {
                val hide = LocalHideScores.current
                val over = item.state == TickerItem.State.FINAL && !hide
                val awayWon = over && (item.awayScore?.toIntOrNull() ?: 0) > (item.homeScore?.toIntOrNull() ?: 0)
                val homeWon = over && (item.homeScore?.toIntOrNull() ?: 0) > (item.awayScore?.toIntOrNull() ?: 0)
                Side(item.away, item.awayScore.takeUnless { hide }, dim = homeWon)
                Side(item.home, item.homeScore.takeUnless { hide }, dim = awayWon)
                when (item.state) {
                    TickerItem.State.LIVE -> {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(MagColors.Live))
                        Text("LIVE", style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Live)
                        Text(item.detail, style = MagType.Badge.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = MagColors.Mute, maxLines = 1)
                    }
                    // "F/OT" would tell how close it was.
                    TickerItem.State.FINAL -> Text(if (hide) "FINAL" else item.detail, style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Mute)
                    TickerItem.State.UPCOMING -> Text(
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.startMillis)),
                        style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = MagColors.Sky,
                    )
                }
            }
            is TickerItem.Headline -> {
                Icon(MagIcons.News, contentDescription = null, tint = MagColors.Mute, modifier = Modifier.size(14.dp))
                Text("NEWS", style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Text)
                Text(item.text, style = MagType.Badge.copy(fontSize = 12.sp, letterSpacing = 0.sp), color = MagColors.Text, maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        // A full-height hairline between games, so neighbouring scores never read as one.
        Box(Modifier.width(1.dp).height(20.dp).background(MagColors.Line))
    }
}

@Composable
private fun Side(team: String, score: String?, dim: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(team, style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = MagFonts.Display), color = if (dim) MagColors.Mute else MagColors.Text)
        if (score != null) Text(score, style = MagType.Score.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"), color = if (dim) MagColors.Mute else MagColors.Text)
    }
}

/** The league's logo as ESPN publishes it, or its short name while the logo loads or when there is none. */
@Composable
private fun LeagueMark(item: TickerItem) {
    val logo = when (item) { is TickerItem.Score -> item.leagueLogo; is TickerItem.Headline -> item.leagueLogo }
    var failed by remember(logo) { mutableStateOf(false) }
    if (logo != null && !failed) {
        AsyncImage(model = logo, contentDescription = item.feed.label, onError = { failed = true }, modifier = Modifier.size(18.dp))
    } else {
        Text(item.feed.label.split(' ').joinToString("") { it.take(1) }.takeIf { item.feed.label.contains(' ') } ?: item.feed.label,
            style = MagType.Badge.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MagColors.Sky)
    }
}
