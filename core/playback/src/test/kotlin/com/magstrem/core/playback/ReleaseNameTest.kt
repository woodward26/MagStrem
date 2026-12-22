package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReleaseNameTest {
    @Test fun `the release comes from what names the file, never from the rest of its address`() {
        assertThat(ReleaseName.of(null, "https://host.example/dl/key/Show.S01E01.2160p.WEB-DL.DDP5.1.HEVC.mkv?token=remux")).isEqualTo("WEB-DL")
        assertThat(ReleaseName.of(null, "https://host.example/remux/user/pass/501.mkv")).isNull()
        assertThat(ReleaseName.of(null, "smb://nas/films/The_Film_1999_BluRay_1080p.mkv")).isEqualTo("BluRay")
        assertThat(ReleaseName.of(null, "https://host.example/a/The%20Film%20WEBRip.mkv")).isEqualTo("WEBRip")
        assertThat(ReleaseName.of("4K HDR REMUX\nThe.Film.mkv", "https://host.example/501")).isEqualTo("REMUX")
        // A stray percent sign is not a reason to fail.
        assertThat(ReleaseName.of(null, "https://host.example/100%_HDTV.ts")).isEqualTo("HDTV")
    }
}
