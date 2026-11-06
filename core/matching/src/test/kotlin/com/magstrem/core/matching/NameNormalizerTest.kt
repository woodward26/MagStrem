package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NameNormalizerTest {
    @Test fun `strips quality noise and extracts country prefix`() {
        val n = NameNormalizer.normalize("UK: BBC One FHD")
        assertThat(n.country).isEqualTo("uk")
        assertThat(n.compact).isEqualTo("bbc1")
    }

    @Test fun `handles pipe prefix, superscript HD and diacritics`() {
        val n = NameNormalizer.normalize("|FR| Télé Matin ᴴᴰ")
        assertThat(n.country).isEqualTo("fr")
        assertThat(n.compact).isEqualTo("telematin")
    }

    @Test fun `timeshift is captured not dropped`() {
        val n = NameNormalizer.normalize("Channel 4 +1 HD")
        assertThat(n.timeshiftHours).isEqualTo(1)
        assertThat(n.compact).isEqualTo("4")
    }

    @Test fun `non-country prefix is kept as part of name`() {
        val n = NameNormalizer.normalize("BBC: Parliament")
        assertThat(n.country).isNull()
        assertThat(n.compact).isEqualTo("bbcparliament")
    }

    @Test fun `xmltv ids are split into words with country`() {
        val n = NameNormalizer.normalizeXmltvId("BBCOne.uk")
        assertThat(n.country).isEqualTo("uk")
        assertThat(n.compact).isEqualTo("bbc1")
        assertThat(NameNormalizer.normalizeXmltvId("Sky.Sports.Main.Event.uk").compact).isEqualTo("skysportsmainevent")
    }
}
