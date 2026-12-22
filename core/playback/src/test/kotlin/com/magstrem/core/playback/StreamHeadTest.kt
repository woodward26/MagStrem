package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamHeadTest {
    private fun kind(text: String) = StreamHead.kindOf(text.toByteArray())

    @Test fun `an HLS playlist is known by its own tags, whatever its address`() {
        assertThat(kind("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")).isEqualTo(StreamHead.Kind.HLS)
        assertThat(kind("#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=1\r\nlow/index\r\n")).isEqualTo(StreamHead.Kind.HLS)
        assertThat(kind("\uFEFF\n #EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n")).isEqualTo(StreamHead.Kind.HLS)
    }

    @Test fun `a DASH manifest is known by its root element`() {
        assertThat(kind("<?xml version=\"1.0\"?>\n<!-- made by x -->\n<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\">")).isEqualTo(StreamHead.Kind.DASH)
    }

    @Test fun `a channel list, a web page and a raw stream are none of these`() {
        assertThat(kind("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",One\nhttp://h/1.ts\n")).isNull()
        assertThat(kind("<!doctype html><html><body>MPD #EXT-X-VERSION</body></html>")).isNull()
        assertThat(StreamHead.kindOf(byteArrayOf(0x47, 0x40, 0x11, 0x10))).isNull()
        assertThat(StreamHead.kindOf(ByteArray(0))).isNull()
    }
}
