package com.magstrem.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DpadKeyboardModelTest {
    private fun labels(rows: List<List<DpadKey>>) = rows.map { r -> r.joinToString(" ") { it.label } }

    @Test fun `text layout - digits, three letter rows, then the control row`() {
        val rows = DpadKeyboardModel.rows(KeyboardLayout.TEXT, shifted = false, symbols = false)
        assertThat(rows).hasSize(5)
        assertThat(labels(rows)[0]).isEqualTo("1 2 3 4 5 6 7 8 9 0")
        assertThat(rows[1].first()).isEqualTo(DpadKey.Char('q'))
        assertThat(rows.last()).containsAtLeast(DpadKey.Symbols, DpadKey.Space, DpadKey.Backspace, DpadKey.Clear, DpadKey.SystemKeyboard, DpadKey.Done).inOrder()
        assertThat(rows.last()).doesNotContain(DpadKey.Reveal)
        assertThat(rows.flatten()).contains(DpadKey.Char('@'))
    }

    @Test fun `shift capitalises letters only, symbols swap the letters out`() {
        val shifted = DpadKeyboardModel.rows(KeyboardLayout.TEXT, shifted = true, symbols = false)
        assertThat(shifted[1].first()).isEqualTo(DpadKey.Char('Q'))
        assertThat(shifted[0].first()).isEqualTo(DpadKey.Char('1'))
        val sym = DpadKeyboardModel.rows(KeyboardLayout.TEXT, shifted = false, symbols = true)
        assertThat(sym.flatten().filterIsInstance<DpadKey.Char>().none { it.c in 'a'..'z' }).isTrue()
        assertThat(sym.flatten()).containsAtLeast(DpadKey.Char('#'), DpadKey.Char('\\'), DpadKey.Char('~'), DpadKey.Letters)
    }

    @Test fun `url layout leads with address pieces, password adds show and hide`() {
        val url = DpadKeyboardModel.rows(KeyboardLayout.URL, shifted = false, symbols = false)
        assertThat(url.first()).containsAtLeast(DpadKey.Insert("http://"), DpadKey.Insert("https://"), DpadKey.Insert(".com"), DpadKey.Insert("/"))
        assertThat(DpadKeyboardModel.rows(KeyboardLayout.PASSWORD, false, false).last()).contains(DpadKey.Reveal)
        assertThat(DpadKeyboardModel.rows(KeyboardLayout.PASSWORD, false, false, canReveal = false).last()).doesNotContain(DpadKey.Reveal)
    }

    @Test fun `keys edit the text - type, insert, space, delete, clear, limit`() {
        var v = ""
        for (k in listOf(DpadKey.Insert("https://"), DpadKey.Char('a'), DpadKey.Insert(".com"), DpadKey.Space, DpadKey.Backspace)) v = DpadKeyboardModel.apply(v, k)
        assertThat(v).isEqualTo("https://a.com")
        assertThat(DpadKeyboardModel.apply(v, DpadKey.Clear)).isEmpty()
        assertThat(DpadKeyboardModel.apply("", DpadKey.Backspace)).isEmpty()
        assertThat(DpadKeyboardModel.apply("abc", DpadKey.Shift)).isEqualTo("abc")
        assertThat(DpadKeyboardModel.apply("abcd", DpadKey.Char('e'), maxLength = 4)).isEqualTo("abcd")
    }

    @Test fun `Paste is on the bottom row only while the clipboard holds text`() {
        assertThat(DpadKeyboardModel.rows(KeyboardLayout.PASSWORD, shifted = false, symbols = false).last()).doesNotContain(DpadKey.Paste)
        val bottom = DpadKeyboardModel.rows(KeyboardLayout.PASSWORD, shifted = false, symbols = false, canPaste = true).last()
        assertThat(bottom).contains(DpadKey.Paste)
        assertThat(bottom.indexOf(DpadKey.Paste)).isLessThan(bottom.indexOf(DpadKey.SystemKeyboard))
        // The key itself changes nothing: the field reads the clipboard when it is pressed.
        assertThat(DpadKeyboardModel.apply("ab", DpadKey.Paste)).isEqualTo("ab")
    }
}
