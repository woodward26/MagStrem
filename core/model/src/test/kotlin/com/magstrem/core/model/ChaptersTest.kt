package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChaptersTest {
    private val film = listOf(Chapter(0, "Scene 1"), Chapter(600_000, "The door"), Chapter(1_200_000, null))

    @Test fun `chapters are put in order, repeats and a lone one are dropped`() {
        assertThat(Chapters.of(listOf(Chapter(5_000, "B"), Chapter(0, "A"), Chapter(5_000, "B again"), Chapter(9_000, "  "))))
            .containsExactly(Chapter(0, "A"), Chapter(5_000, "B"), Chapter(9_000, null)).inOrder()
        assertThat(Chapters.of(listOf(Chapter(0, "The film")))).isEmpty()
        assertThat(Chapters.of(emptyList())).isEmpty()
    }

    @Test fun `the chapter playing, by name or by number`() {
        assertThat(Chapters.nameAt(film, 0)).isEqualTo("Scene 1")
        assertThat(Chapters.nameAt(film, 599_999)).isEqualTo("Scene 1")
        assertThat(Chapters.nameAt(film, 600_000)).isEqualTo("The door")
        assertThat(Chapters.nameAt(film, 9_999_999)).isEqualTo("Chapter 3")
        assertThat(Chapters.nameAt(emptyList(), 5)).isNull()
        // Before the first chapter begins there is none.
        assertThat(Chapters.nameAt(listOf(Chapter(1_000, "A"), Chapter(2_000, "B")), 500)).isNull()
    }

    @Test fun `the bar is cut where chapters begin`() {
        assertThat(Chapters.cuts(film, 2_400_000)).containsExactly(0.25f, 0.5f).inOrder()
        // Unknown length, starts past the end, and more chapters than the bar can show apart: a plain bar.
        assertThat(Chapters.cuts(film, 0)).isEmpty()
        assertThat(Chapters.cuts(film, 900_000)).containsExactly(600_000f / 900_000f)
        assertThat(Chapters.cuts(List(200) { Chapter(it * 1_000L, null) }, 200_000)).isEmpty()
    }
}
