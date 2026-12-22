package com.magstrem.feature.vod

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.GlassPanel
import com.magstrem.core.designsystem.LocalMagAccent
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.MagFocusSurface
import com.magstrem.core.designsystem.MagIcons
import com.magstrem.core.designsystem.MagType
import com.magstrem.core.designsystem.readsAs
import com.magstrem.core.model.Chapter
import com.magstrem.core.model.Chapters
import com.magstrem.core.model.FilmBadge
import com.magstrem.core.model.MediaItem

// What lies over a playing film, shared by the standard player and mpv: the title, what the file is made of, the
// chapters on the progress bar, and a row of round buttons. Everything used less often is behind the last button.

/** A round button of the row. [label] says what it does: written beside the row while it has focus, and read out. */
internal class FilmButton(val id: String, val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** A row of the More panel: what it is, its present value, and what OK does. */
internal class FilmOption(val name: String, val value: String?, val onClick: () -> Unit)

@Composable
internal fun FilmOverlay(
    item: MediaItem?,
    badges: List<FilmBadge>,
    chapters: List<Chapter>,
    positionMs: Long,
    durationMs: Long,
    buttons: List<FilmButton>,
    /** The button that takes the cursor when [focus] is asked for: Play, or the one whose panel just closed. */
    focusId: String,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    /** A line over the title: the viewer's own channel this film plays in. */
    channelLine: String? = null,
    /** Where the viewer is moving to, before the player jumps there, and a small picture of that place. */
    scrubTargetMs: Long? = null,
    preview: ImageBitmap? = null,
    /** At the right, above the bar (Skip intro). */
    trailing: @Composable () -> Unit = {},
) {
    val shownMs = scrubTargetMs ?: positionMs
    fun fraction(ms: Long) = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, MagColors.scrim(0.62f), MagColors.scrim(0.92f))))
            .padding(start = 56.dp, end = 56.dp, top = 64.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f)) {
                channelLine?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = MagColors.Sky, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                item?.let {
                    Text(it.seriesTitle ?: it.displayTitle, style = MagType.ScreenTitle.copy(fontSize = 34.sp, lineHeight = 38.sp), color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (it.seriesTitle != null) {
                        Text(it.displayTitle, style = MaterialTheme.typography.titleMedium, color = MagColors.TextOnArt.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (badges.isNotEmpty()) FilmBadges(badges, Modifier.padding(top = 10.dp))
            }
            trailing()
        }
        if (scrubTargetMs != null && preview != null) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                val x = (maxWidth - 240.dp) * fraction(scrubTargetMs)
                Image(preview, contentDescription = null, modifier = Modifier.offset(x = x).width(240.dp).height(135.dp).clip(RoundedCornerShape(3.dp)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                Chapters.nameAt(chapters, shownMs).orEmpty(), style = MaterialTheme.typography.titleSmall, color = MagColors.TextOnArt,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            // While moving, the time is the place the player will jump to.
            Text(formatTime(shownMs), style = MaterialTheme.typography.labelLarge, color = if (scrubTargetMs != null) MagColors.Sky else MagColors.TextOnArt)
            if (durationMs > 0) Text("−" + formatTime((durationMs - shownMs).coerceAtLeast(0)), style = MaterialTheme.typography.labelLarge, color = MagColors.TextOnArt.copy(alpha = 0.7f))
        }
        ChapterBar(Chapters.cuts(chapters, durationMs), { fraction(shownMs) })
        FilmButtons(buttons, focusId, focus, Modifier.padding(top = 12.dp))
    }
}

/** The badges: the picture size and the source bright, the technical facts after them quieter. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilmBadges(badges: List<FilmBadge>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        badges.forEach { b ->
            val ink = if (b.bright) MagColors.TextOnArt else MagColors.TextOnArt.copy(alpha = 0.72f)
            val shape = RoundedCornerShape(5.dp)
            Row(
                Modifier.height(24.dp).border(if (b.bright) 1.5.dp else 1.dp, if (b.bright) ink else MagColors.TextOnArt.copy(alpha = 0.38f), shape).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (b.source) Icon(MagIcons.Globe, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
                Row(Modifier.readsAs(b.words)) {
                    Text(b.strong, style = MagType.Badge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = ink, maxLines = 1)
                    if (b.light.isNotEmpty()) Text(b.light, style = MagType.Badge.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = ink, maxLines = 1)
                }
            }
        }
    }
}

/**
 * The progress bar, cut where chapters begin ([cuts]: fractions of its length). [progress] is read while drawing: a
 * moving position repaints the bar without composing anything again.
 */
@Composable
private fun ChapterBar(cuts: List<Float>, progress: () -> Float, modifier: Modifier = Modifier) {
    val played = LocalMagAccent.current.color
    val track = MagColors.TextOnArt.copy(alpha = 0.28f)
    Box(
        modifier.fillMaxWidth().height(6.dp).drawBehind {
            val gap = 3.dp.toPx()
            val r = CornerRadius(size.height / 2)
            val until = size.width * progress().coerceIn(0f, 1f)
            val edges = listOf(0f) + cuts.map { it * size.width } + size.width
            edges.zipWithNext { from, to ->
                val left = if (from == 0f) 0f else from + gap / 2
                val right = if (to == size.width) to else to - gap / 2
                if (right <= left) return@zipWithNext
                drawRoundRect(track, Offset(left, 0f), Size(right - left, size.height), r)
                if (until > left) drawRoundRect(played, Offset(left, 0f), Size(minOf(until, right) - left, size.height), r)
            }
        },
    )
}

@Composable
private fun FilmButtons(buttons: List<FilmButton>, focusId: String, focus: FocusRequester, modifier: Modifier = Modifier) {
    var under by remember { mutableStateOf<String?>(null) }
    val target = if (buttons.any { it.id == focusId }) focusId else buttons.first().id
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            // Left and Right stop at the ends. Not tvRowGroup: its rule for coming in would send every request for focus to
            // the first button, and a panel that closes gives the cursor back to the button that opened it.
            Modifier.focusProperties {
                onExit = { if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange() }
                onEnter = { if (requestedFocusDirection == FocusDirection.Down) focus.requestFocus() }
            }.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            buttons.forEach { b ->
                MagFocusSurface(
                    onClick = b.onClick, shape = CircleShape, border = null, container = Color.Transparent, focusedScale = 1.08f,
                    modifier = Modifier.size(46.dp).then(if (b.id == target) Modifier.focusRequester(focus) else Modifier)
                        .onFocusChanged { if (it.isFocused) under = b.id else if (under == b.id) under = null }
                        .semantics { contentDescription = b.label },
                ) {
                    Icon(b.icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(22.dp))
                }
            }
        }
        // What the button under the cursor does: the pictures alone would have to be learnt.
        buttons.firstOrNull { it.id == under }?.let {
            Text(it.label, style = MaterialTheme.typography.titleSmall, color = MagColors.TextOnArt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

/** The file's chapters; OK jumps to one. Opens with the cursor on the one playing. */
@Composable
internal fun ChaptersPanel(chapters: List<Chapter>, positionMs: Long, focus: FocusRequester, modifier: Modifier = Modifier, onSelect: (Chapter) -> Unit) {
    // Where it opened: the playhead moving into the next chapter must not take the cursor along.
    val opened = remember { Chapters.indexAt(chapters, positionMs).coerceAtLeast(0) }
    val playing = Chapters.indexAt(chapters, positionMs)
    GlassPanel(modifier.fillMaxHeight().width(440.dp).padding(vertical = 24.dp)) {
        Column {
            Text("Chapters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = (opened - 2).coerceAtLeast(0)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(chapters) { i, c ->
                    ListItem(
                        selected = i == playing, onClick = { onSelect(c) }, modifier = if (i == opened) Modifier.focusRequester(focus) else Modifier,
                        headlineContent = { Text(Chapters.name(chapters, i), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Text(formatTime(c.startMs), style = MaterialTheme.typography.labelLarge) },
                    )
                }
            }
        }
    }
}

/** Everything not in the row of buttons, in words, with its present value. [about]: how this film is being played. */
@Composable
internal fun MorePanel(about: String, options: List<FilmOption>, focus: FocusRequester, modifier: Modifier = Modifier) {
    GlassPanel(modifier.fillMaxHeight().width(440.dp).padding(vertical = 24.dp)) {
        Column {
            Text("More", style = MaterialTheme.typography.titleLarge)
            if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary, modifier = Modifier.padding(top = 2.dp))
            LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(options, key = { _, o -> o.name }) { i, o ->
                    ListItem(
                        selected = false, onClick = o.onClick, modifier = if (i == 0) Modifier.focusRequester(focus) else Modifier,
                        headlineContent = { Text(o.name) },
                        trailingContent = o.value?.let { v -> { Text(v, style = MaterialTheme.typography.labelLarge) } },
                    )
                }
            }
        }
    }
}
