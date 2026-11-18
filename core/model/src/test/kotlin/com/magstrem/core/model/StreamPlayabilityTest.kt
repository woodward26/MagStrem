package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamPlayabilityTest {
    @Test fun `classification and sizes`() {
        assertThat(StreamPlayability.of("https://cdn/x.mp4", null, null, null)).isEqualTo(StreamPlayability.DIRECT)
        assertThat(StreamPlayability.of(null, "abc", null, null)).isEqualTo(StreamPlayability.DEBRID_REQUIRED)
        assertThat(StreamPlayability.of("magnet:?xt=urn", "abc", null, null)).isEqualTo(StreamPlayability.DEBRID_REQUIRED) // a magnet "url" is still a torrent
        assertThat(StreamPlayability.of(null, null, "https://page", null)).isEqualTo(StreamPlayability.EXTERNAL_ONLY)
        assertThat(StreamPlayability.of(null, null, null, "yt123")).isEqualTo(StreamPlayability.UNPLAYABLE)
        assertThat(StreamPlayability.of("rtmp://x", null, null, null)).isEqualTo(StreamPlayability.UNPLAYABLE)
        assertThat(StreamPlayability.sizeBytes("Movie.mkv\n3.2 GB")).isEqualTo((3.2 * 1024 * 1024 * 1024).toLong())
        assertThat(StreamPlayability.sizeBytes("700 MB")).isEqualTo(700L * 1024 * 1024)
        assertThat(StreamPlayability.sizeBytes("no size")).isNull()
        assertThat(StreamPlayability.UNPLAYABLE.chip).isNull()
    }
}
