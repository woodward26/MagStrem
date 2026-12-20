package com.magstrem.core.designsystem

import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext

/** One change to a text field that came from outside the on-screen keyboard. */
sealed interface TypedEdit {
    data class Insert(val text: String) : TypedEdit
    data object Backspace : TypedEdit
    /** The Paste key, Ctrl+V or Shift+Insert: the TV's clipboard goes in. */
    data object Paste : TypedEdit
}

/**
 * Text that reaches a field as key presses rather than through the on-screen keyboard: a hardware or Bluetooth
 * keyboard, or a phone app that types on the TV over the network (such apps send each character as a key press, and
 * send Paste as the Paste key). Pure, so it is unit-tested.
 */
object TypedInput {
    fun edit(keyCode: Int, unicode: Int, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false): TypedEdit? {
        if (keyCode == KeyEvent.KEYCODE_PASTE || (ctrl && keyCode == KeyEvent.KEYCODE_V) || (shift && keyCode == KeyEvent.KEYCODE_INSERT)) return TypedEdit.Paste
        if (ctrl) return null // other shortcuts
        if (keyCode == KeyEvent.KEYCODE_DEL) return TypedEdit.Backspace
        if (unicode > 0 && Character.isValidCodePoint(unicode) && !Character.isISOControl(unicode)) return TypedEdit.Insert(String(Character.toChars(unicode)))
        if (alt) return null
        // A key map that gives no characters (seen on some boxes): letters and digits by their key.
        return when (keyCode) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('a' + (keyCode - KeyEvent.KEYCODE_A)).let { if (shift) it.uppercaseChar() else it }.toString()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (keyCode - KeyEvent.KEYCODE_0)).toString()
            else -> null
        }?.let { TypedEdit.Insert(it) }
    }

    /** What a field takes from the clipboard: one line, no surrounding spaces; null when there is nothing. */
    fun clean(pasted: String?): String? =
        pasted?.replace(Regex("[\\r\\n\\t]+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

    fun apply(value: String, edit: TypedEdit, clipboard: () -> String?, maxLength: Int = 2_048): String = when (edit) {
        is TypedEdit.Insert -> (value + edit.text).take(maxLength)
        TypedEdit.Backspace -> value.dropLast(1)
        TypedEdit.Paste -> clean(clipboard())?.let { (value + it).take(maxLength) } ?: value
    }

    fun of(e: androidx.compose.ui.input.key.KeyEvent): TypedEdit? {
        val n = e.nativeKeyEvent
        return edit(n.keyCode, n.unicodeChar, n.isCtrlPressed, n.isAltPressed, n.isShiftPressed)
    }

    /** Whether the clipboard holds text, without reading it (reading it makes Android say so on screen). */
    fun hasClipText(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return false
        cm.hasPrimaryClip() && cm.primaryClipDescription?.let { d -> d.hasMimeType("text/*") || d.hasMimeType("text/plain") } == true
    }.getOrDefault(false)

    /** The text on the TV's clipboard, or null. */
    fun clipboard(context: Context): String? = runCatching {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull()
}

/**
 * Typed text arrives faster than the screen redraws (a phone app sends a whole key in one burst), so each character
 * builds on the text sent with the last one, not on the last one drawn. A value drawn that is not one of ours still on
 * its way (the field cleared after a wrong key, say) is taken as the new text.
 */
class TypedBuffer {
    private var text: String? = null
    private val echoes = ArrayDeque<String>()

    fun seen(value: String) {
        if (value in echoes) { if (value == text) echoes.clear() } else { text = value; echoes.clear() }
    }

    fun type(edit: TypedEdit, clipboard: () -> String?, maxLength: Int = 2_048): String {
        val next = TypedInput.apply(text.orEmpty(), edit, clipboard, maxLength)
        text = next
        echoes.addLast(next)
        while (echoes.size > 256) echoes.removeFirst()
        return next
    }
}

/**
 * Lets a field (or its keyboard) take typed text and Paste while the cursor is anywhere inside it. Every key that
 * types is used on press and on release, so a key such as Space never also presses the button under the cursor.
 */
@Composable
fun Modifier.typedInput(value: String, onValueChange: (String) -> Unit, maxLength: Int = 2_048): Modifier {
    val context = LocalContext.current
    val buffer = remember { TypedBuffer() }
    SideEffect { buffer.seen(value) }
    val change = rememberUpdatedState(onValueChange)
    return onPreviewKeyEvent { e ->
        val edit = TypedInput.of(e) ?: return@onPreviewKeyEvent false
        if (e.type == KeyEventType.KeyDown) change.value(buffer.type(edit, { TypedInput.clipboard(context) }, maxLength))
        true
    }
}
