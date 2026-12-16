package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProgrammeTypeTest {
    @Test fun `the guide's own categories decide, in several languages and the DVB content names`() {
        assertThat(ProgrammeTypes.of(listOf("Sports"))).isEqualTo(ProgrammeType.SPORT)
        assertThat(ProgrammeTypes.of(listOf("Deportes"))).isEqualTo(ProgrammeType.SPORT)
        assertThat(ProgrammeTypes.of(listOf("News / Current affairs"))).isEqualTo(ProgrammeType.NEWS)
        assertThat(ProgrammeTypes.of(listOf("Nachrichten"))).isEqualTo(ProgrammeType.NEWS)
        assertThat(ProgrammeTypes.of(listOf("Movie / Drama"))).isEqualTo(ProgrammeType.FILM)
        assertThat(ProgrammeTypes.of(listOf("Spielfilm"))).isEqualTo(ProgrammeType.FILM)
        assertThat(ProgrammeTypes.of(listOf("Children's / Youth programmes"))).isEqualTo(ProgrammeType.KIDS)
        assertThat(ProgrammeTypes.of(listOf("Jeunesse"))).isEqualTo(ProgrammeType.KIDS)
        assertThat(ProgrammeTypes.of(listOf("Education / Science / Factual topics"))).isEqualTo(ProgrammeType.FACTUAL)
        assertThat(ProgrammeTypes.of(listOf("Documentaire"))).isEqualTo(ProgrammeType.FACTUAL)
        assertThat(ProgrammeTypes.of(listOf("Show / Game show"))).isEqualTo(ProgrammeType.SHOWS)
        assertThat(ProgrammeTypes.of(listOf("Comedy"))).isEqualTo(ProgrammeType.SHOWS)
    }

    @Test fun `mixed names go to the more specific kind, and the first category that fits wins`() {
        assertThat(ProgrammeTypes.ofName("Sports news")).isEqualTo(ProgrammeType.SPORT)
        assertThat(ProgrammeTypes.ofName("Children's film")).isEqualTo(ProgrammeType.KIDS)
        assertThat(ProgrammeTypes.of(listOf("Talk", "News"))).isEqualTo(ProgrammeType.SHOWS)
        assertThat(ProgrammeTypes.of(listOf("Premiere", "Movie"))).isEqualTo(ProgrammeType.FILM)
    }

    @Test fun `the channel's group is used only when the categories say nothing that fits`() {
        assertThat(ProgrammeTypes.of(emptyList(), "UK | Sports")).isEqualTo(ProgrammeType.SPORT)
        assertThat(ProgrammeTypes.of(listOf("Premiere"), "USA NEWS")).isEqualTo(ProgrammeType.NEWS)
        assertThat(ProgrammeTypes.of(listOf("Movie"), "Sports")).isEqualTo(ProgrammeType.FILM)
        assertThat(ProgrammeTypes.of(emptyList(), "MOVIES 4K")).isEqualTo(ProgrammeType.FILM)
    }

    @Test fun `nothing fitting means no colour, and parts of words do not count`() {
        assertThat(ProgrammeTypes.of(emptyList())).isNull()
        assertThat(ProgrammeTypes.of(emptyList(), "UK General")).isNull()
        assertThat(ProgrammeTypes.of(listOf("Premiere"), null)).isNull()
        assertThat(ProgrammeTypes.ofName("Showcase")).isNull()
        assertThat(ProgrammeTypes.ofName("Newsy Ltd")).isNull()
        assertThat(ProgrammeTypes.ofName("Kidsco")).isNull()
        assertThat(ProgrammeTypes.ofName("  ")).isNull()
    }
}
