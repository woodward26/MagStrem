package com.magstrem.core.data.media

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.PlaybackRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StreamCheckerTest {
    private lateinit var server: MockWebServer
    private val ranges = mutableListOf<String?>()
    private val checker = StreamChecker(OkHttpClient(), Dispatchers.IO)

    private fun mp4(size: Int) = ByteArray(size).also { b -> "\u0000\u0000\u0000\u0018ftypisom".toByteArray(Charsets.ISO_8859_1).copyInto(b) }

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                ranges += request.headers["Range"]
                return when (request.url.encodedPath) {
                    "/token-SECRET/film.mp4" -> MockResponse.Builder().code(206).body(Buffer().write(mp4(300_000)))
                        .addHeader("Content-Range", "bytes 0-299999/2000000000").addHeader("Content-Type", "video/mp4").build()
                    "/no-range.mkv" -> MockResponse.Builder().code(200).body(Buffer().write(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(5000))).build()
                    "/expired" -> MockResponse.Builder().code(403).build()
                    "/page" -> MockResponse.Builder().code(200).body(Buffer().writeUtf8("<!DOCTYPE html><html>Link expired</html>")).build()
                    "/live.m3u8" -> MockResponse.Builder().code(200).body(Buffer().writeUtf8("#EXTM3U\n#EXT-X-VERSION:3\n")).build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun req(path: String) = PlaybackRequest(-1, server.url(path).toString(), emptyMap(), null, isLive = false)

    @Test fun `a working file is reachable, its kind read from its bytes, and the address appears nowhere`() = runBlocking {
        val r = checker.check(req("/token-SECRET/film.mp4"), runtimeMs = 7_200_000, sizeBytes = null)
        assertThat(r.ok).isTrue()
        assertThat(r.details).contains("File: MP4")
        // Only the start of the file is asked for.
        assertThat(ranges.last()).isEqualTo("bytes=0-${StreamChecker.MAX_BYTES - 1}")
        // 2 GB over two hours needs about 2.2 Mbit/s; the size came from the server's Content-Range.
        assertThat(r.details.any { it.startsWith("The file needs about 2.2 Mbit/s") }).isTrue()
        val all = r.summary + r.details.joinToString()
        assertThat(all).doesNotContain("SECRET")
        assertThat(all).doesNotContain(server.hostName)
    }

    @Test fun `refused, missing, web pages and no-seek servers are told apart`() = runBlocking {
        assertThat(checker.check(req("/expired"), null, null).let { it.ok to it.summary }).isEqualTo(false to StreamChecker.refusal(403))
        assertThat(checker.check(req("/gone"), null, null).summary).contains("gone")
        assertThat(checker.check(req("/page"), null, null).let { it.ok to it.summary.startsWith("The link opens a web page") }).isEqualTo(false to true)
        val mkv = checker.check(req("/no-range.mkv"), null, null)
        assertThat(mkv.ok).isTrue()
        assertThat(mkv.details).contains("File: Matroska (MKV / WebM)")
        assertThat(mkv.details.any { it.startsWith("The server does not allow jumping ahead") }).isTrue()
        val hls = checker.check(req("/live.m3u8"), null, null)
        assertThat(hls.details).contains("File: HLS playlist")
        assertThat(hls.details.none { it.startsWith("The server does not allow") }).isTrue()
    }

    @Test fun `unreachable hosts and shares say so without the address`() = runBlocking {
        val dead = checker.check(PlaybackRequest(-1, "http://user:pw@does-not-exist.invalid/x.mp4", emptyMap(), null, isLive = false), null, null)
        assertThat(dead.ok).isFalse()
        assertThat(dead.summary).doesNotContain("does-not-exist")
        assertThat(dead.summary).doesNotContain("pw")
        assertThat(checker.check(PlaybackRequest(-1, "smb://nas/share/film.mkv", emptyMap(), null, isLive = false), null, null).ok).isNull()
    }

    @Test fun `slow downloads against the file's bitrate are flagged`() {
        // 300 KB in 2 s is 1.2 Mbit/s; a 4 GB, 100-minute film needs about 5.3 Mbit/s.
        val slow = StreamChecker.verdict(400, "MP4", 300_000, 2.0, 4_000_000_000, 6_000_000, partial = true)
        assertThat(slow.summary).contains("slower than the film needs")
        val fine = StreamChecker.verdict(400, "MP4", 1_048_576, 0.5, 4_000_000_000, 6_000_000, partial = true)
        assertThat(fine.summary).isEqualTo("Reachable and sending video")
        assertThat(StreamChecker.verdict(6_200, "MP4", 1_048_576, 0.5, null, null, partial = true).summary).contains("slow to start (6 s)")
    }
}
