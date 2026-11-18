package com.magstrem.core.nativecore

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * The JNI boundary with the library built for this machine: records come back as written, the input is pulled in
 * chunks, a Java IOException from the stream reaches the caller unchanged, malformed XML is an exception, and a closed
 * handle is refused.
 */
class NativeBridgeTest {
    @Test fun `the library loads and agrees on the ABI version`() {
        assertThat(NativeBridge.unavailableReason).isNull()
        assertThat(NativeBridge.available).isTrue()
        assertThat(NativeBridge.abiVersion()).isEqualTo(NativeBridge.ABI_VERSION)
    }

    @Test fun `M3U records cross the boundary intact, across many small reads`() {
        val text = "#EXTM3U url-tvg=\"http://g/x.xml\"\n" + (1..2_000).joinToString("") { "#EXTINF:-1 tvg-id=\"c$it\" group-title=\"Grüße, $it\",Kanal $it ✓\nhttp://s/$it.ts\n" }
        // A stream that hands out at most 7 bytes per read: chunk boundaries fall everywhere, in UTF-8 sequences too.
        val trickle = object : InputStream() {
            val src = ByteArrayInputStream(text.toByteArray())
            override fun read() = src.read()
            override fun read(b: ByteArray, off: Int, len: Int) = src.read(b, off, minOf(len, 7))
        }
        var header: Map<String, String>? = null
        val titles = ArrayList<String>()
        val groups = ArrayList<String?>()
        var batches = 0
        NativeBridge.stream(trickle, NativeBridge::m3uOpen, maxRecords = 100) { w ->
            batches++
            while (w.hasMore) {
                when (w.u8()) {
                    1 -> header = w.map()
                    2 -> {
                        w.str() // url
                        titles += w.strOrNull()!!
                        w.bool(); w.i64()
                        groups += w.map()["group-title"]
                        w.strOrNull()
                        repeat(w.i32()) { w.u8(); w.str() }
                    }
                    else -> error("unexpected record")
                }
            }
        }
        assertThat(header).containsExactly("url-tvg", "http://g/x.xml")
        assertThat(titles).hasSize(2_000)
        assertThat(titles.last()).isEqualTo("Kanal 2000 ✓")
        assertThat(groups[41]).isEqualTo("Grüße, 42")
        assertThat(batches).isAtLeast(20) // batches of about 100 records
    }

    @Test fun `an IOException from the stream reaches the caller unchanged`() {
        val failing = object : InputStream() {
            var sent = false
            override fun read() = throw IOException("connection reset")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!sent) { sent = true; val s = "#EXTINF:-1,A\nhttp://a\n".toByteArray(); s.copyInto(b, off); return s.size }
                throw IOException("connection reset")
            }
        }
        val e = assertThrows(IOException::class.java) { NativeBridge.stream(failing, NativeBridge::m3uOpen) { w -> while (w.hasMore) w.u8().let { error("unread record") } } }
        assertThat(e.message).isEqualTo("connection reset")
        assertThat(NativeBridge.available).isTrue() // a network failure does not switch native off
    }

    @Test fun `a guide cut off inside an element is refused with an exception`() {
        val xml = "<tv><programme start=\"20261106210000\" stop=\"20261106220000\" channel=\"c\"><title>A</ti".byteInputStream()
        val e = assertThrows(IllegalStateException::class.java) {
            NativeBridge.stream(xml, { s, b -> NativeBridge.xmltvOpen(s, b, false, 0, 0, 0, null) }) { }
        }
        assertThat(e.message).contains("Malformed guide XML")
    }

    @Test fun `XMLTV records and the report`() {
        val xml = """<tv><channel id="a"><display-name>A</display-name></channel>
            <programme start="20261106210000 +0100" stop="20261106220000 +0100" channel="a"><title lang="de">Nachrichten</title><title lang="en">News</title></programme></tv>""".byteInputStream()
        val got = ArrayList<String>()
        NativeBridge.stream(xml, { s, b -> NativeBridge.xmltvOpen(s, b, false, 0, 0, 0, "en") }) { w ->
            while (w.hasMore) {
                when (w.u8()) {
                    10 -> got += "channel ${w.str()} ${w.strings()} ${w.strOrNull()}"
                    11 -> {
                        val line = "programme ${w.str()} ${w.i64()} ${w.i64()} ${w.str()}"
                        w.strOrNull(); w.strOrNull(); w.strings(); w.strOrNull(); w.strOrNull(); w.bool(); w.bool()
                        got += line
                    }
                    12 -> got += "report ${w.i32()} ${w.i32()} ${w.i32()} ${w.i32()}"
                }
            }
        }
        // 21:00 at +01:00 is 20:00 UTC.
        assertThat(got).containsExactly("channel a [A] null", "programme a 1793995200000 1793998800000 News", "report 1 1 0 0").inOrder()
    }

    @Test fun `a closed or never-opened handle is refused, not dereferenced`() {
        assertThat(NativeBridge.available).isTrue() // loads the library (callers always ask first)
        assertThrows(IllegalStateException::class.java) { NativeBridge.next(0, 10) }
    }
}
