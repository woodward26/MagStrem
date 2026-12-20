package com.magstrem.core.designsystem

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TypedInputTest {
    @Test fun `characters from a keyboard or a phone app type, remote keys do not`() {
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_A, 'a'.code)).isEqualTo(TypedEdit.Insert("a"))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_A, 'A'.code, shift = true)).isEqualTo(TypedEdit.Insert("A"))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_SEMICOLON, ':'.code, shift = true)).isEqualTo(TypedEdit.Insert(":"))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_SPACE, ' '.code)).isEqualTo(TypedEdit.Insert(" "))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_7, '7'.code)).isEqualTo(TypedEdit.Insert("7"))
        // A key map without characters: letters and digits by their key.
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_K, 0)).isEqualTo(TypedEdit.Insert("k"))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_K, 0, shift = true)).isEqualTo(TypedEdit.Insert("K"))
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_3, 0)).isEqualTo(TypedEdit.Insert("3"))
        // The remote's own keys, Enter and Tab never type.
        for (k in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            assertThat(TypedInput.edit(k, 0)).isNull()
        }
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_ENTER, '\n'.code)).isNull()
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_TAB, '\t'.code)).isNull()
        // A dead (accent) key reports a flagged value, not a character.
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_GRAVE, KeyCharacterMapCombining or '`'.code, alt = true)).isNull()
    }

    @Test fun `Paste, Ctrl+V and Shift+Insert paste, other shortcuts do nothing, Delete removes one`() {
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_PASTE, 0)).isEqualTo(TypedEdit.Paste)
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_V, 'v'.code, ctrl = true)).isEqualTo(TypedEdit.Paste)
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_INSERT, 0, shift = true)).isEqualTo(TypedEdit.Paste)
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_C, 'c'.code, ctrl = true)).isNull()
        assertThat(TypedInput.edit(KeyEvent.KEYCODE_DEL, 0)).isEqualTo(TypedEdit.Backspace)
        assertThat(TypedInput.apply("abc", TypedEdit.Backspace, { null })).isEqualTo("ab")
    }

    @Test fun `pasted text is one trimmed line, and an empty clipboard changes nothing`() {
        assertThat(TypedInput.clean("  0123abcd\n")).isEqualTo("0123abcd")
        assertThat(TypedInput.clean("line one\r\nline two")).isEqualTo("line one line two")
        assertThat(TypedInput.clean(" \n ")).isNull()
        assertThat(TypedInput.apply("key:", TypedEdit.Paste, { " 42 " })).isEqualTo("key:42")
        assertThat(TypedInput.apply("key", TypedEdit.Paste, { null })).isEqualTo("key")
        assertThat(TypedInput.apply("ab", TypedEdit.Paste, { "cdef" }, maxLength = 4)).isEqualTo("abcd")
    }

    @Test fun `a burst typed faster than the screen redraws keeps every character`() {
        val b = TypedBuffer()
        b.seen("")
        var sent = ""
        for (c in "3f9a0c") sent = b.type(TypedEdit.Insert(c.toString()), { null })
        // The field redraws with values from the middle of the burst: they are ours, still on their way.
        b.seen("3f")
        sent = b.type(TypedEdit.Insert("7"), { null })
        assertThat(sent).isEqualTo("3f9a0c7")
        b.seen("3f9a0c7")
        // The screen cleared the field (a wrong key): the next character starts from empty.
        b.seen("")
        assertThat(b.type(TypedEdit.Insert("x"), { null })).isEqualTo("x")
        // Typed on the on-screen keyboard meanwhile (not through the buffer): taken as the text.
        b.seen("xyz")
        assertThat(b.type(TypedEdit.Paste, { "123" })).isEqualTo("xyz123")
    }

    private companion object {
        const val KeyCharacterMapCombining = android.view.KeyCharacterMap.COMBINING_ACCENT
    }
}
