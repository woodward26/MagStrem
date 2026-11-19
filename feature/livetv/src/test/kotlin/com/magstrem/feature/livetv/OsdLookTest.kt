package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.OsdBackdrop
import com.magstrem.core.model.OsdInfo
import com.magstrem.core.player.VideoInfo
import org.junit.Test

class OsdLookTest {
    private val uhd = VideoInfo(width = 3840, height = 2160, frameRate = 50f, codec = "hevc", bitrate = 18_500_000, hdr = "HDR10")

    @Test fun `quick info shows only what is switched on and known`() {
        val all = OsdInfo(audioCodec = true, resolution = true, bitrate = true, clock = true, catchupTag = true)
        assertThat(OsdLook.quickInfo(all, uhd, "E-AC3 5.1", null, catchup = true, clock = "8:15 PM"))
            .containsExactly("4K", "HDR10", "E-AC3 5.1", "18.5 Mb/s", "Catch-up", "8:15 PM").inOrder()
        // Each toggle on its own.
        val none = OsdInfo(false, false, false, false, false)
        assertThat(OsdLook.quickInfo(none, uhd, "AAC", 900, true, "8:15 PM")).isEmpty()
        assertThat(OsdLook.quickInfo(none.copy(clock = true), uhd, "AAC", 900, true, "8:15 PM")).containsExactly("8:15 PM")
        assertThat(OsdLook.quickInfo(none.copy(catchupTag = true), uhd, "AAC", 900, catchup = false, clock = null)).isEmpty()
        // Nothing reported, nothing guessed: no video yet, bandwidth estimate used when the format has no bitrate.
        assertThat(OsdLook.quickInfo(all, null, null, null, false, null)).isEmpty()
        assertThat(OsdLook.quickInfo(none.copy(bitrate = true), uhd.copy(bitrate = null), null, 850, false, null)).containsExactly("850 kb/s")
        assertThat(OsdLook.quickInfo(none.copy(resolution = true), uhd.copy(width = 1920, height = 1080, hdr = "dolby vision"), null, null, false, null))
            .containsExactly("FHD", "Dolby Vision").inOrder()
    }

    @Test fun `backdrop choices are shade strengths, strongest last`() {
        assertThat(OsdLook.shade(OsdBackdrop.NONE)).isLessThan(OsdLook.shade(OsdBackdrop.LIGHT))
        assertThat(OsdLook.shade(OsdBackdrop.LIGHT)).isLessThan(OsdLook.shade(OsdBackdrop.STRONG))
        assertThat(OsdLook.shade(OsdBackdrop.STRONG)).isAtMost(1f)
    }

    @Test fun `stream badges - picture class, HDR and frame rate, only what the decoder reported`() {
        fun v(w: Int, h: Int, fps: Float?, hdr: String?) = com.magstrem.core.player.VideoInfo(w, h, fps, "hevc", null, hdr)
        assertThat(OsdLook.streamBadges(v(3840, 2160, 59.94f, "HDR10"))).containsExactly("4K", "HDR10", "60 fps").inOrder()
        assertThat(OsdLook.streamBadges(v(1920, 1080, 50f, null))).containsExactly("FHD", "50 fps").inOrder()
        assertThat(OsdLook.streamBadges(v(1280, 720, null, null))).containsExactly("HD")
        assertThat(OsdLook.streamBadges(v(0, 0, null, null))).isEmpty()
        assertThat(OsdLook.streamBadges(null)).isEmpty()
    }
}
