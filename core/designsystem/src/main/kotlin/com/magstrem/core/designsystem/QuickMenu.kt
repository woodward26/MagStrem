package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * A card's quick menu (hold OK, or the Menu key), over a dimmed screen: a title and its entries. The cursor starts on
 * the first entry and stays inside; Back closes it. [openedFor] changes when the menu is opened for another card, so
 * the cursor goes back to the first entry.
 */
@Composable
fun QuickMenu(title: String, labels: List<String>, onPick: (Int) -> Unit, onDismiss: () -> Unit, openedFor: Any? = title) {
    val first = remember { FocusRequester() }
    LaunchedEffect(openedFor) { first.requestWhenReady() }
    BackLayer(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(MagColors.scrim(0.55f)), contentAlignment = Alignment.Center) {
        GlassPanel(Modifier.width(400.dp)) {
            Column(
                Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
                labels.forEachIndexed { i, label ->
                    MagFocusSurface(
                        onClick = { onPick(i) }, shape = RoundedCornerShape(3.dp), border = null, focusedScale = 1.02f, container = MagColors.overlay(0.06f),
                        modifier = Modifier.fillMaxWidth().height(44.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    ) {
                        Box(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                            Text(label, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextPrimary)
                        }
                    }
                }
            }
        }
    }
}
