package com.magstrem.core.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Locale

class AudioBadgesTest {
    private fun track(i: Int, lang: String?, selected: Boolean = false, supported: Boolean = true) =
        TrackOption(0, i, "Track $i", lang, selected, supported)

    @Test fun `the language being heard, then how many audio tracks there are`() {
        val tracks = listOf(track(0, "en", selected = true), track(1, "ar"), track(2, "fr"))
        assertThat(AudioBadges.of(tracks, Locale.ENGLISH)).containsExactly("English", "3 audio").inOrder()
        val arabic = listOf(track(0, "en"), track(1, "ar", selected = true))
        assertThat(AudioBadges.of(arabic, Locale.ENGLISH)).containsExactly("Arabic", "2 audio").inOrder()
    }

    @Test fun `one track gives its language only, and an unknown language gives no language badge`() {
        assertThat(AudioBadges.of(listOf(track(0, "de", selected = true)), Locale.ENGLISH)).containsExactly("German")
        assertThat(AudioBadges.of(listOf(track(0, null, selected = true)), Locale.ENGLISH)).isEmpty()
        assertThat(AudioBadges.of(listOf(track(0, "und", selected = true)), Locale.ENGLISH)).isEmpty()
        assertThat(AudioBadges.of(listOf(track(0, null, selected = true), track(1, "und")), Locale.ENGLISH)).containsExactly("2 audio")
        assertThat(AudioBadges.of(emptyList(), Locale.ENGLISH)).isEmpty()
    }

    @Test fun `tracks this TV cannot play are not counted or named`() {
        val tracks = listOf(track(0, "en", selected = true), track(1, "en", supported = false))
        assertThat(AudioBadges.of(tracks, Locale.ENGLISH)).containsExactly("English")
    }

    @Test fun `the language name follows the TV's language`() {
        assertThat(AudioBadges.languageName("en", Locale.FRENCH)).isEqualTo("Anglais")
        assertThat(AudioBadges.languageName("es", Locale.ENGLISH)).isEqualTo("Spanish")
    }
}
