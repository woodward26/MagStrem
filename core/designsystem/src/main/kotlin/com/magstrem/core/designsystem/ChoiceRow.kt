package com.magstrem.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/**
 * A setting with a fixed list of choices, opened like a drop-down: OK on the row lists the choices under it, the
 * current one ticked and focused; OK on a choice picks it and closes the list; Back (or OK on the row again) closes
 * it unchanged. Focus goes back to the row when the list closes.
 *
 * [detail] is an optional one-line note under each choice. [initiallyOpen] is for previews and screenshots.
 */
@Composable
fun <T> ChoiceRow(
    title: String,
    choices: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    detail: (T) -> String? = { null },
    initiallyOpen: Boolean = false,
) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    var refocusRow by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val current = remember { FocusRequester() }
    val close = { open = false; refocusRow = true }
    // A screen that handles Back itself (Settings: pane → rail) sees the key first, so the open list also joins
    // the screen's Back layers; the screen closes the newest layer before its own rule.
    BackLayer(enabled = open) { close() }
    Column(modifier.fillMaxWidth().onBackKey { if (open) { close(); true } else false }) {
        SettingRow(
            title, label(selected), { if (open) close() else open = true }, Modifier.focusRequester(row), subtitle = subtitle,
            trailing = { Chevron(up = open, Modifier.padding(start = 10.dp)) },
        )
        if (open) {
            Column(
                Modifier.fillMaxWidth().padding(start = 18.dp, top = 2.dp, bottom = 6.dp).testTag("choices:$title"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                choices.forEach { c ->
                    val isSelected = c == selected
                    ChoiceOption(
                        label(c), detail(c), isSelected, onClick = { onSelect(c); close() },
                        modifier = if (isSelected) Modifier.focusRequester(current) else Modifier,
                    )
                }
            }
            LaunchedEffect(Unit) { runCatching { current.requestFocus() } }
        }
    }
    LaunchedEffect(open, refocusRow) {
        if (!open && refocusRow) {
            runCatching { row.requestFocus() }
            refocusRow = false
        }
    }
}

@Composable
private fun ChoiceOption(label: String, detail: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val large = LocalLargeRows.current
    MagFocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(if (large) 10.dp else 8.dp), border = null, focusedScale = 1.02f, selected = selected) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (large) 48.dp else 32.dp).padding(horizontal = if (large) 14.dp else 10.dp, vertical = if (large) 8.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tick(visible = selected, Modifier.padding(end = if (large) 12.dp else 8.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = RowText.title(), color = MagColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = RowText.subtitle(), color = MagColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A small chevron: down while the list is closed, up while it is open. */
@Composable
private fun Chevron(up: Boolean, modifier: Modifier = Modifier) {
    val color = MagColors.TextSecondary
    Canvas(modifier.size(if (LocalLargeRows.current) 14.dp else 11.dp)) {
        val w = size.width
        val h = size.height
        val top = h * 0.32f
        val bottom = h * 0.68f
        val path = Path().apply {
            if (up) { moveTo(w * 0.15f, bottom); lineTo(w * 0.5f, top); lineTo(w * 0.85f, bottom) }
            else { moveTo(w * 0.15f, top); lineTo(w * 0.5f, bottom); lineTo(w * 0.85f, top) }
        }
        drawPath(path, color, style = Stroke(width = w * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The tick beside the current choice (space kept for it on the others, so the labels line up). */
@Composable
private fun Tick(visible: Boolean, modifier: Modifier = Modifier) {
    val color = if (visible) MagColors.Ok else Color.Transparent
    Canvas(modifier.size(if (LocalLargeRows.current) 16.dp else 12.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply { moveTo(w * 0.12f, h * 0.55f); lineTo(w * 0.4f, h * 0.82f); lineTo(w * 0.9f, h * 0.2f) }
        drawPath(path, color, style = Stroke(width = w * 0.16f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
