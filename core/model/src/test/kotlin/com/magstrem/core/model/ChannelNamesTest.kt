package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChannelNamesTest {
    private fun tags(n: String) = ChannelNames.clean(n, removeTags = true)

    @Test fun `country and provider tags in front are removed`() {
        assertThat(tags("UK | Sky Movies Action")).isEqualTo("Sky Movies Action")
        assertThat(tags("US: ESPN")).isEqualTo("ESPN")
        assertThat(tags("[FR] TF1")).isEqualTo("TF1")
        assertThat(tags("(DE) Das Erste")).isEqualTo("Das Erste")
        assertThat(tags("USA | West Coast Feed")).isEqualTo("West Coast Feed")
        assertThat(tags("UK-1 | BBC One")).isEqualTo("BBC One")
    }

    @Test fun `names that only look like tags keep their first word`() {
        assertThat(tags("BBC: One")).isEqualTo("BBC: One")
        assertThat(tags("CNN: Live")).isEqualTo("CNN: Live")
        assertThat(tags("ESPN")).isEqualTo("ESPN")
        assertThat(tags("HBO Max")).isEqualTo("HBO Max")
        assertThat(tags("TV5Monde")).isEqualTo("TV5Monde")
    }

    @Test fun `tags stay when the option is off`() {
        assertThat(ChannelNames.clean("UK | Sky Movies", removeTags = false)).isEqualTo("UK | Sky Movies")
    }

    @Test fun `the viewer's own prefixes and suffixes, longest first, any case`() {
        val p = listOf("NCAAF", "NCAAF:")
        assertThat(ChannelNames.clean("NCAAF: Alabama v Auburn", false, prefixes = p)).isEqualTo("Alabama v Auburn")
        assertThat(ChannelNames.clean("ncaaf Alabama", false, prefixes = p)).isEqualTo("Alabama")
        assertThat(ChannelNames.clean("Sky Sports Main Event HD", false, suffixes = listOf("HD", "FHD"))).isEqualTo("Sky Sports Main Event")
        assertThat(ChannelNames.clean("UK | Sky Sports FHD", true, suffixes = listOf("HD", "FHD"))).isEqualTo("Sky Sports")
    }

    @Test fun `a name is never cleaned away`() {
        assertThat(ChannelNames.clean("HD", false, suffixes = listOf("HD"))).isEqualTo("HD")
        assertThat(tags("UK |")).isEqualTo("UK |")
    }

    @Test fun `typed lists split on commas and new lines`() {
        assertThat(ChannelNames.parseList("UK |, US:\n [FR] ,, UK |")).containsExactly("UK |", "US:", "[FR]").inOrder()
    }

    @Test fun `the guide look keeps the name options through a save, tricky characters included`() {
        val look = GuideLook(removeNameTags = true, namePrefixes = listOf("UK |", "US:", "a;b=c"), nameSuffixes = listOf(" HD"), okPreviewFirst = false)
        val back = GuideLook.decode(look.encode())
        assertThat(back.removeNameTags).isTrue()
        assertThat(back.namePrefixes).containsExactly("UK |", "US:", "a;b=c").inOrder()
        assertThat(back.nameSuffixes).containsExactly("HD")
        assertThat(back.okPreviewFirst).isFalse()
        assertThat(back.displayName("UK | Sky News HD")).isEqualTo("Sky News")
        // An older saved look (no new fields) reads with the defaults.
        val old = GuideLook.decode("num=1;logo=1;name=1")
        assertThat(old.okPreviewFirst).isTrue()
        assertThat(old.removeNameTags).isFalse()
        assertThat(old.displayName("UK | Sky News")).isEqualTo("UK | Sky News")
    }

    private fun normal(n: String) = ChannelNames.normalCase(n)

    @Test fun `a name in capitals is shown in normal case, with its short names and quality kept`() {
        assertThat(normal("UK: SKY SPORTS MAIN EVENT FHD")).isEqualTo("UK: Sky Sports Main Event FHD")
        assertThat(normal("BBC ONE HD")).isEqualTo("BBC One HD")
        assertThat(normal("USA | NBC SPORTS PHILADELPHIA 1080P")).isEqualTo("USA | NBC Sports Philadelphia 1080P")
        assertThat(normal("NATIONAL GEOGRAPHIC WILD")).isEqualTo("National Geographic Wild")
        assertThat(normal("DISCOVERY+ 4K HEVC")).isEqualTo("Discovery+ 4K HEVC")
        assertThat(normal("SKY SPORTS F1")).isEqualTo("Sky Sports F1")
        assertThat(normal("KID'S CLUB")).isEqualTo("Kid's Club")
        assertThat(normal("CRIME & INVESTIGATION")).isEqualTo("Crime & Investigation")
        assertThat(normal("[DE] DAS ERSTE")).isEqualTo("[DE] Das Erste")
        assertThat(normal("VOICE OF AMERICA")).isEqualTo("Voice of America")
        assertThat(normal("TÉLÉ MATIN")).isEqualTo("Télé Matin")
        assertThat(normal("A&E")).isEqualTo("A&E")
        assertThat(normal("TNT SPORTS 1")).isEqualTo("TNT Sports 1")
    }

    @Test fun `a name that already has small letters stays as it is`() {
        for (n in listOf("Sky Sports 1", "BBC One HD", "beIN SPORTS 1", "TF1", "ESPN", "MTV", "HGTV", "NBCSN", "CNN HD", "RTÉ One", "")) assertThat(normal(n)).isEqualTo(n)
        // A unit's small letter is not a name in normal case.
        assertThat(normal("SPORTS NETWORK 1080p 50fps")).isEqualTo("Sports Network 1080p 50fps")
        assertThat(normal("РОССИЯ 1")).isEqualTo("Россия 1")
        assertThat(normal("الجزيرة")).isEqualTo("الجزيرة")
    }
}
