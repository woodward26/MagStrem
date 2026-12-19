package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * Audio sync: Left/Right on the slider-like row move the sound 50 ms earlier or later; the buttons jump by
 * half a second; Reset puts it back. The shift stays for every channel until changed.
 */
@Composable
fun AudioSyncPanel(delayMs: Int, audioSummary: String?, focus: FocusRequester, onAdjust: (Int) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    val step = com.magstrem.core.model.AudioSync.STEP_MS
    Column(
        modifier.fillMaxHeight().width(400.dp).background(MagColors.panel(0.95f)).padding(top = 30.dp, start = 22.dp, end = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Audio sync", style = MagType.Section.copy(fontSize = 20.sp), color = MagColors.Text)
        Text(
            "If lips move before you hear the words, move the sound earlier; if you hear them first, later.",
            style = MaterialTheme.typography.bodySmall, color = MagColors.Mute,
        )
        MagFocusSurface(
            onClick = {}, shape = RoundedCornerShape(3.dp), border = null, focusedScale = 1.02f,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionLeft -> { onAdjust(-step); true }
                    androidx.compose.ui.input.key.Key.DirectionRight -> { onAdjust(step); true }
                    else -> false
                }
            },
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("‹ earlier", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
                Text(
                    com.magstrem.core.model.AudioSync.label(delayMs), style = MagType.Score.copy(fontSize = 17.sp), color = MagColors.TextPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f),
                )
                Text("later ›", style = MaterialTheme.typography.bodySmall, color = MagColors.TextSecondary)
            }
        }
        TvButtonRow(atScreenEdge = false) {
            MagButton("−0.5 s", { onAdjust(-500) }, compact = true)
            MagButton("+0.5 s", { onAdjust(500) }, compact = true)
            MagButton("Reset", { onAdjust(0) }, compact = true, enabled = delayMs != 0)
        }
        Text(
            "Works on sound the TV decodes. Sound passed straight to a receiver (Dolby, DTS) is not moved; set the delay on the receiver then." +
                (audioSummary?.let { "\nNow: $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MagColors.Mute,
        )
    }
}

