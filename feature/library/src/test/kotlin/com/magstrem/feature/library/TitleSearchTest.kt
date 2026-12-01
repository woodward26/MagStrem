package com.magstrem.feature.library

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.MediaKey
import com.magstrem.core.model.MediaType
import org.junit.Test

class TitleSearchTest {
    private fun t(title: String) = MediaItem(MediaKey(1, title), MediaType.MOVIE, title)
    private val all = listOf(t("Tears of Steel"), t("Amélie"), t("Steel Magnolias"), t("The Man of Steel"), t("Big Buck Bunny"), t("SUB: Steel Ball Run"))

    @Test fun `case, accents and punctuation are ignored`() {
        assertThat(TitleSearch.find("amelie", all).map { it.title }).containsExactly("Amélie")
        assertThat(TitleSearch.find("TEARS", all).map { it.title }).containsExactly("Tears of Steel")
        assertThat(TitleSearch.find("sub steel", all).map { it.title }).containsExactly("SUB: Steel Ball Run")
    }

    @Test fun `titles starting with the words come first, then word starts, then the rest`() {
        assertThat(TitleSearch.find("steel", all).map { it.title })
            .containsExactly("Steel Magnolias", "Tears of Steel", "The Man of Steel", "SUB: Steel Ball Run").inOrder()
    }

    @Test fun `every word must appear, and blank finds nothing`() {
        assertThat(TitleSearch.find("steel bunny", all)).isEmpty()
        assertThat(TitleSearch.find("   ", all)).isEmpty()
    }
}
