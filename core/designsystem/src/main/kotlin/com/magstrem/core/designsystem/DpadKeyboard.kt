package com.magstrem.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key as InputKey
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.insertTextAtCursor
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setText
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Which on-screen layout a field gets. */
enum class KeyboardLayout {
    /** Letters and digits (names, user names). */
    TEXT,
    /** An address: a row of "http://", ".com", "/" and friends. */
    URL,
    /** A password or API key: letters, digits, symbols, with Show/Hide. */
    PASSWORD,
}

/** One key of the D-pad keyboard. */
sealed interface DpadKey {
    val label: String
    /** What a screen reader says. */
    val spoken: String get() = label

    data class Char(val c: kotlin.Char) : DpadKey { override val label = c.toString() }
    /** Adds several characters at once ("https://", ".com"). */
    data class Insert(val text: String) : DpadKey { override val label = text }
    data object Shift : DpadKey { override val label = "⇧"; override val spoken = "Shift" }
    data object Symbols : DpadKey { override val label = "#+=" ; override val spoken = "Symbols" }
    data object Letters : DpadKey { override val label = "abc"; override val spoken = "Letters" }
    data object Space : DpadKey { override val label = "Space" }
    data object Backspace : DpadKey { override val label = "⌫"; override val spoken = "Delete" }
    data object Clear : DpadKey { override val label = "Clear" }
    data object Reveal : DpadKey { override val label = "Show"; override val spoken = "Show or hide" }
    data object SystemKeyboard : DpadKey { override val label = "TV keyboard" }
    /** Adds the TV's clipboard (shown only while it holds text). */
    data object Paste : DpadKey { override val label = "Paste" }
    data object Done : DpadKey { override val label = "Done" }
}

/** The keyboard's layouts and what each key does to the text (pure, unit-tested). */
object DpadKeyboardModel {
    private const val DIGITS = "1234567890"
    private val LETTERS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private const val SYMBOLS_1 = "!@#$%^&*()"
    private const val SYMBOLS_2 = "-_=+[]{};:"
    private const val SYMBOLS_3 = "'\",.<>/?\\|"
    private const val SYMBOLS_4 = "~`"

    fun rows(layout: KeyboardLayout, shifted: Boolean, symbols: Boolean, canReveal: Boolean = layout == KeyboardLayout.PASSWORD, canPaste: Boolean = false): List<List<DpadKey>> {
        fun chars(s: String) = s.map { DpadKey.Char(if (shifted) it.uppercaseChar() else it) }
        val main: List<List<DpadKey>> = if (symbols) {
            listOf(DIGITS.map { DpadKey.Char(it) }, SYMBOLS_1.map { DpadKey.Char(it) }, SYMBOLS_2.map { DpadKey.Char(it) }, (SYMBOLS_3 + SYMBOLS_4).map { DpadKey.Char(it) })
        } else {
            listOf(
                DIGITS.map { DpadKey.Char(it) },
                chars(LETTERS[0]),
                chars(LETTERS[1]) + DpadKey.Char('@'),
                listOf(DpadKey.Shift) + chars(LETTERS[2]) + listOf(DpadKey.Char('.'), DpadKey.Char('-'), DpadKey.Char('_')),
            )
        }
        val shortcuts: List<DpadKey> = when (layout) {
            KeyboardLayout.URL -> listOf("http://", "https://", "www.", ".com", ".net", "/", ":", "?").map { DpadKey.Insert(it) }
            else -> emptyList()
        }
        val bottom = buildList {
            add(if (symbols) DpadKey.Letters else DpadKey.Symbols)
            add(DpadKey.Space)
            add(DpadKey.Backspace)
            add(DpadKey.Clear)
            if (canReveal) add(DpadKey.Reveal)
            if (canPaste) add(DpadKey.Paste)
            add(DpadKey.SystemKeyboard)
            add(DpadKey.Done)
        }
        return listOfNotNull(shortcuts.takeIf { it.isNotEmpty() }) + main + listOf(bottom)
    }

    /** The text after [key] on [value]; keys that change the keyboard itself leave it as it is. */
    fun apply(value: String, key: DpadKey, maxLength: Int = 2_048): String = when (key) {
        is DpadKey.Char -> (value + key.c).take(maxLength)
        is DpadKey.Insert -> (value + key.text).take(maxLength)
        DpadKey.Space -> (value + " ").take(maxLength)
        DpadKey.Backspace -> value.dropLast(1)
        DpadKey.Clear -> ""
        else -> value
    }
}

/**
 * A keyboard for the remote: a grid of keys moved through with the D-pad, OK types. Shift applies to the next
 * letter; Symbols swaps the letters for punctuation; the URL layout adds a row of address pieces; the password layout
 * adds Show/Hide. "TV keyboard" hands the field to the TV's own keyboard (voice, a phone remote app). Paste is there
 * while the clipboard holds text. Back closes.
 */
@Composable
fun DpadKeyboard(
    value: String,
    onValueChange: (String) -> Unit,
    layout: KeyboardLayout,
    onDone: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onSystemKeyboard: (() -> Unit)? = null,
    onReveal: (() -> Unit)? = null,
    revealed: Boolean = false,
    onPaste: (() -> Unit)? = null,
) {
    // On a screen that keeps its open layers (LocalBackLayers), Back closes the keys before what they belong to.
    BackLayer(onBack = onClose)
    var shifted by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    val rows = DpadKeyboardModel.rows(layout, shifted, symbols, canReveal = onReveal != null && layout == KeyboardLayout.PASSWORD, canPaste = onPaste != null)
    Column(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(MagColors.S1)
            .border(1.dp, MagColors.VeilLine, RoundedCornerShape(4.dp))
            .padding(12.dp)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyUp && (e.key == InputKey.Back || e.key == InputKey.Escape)) { onClose(); true }
                else e.key == InputKey.Back || e.key == InputKey.Escape
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { i, key ->
                    val firstLetter = r == (if (layout == KeyboardLayout.URL) 2 else 1) && i == 0
                    KeyCap(
                        label = when (key) {
                            DpadKey.Reveal -> if (revealed) "Hide" else "Show"
                            DpadKey.Shift -> if (shifted) "⇧ on" else "⇧"
                            else -> key.label
                        },
                        spoken = key.spoken,
                        wide = (key is DpadKey.Insert && key.text.length > 2) || key == DpadKey.Space || key.label.length > 3,
                        modifier = if (firstLetter) Modifier.focusRequester(first) else Modifier,
                    ) {
                        when (key) {
                            DpadKey.Shift -> shifted = !shifted
                            DpadKey.Symbols -> symbols = true
                            DpadKey.Letters -> symbols = false
                            DpadKey.Done -> onDone()
                            DpadKey.Reveal -> onReveal?.invoke()
                            DpadKey.SystemKeyboard -> onSystemKeyboard?.invoke()
                            DpadKey.Paste -> onPaste?.invoke()
                            else -> {
                                onValueChange(DpadKeyboardModel.apply(value, key))
                                if (shifted && key is DpadKey.Char && key.c.isLetter()) shifted = false
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String, spoken: String, wide: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    MagFocusSurface(
        onClick = onClick, shape = RoundedCornerShape(3.dp), border = null, container = MagColors.overlay(0.10f),
        modifier = modifier.width(if (wide) 104.dp else 44.dp).heightIn(min = 40.dp).semantics { contentDescription = spoken },
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MagColors.TextPrimary, maxLines = 1, modifier = Modifier.align(Alignment.Center))
    }
}

/**
 * The field shown in place of a text box when the on-screen keyboard is used: the value (dots for a password unless
 * shown), focusable, OK opens the keyboard. Never a text editor, so the TV's own keyboard does not pop up; text typed
 * from a keyboard or a phone app, and the Paste key, still reach it ([typedInput] on the field around it).
 */
@Composable
internal fun DpadFieldBox(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String?,
    masked: Boolean,
    open: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(3.dp)
    MagFocusSurface(
        onClick = onOpen, shape = shape, border = null, focusedScale = 1f,
        container = if (focused || open) MagColors.S2 else MagColors.Veil,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .border(if (focused || open) 2.dp else 1.dp, if (focused || open) MagColors.Sky else MagColors.VeilLine, shape)
            // Accessibility services (and voice input) can still fill the field directly.
            .semantics {
                contentDescription = label
                setText { t -> onValueChange(t.text); true }
                insertTextAtCursor { t -> onValueChange(value + t.text); true }
                if (masked) password()
            },
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            val shown = if (masked) "•".repeat(value.length) else value
            if (value.isEmpty()) Text(placeholder ?: "Press OK to type", style = MaterialTheme.typography.bodyLarge, color = if (focused) MagColors.TextSecondary else MagColors.Mute.copy(alpha = 0.7f))
            // TextPrimary turns dark on the light focus fill; the plain text colour would vanish on it.
            else Text(shown + if (open) "▏" else "", style = MaterialTheme.typography.bodyLarge, color = MagColors.TextPrimary, maxLines = 1)
        }
    }
}
