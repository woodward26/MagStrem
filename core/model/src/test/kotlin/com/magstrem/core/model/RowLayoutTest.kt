package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RowLayoutTest {
    @Test fun `merged rows survive a round trip and reject what is broken`() {
        val rows = listOf(
            CustomRow("custom:1", VodContentType.MOVIE, "Weekend films", listOf("catalog:3:top", "catalog:4:new,with,commas")),
            CustomRow("custom:2", VodContentType.SERIES, "Shows", listOf("catalog:5:a")),
        )
        assertThat(CustomRow.decode(CustomRow.encode(rows))).isEqualTo(rows)
        assertThat(CustomRow.decode(null)).isEmpty()
        assertThat(CustomRow.decode("garbage\nnot:custom\u001FMOVIE\u001Fx\u001Fy")).isEmpty()
        // A typed name cannot break the stored lines.
        assertThat(CustomRow.clean("  Two\nlines\u001F and a very long name that keeps going on and on  ")).isEqualTo("Twolines and a very long name that keeps")
        assertThat(CustomRow.nextId(rows)).isEqualTo("custom:3")
        assertThat(CustomRow.nextId(emptyList())).isEqualTo("custom:1")
    }

    @Test fun `arrange puts named rows first in that order and keeps the rest in their own order`() {
        val rows = listOf("a", "b", "c", "d")
        assertThat(RowLayout.arrange(rows, emptyList()) { it }).isEqualTo(rows)
        assertThat(RowLayout.arrange(rows, listOf("c", "gone", "a")) { it }).containsExactly("c", "a", "b", "d").inOrder()
    }

    @Test fun `move clamps at both ends and ignores unknown rows`() {
        val ids = listOf("a", "b", "c")
        assertThat(RowLayout.move(ids, "b", -1)).containsExactly("b", "a", "c").inOrder()
        assertThat(RowLayout.move(ids, "a", -1)).isEqualTo(ids)
        assertThat(RowLayout.move(ids, "c", 5)).isEqualTo(ids)
        assertThat(RowLayout.move(ids, "a", 2)).containsExactly("b", "c", "a").inOrder()
        assertThat(RowLayout.move(ids, "x", 1)).isEqualTo(ids)
    }

    @Test fun `interleave takes one from each in turn and drops repeats`() {
        val out = RowLayout.interleave(listOf(listOf(1, 2, 3, 4), listOf(10, 2), listOf(20))) { it }
        assertThat(out).containsExactly(1, 10, 20, 2, 3, 4).inOrder()
    }
}
