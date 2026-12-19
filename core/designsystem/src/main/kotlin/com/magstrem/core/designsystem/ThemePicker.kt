package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.model.metaLine

/**
 * A small mock of the interface drawn with [tokens] only: background, cards (one focused), guide text, progress
 * and a live badge. Everything inside reads [LocalThemeTokens], which this card provides, so previewing a theme
 * repaints this card alone; the rest of the app keeps the active theme until the viewer confirms.
 */
@Composable
fun ThemePreviewCard(tokens: ThemeTokens, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalThemeTokens provides tokens) {
        val t = themeTokens()
        Column(
            modifier.clip(RoundedCornerShape(4.dp)).background(t.background).border(1.dp, t.borderSubtle, RoundedCornerShape(4.dp)).padding(14.dp)
                .semantics { contentDescription = "Preview of ${t.name}" },
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(t.name, style = MaterialTheme.typography.titleSmall, color = t.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until 3) {
                    val focused = i == 0
                    val shape = RoundedCornerShape(3.dp)
                    val fill = if (focused && t.focusStyle == FocusStyle.FILL) t.focusFill else t.surface
                    Box(
                        Modifier.width(if (focused) 86.dp else 78.dp).height(if (focused) 52.dp else 48.dp).clip(shape).background(fill)
                            .border(if (focused) t.focusRingWidth else 1.dp, if (focused) t.focusRing else t.borderSubtle, shape)
                            .padding(7.dp),
                    ) {
                        Text(
                            listOf("News", "Sport", "Films")[i], style = MaterialTheme.typography.labelMedium,
                            color = if (focused && t.focusStyle == FocusStyle.FILL) t.onFocusFill else t.textPrimary,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(2.dp)).background(t.liveBadge).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("Live", style = MagType.Badge, color = Color.White)
                }
                Text("Evening news\u200318:00–19:00", style = MaterialTheme.typography.bodyMedium, color = t.textSecondary)
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.overlay.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxWidth(0.6f).height(4.dp).background(t.primary))
            }
        }
    }
}

/** The accent swatches: 12 hues, vivid and soft, generated rather than spelled out. */
val AccentSwatches: List<Long> by lazy {
    listOf(0.62f, 0.75f).flatMap { l -> (0 until 12).map { i -> (AccentColor.fromHsl(i * 30f, 0.85f, l).toLong() and 0xFFFFFF) } }
}

/**
 * A colour grid for the remote (no keyboard): D-pad between swatches, OK picks. The picked colour is made safe for
 * the theme by [ThemeManager.withAccent]; [note] tells the viewer when it was adjusted.
 */
@Composable
fun AccentGrid(selected: Long?, onPick: (Long) -> Unit, modifier: Modifier = Modifier, note: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentSwatches.chunked(12).forEach { row ->
            Row(Modifier.tvRowGroup(atScreenEdge = false), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { hex ->
                    val c = Color(0xFF000000L or hex)
                    MagFocusSurface(
                        onClick = { onPick(hex) }, shape = CircleShape, container = c, border = null,
                        focusedScale = FocusSpec.CARD_SCALE, selected = hex == selected,
                        modifier = Modifier.size(34.dp).semantics { contentDescription = "Accent #%06X".format(hex) },
                    ) {}
                }
            }
        }
        val label = selected?.let { "#%06X".format(it) } ?: "Theme colour"
        Text(listOfNotNull(label, note).metaLine(), style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
    }
}
