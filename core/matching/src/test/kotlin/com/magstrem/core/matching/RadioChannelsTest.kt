package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RadioChannelsTest {
    @Test fun `radio by its name or its group`() {
        for (n in listOf("Radio 5 Live", "UK: City Radio", "Harbour FM", "96.5 FM", "Coast DAB")) assertThat(RadioChannels.isRadio(n, null)).isTrue()
        assertThat(RadioChannels.isRadio("Sports Talk", "UK | Radio")).isTrue()
        assertThat(RadioChannels.isRadio("Sports Talk", "RADIOS")).isTrue()
    }

    @Test fun `television that has radio in its name is not radio`() {
        for (n in listOf("Radio Canada", "CA: ICI Radio-Canada Télé", "Radio Italia TV", "Radio One HD", "Radio Javan 1080p")) assertThat(RadioChannels.isRadio(n, null)).isFalse()
        for (n in listOf("Sports Network 1", "FMX", "Broadcast FMTV")) assertThat(RadioChannels.isRadio(n, "Sports")).isFalse()
        assertThat(RadioChannels.isRadio("Sports Network 1", "TV and radio")).isFalse()
    }

    @Test fun `a channel that has shown a picture here is not radio, whatever it is called`() {
        assertThat(RadioChannels.isRadio("Harbour FM", "Radio", played = "1080p25")).isFalse()
        assertThat(RadioChannels.isRadio("Harbour FM", "Radio", played = null)).isTrue()
    }
}
