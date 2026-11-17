package com.magstrem.core.designsystem

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * Entering a profile PIN with the remote: each arrow (or digit) press adds one hidden dot, OK confirms, Back
 * removes the last press or, with nothing entered, cancels. Presses are never shown, only counted.
 *
 * [error] is shown under the dots (wrong PIN, wait time); the pad clears itself when it changes.
 */
@Composable
fun PinPad(
    title: String,
    message: String,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    minLength: Int = 4,
    maxLength: Int = 8,
) {
    var entered by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    LaunchedEffect(error) { if (error != null) entered = "" }
    BackHandler { if (entered.isNotEmpty()) entered = entered.dropLast(1) else onCancel() }
    Box(modifier.fillMaxSize().background(MagColors.panel(0.9f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(560.dp)
                .semantics { contentDescription = "PIN entry, ${entered.length} presses" }
                .focusRequester(focus)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val code = e.key.nativeKeyCode
                    val press = when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> 'U'
                        KeyEvent.KEYCODE_DPAD_DOWN -> 'D'
                        KeyEvent.KEYCODE_DPAD_LEFT -> 'L'
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 'R'
                        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (code - KeyEvent.KEYCODE_0)
                        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (code - KeyEvent.KEYCODE_NUMPAD_0)
                        else -> null
                    }
                    when {
                        press != null -> { if (entered.length < maxLength) entered += press; true }
                        code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (entered.length >= minLength) { val pin = entered; entered = ""; onSubmit(pin) }
                            true
                        }
                        else -> false
                    }
                }
                .focusable(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.displaySmall, color = MagColors.Text, textAlign = TextAlign.Center)
            Text(message, style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary, textAlign = TextAlign.Center)
            Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(maxOf(minLength, entered.length)) { i ->
                    Box(Modifier.size(18.dp).clip(CircleShape).background(if (i < entered.length) MagColors.Sky else MagColors.S2))
                }
            }
            Text(
                error ?: if (entered.length >= minLength) "OK to confirm · Back to undo a press" else "Back to undo a press, or to cancel",
                style = MaterialTheme.typography.bodyMedium, color = if (error != null) MagColors.Live else MagColors.Mute, textAlign = TextAlign.Center,
            )
        }
    }
}
