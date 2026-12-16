package com.magstrem.data.metadata

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TitleCleanerTest {
    @Test fun `iptv vod names`() {
        assertThat(TitleCleaner.clean("EN - The Matrix (1999) 4K")).isEqualTo(CleanTitle("The Matrix", 1999))
        assertThat(TitleCleaner.clean("|FR| Le Dîner de Cons [1998]")).isEqualTo(CleanTitle("Le Dîner de Cons", 1998))
        assertThat(TitleCleaner.clean("FR: Le Dîner de Cons")).isEqualTo(CleanTitle("Le Dîner de Cons", null))
        // A short first word with a colon is part of the title, not a language tag.
        assertThat(TitleCleaner.clean("Thor: Ragnarok (2017)")).isEqualTo(CleanTitle("Thor: Ragnarok", 2017))
        assertThat(TitleCleaner.clean("EN - Dune: Part Two 4K")).isEqualTo(CleanTitle("Dune: Part Two", null))
    }

    @Test fun `scene file names`() {
        assertThat(TitleCleaner.clean("The.Matrix.1999.1080p.BluRay.x264-GRP.mkv")).isEqualTo(CleanTitle("The Matrix", 1999))
        assertThat(TitleCleaner.clean("Blade_Runner_2049_2017_2160p_HDR.mkv")).isEqualTo(CleanTitle("Blade Runner 2049", 2017))
    }

    @Test fun `episodes and numeric titles`() {
        assertThat(TitleCleaner.clean("Breaking Bad S01E02 720p")).isEqualTo(CleanTitle("Breaking Bad", null, 1, 2))
        assertThat(TitleCleaner.clean("Dark 2x05")).isEqualTo(CleanTitle("Dark", null, 2, 5))
        assertThat(TitleCleaner.clean("1917")).isEqualTo(CleanTitle("1917", null))
        assertThat(TitleCleaner.clean("2001: A Space Odyssey (1968)")).isEqualTo(CleanTitle("2001: A Space Odyssey", 1968))
    }
}
