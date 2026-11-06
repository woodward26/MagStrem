package com.magstrem.core.matching

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.StreamQuality
import org.junit.Test

class StreamVariantsTest {
    @Test fun `variants of one channel share a key`() {
        val names = listOf("Sports Network HD", "Sports Network FHD", "Sports Network 4K", "Sports Network HEVC", "Sports Network (Backup)")
        assertThat(names.map(StreamVariants::variantKey).toSet()).hasSize(1)
    }

    @Test fun `country and timeshift split groups`() {
        assertThat(StreamVariants.variantKey("UK: Sports Network")).isNotEqualTo(StreamVariants.variantKey("US: Sports Network"))
        assertThat(StreamVariants.variantKey("Sports Network +1")).isNotEqualTo(StreamVariants.variantKey("Sports Network"))
    }

    @Test fun `traits and preferred ordering`() {
        val fhd = StreamVariants.traits("Sports Network FHD 50fps")
        val uhdBackup = StreamVariants.traits("Sports Network 4K Backup")
        val hd = StreamVariants.traits("Sports Network HD")
        assertThat(fhd.quality).isEqualTo(StreamQuality.FHD)
        assertThat(fhd.frameRate).isEqualTo(50)
        assertThat(uhdBackup.isBackup).isTrue()
        assertThat(listOf(uhdBackup, hd, fhd).sortedWith(StreamVariants.preferredOrder)).containsExactly(fhd, hd, uhdBackup).inOrder()
    }
}
