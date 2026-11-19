package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TypoMatchTest {
    private val titles = listOf("Avatar", "Avatar: The Way of Water", "Spider-Man: No Way Home", "The Amazing Spider-Man", "Alien", "Aliens", "Pokémon Detective Pikachu", "Sky Sports Main Event")

    @Test fun `the brief's examples - Avatr finds Avatar, Spidrman finds Spider-Man`() {
        assertThat(TypoMatch.rank("Avatr", titles) { it }.take(2)).containsExactly("Avatar", "Avatar: The Way of Water")
        assertThat(TypoMatch.rank("Spidrman", titles) { it }).containsExactly("Spider-Man: No Way Home", "The Amazing Spider-Man")
    }

    @Test fun `swapped letters, accents and punctuation`() {
        assertThat(TypoMatch.distance("Aleins", "Aliens")).isEqualTo(1) // a transposition is one edit
        assertThat(TypoMatch.distance("pokemon", "Pokémon Detective Pikachu")).isEqualTo(0)
        assertThat(TypoMatch.distance("sky sprots", "Sky Sports Main Event")).isEqualTo(1)
    }

    @Test fun `short queries must be exact and far ones are left out`() {
        assertThat(TypoMatch.distance("Alen", "Alien")).isEqualTo(1) // 4 letters: one edit allowed
        assertThat(TypoMatch.distance("Aln", "Alien")).isNull() // under 4 letters: none
        assertThat(TypoMatch.distance("Batman", "Avatar")).isNull()
        assertThat(TypoMatch.rank("Zzzzzz", titles) { it }).isEmpty()
    }
}
