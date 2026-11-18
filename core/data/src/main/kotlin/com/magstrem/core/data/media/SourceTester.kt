package com.magstrem.core.data.media

import android.os.SystemClock
import com.magstrem.core.common.Dispatcher
import com.magstrem.core.common.MagDispatcher
import com.magstrem.core.data.di.DEFAULT_USER_AGENT
import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.PlaybackRequest
import com.magstrem.core.model.StreamPlayability
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What testing one source found, in words for the viewer. [ok]: null when the source cannot be tested from here
 * (a network share, a stream that needs debrid or a browser). Never carries the stream's address.
 */
data class StreamCheck(val ok: Boolean?, val summary: String, val details: List<String> = emptyList())

/**
 * "Test stream" on a title page: asks the source for the start of the file (at most 1 MiB, at most ~4 s of reading)
 * and reports whether it answered, how fast the first byte came, what kind of file it is, and whether the download
 * speed keeps up with the file's bitrate when its size and running time are known. Nothing is decoded, so it cannot
 * promise the picture plays; it does catch dead links, refused requests, wrong files and slow servers before the
 * player is opened. Results and errors never contain the address (it can carry account details).
 */
@Singleton
class SourceTester @Inject constructor(
    private val checker: StreamChecker,
    private val library: LibraryRepository,
    private val resolver: SourceResolver,
) {
    /** Tests [src], one of [owner]'s sources (the movie or episode the title page shows). */
    suspend fun test(src: VodSource, owner: MediaItem): StreamCheck {
        if (src.playability != StreamPlayability.DIRECT) {
            return StreamCheck(null, when (src.playability) {
                StreamPlayability.DEBRID_REQUIRED -> "Needs a debrid service: nothing this TV can test on its own"
                StreamPlayability.EXTERNAL_ONLY -> "Opens in a browser or another app: not testable here"
                else -> "This stream cannot be played"
            })
        }
        val request = runCatching {
            when (src.kind) {
                SourceKind.LIBRARY -> library.playback(src.item ?: owner, fromStart = true)
                SourceKind.ADDON -> resolver.request(src.id, owner, fromStart = true)
            }
        }.getOrElse { e ->
            // The source's own words (addresses and keys redacted), e.g. "No playable file for this item".
            val why = com.magstrem.core.common.Redaction.text(e.message.orEmpty()).take(160).ifBlank { "it gave no reason" }
            return StreamCheck(false, "The source did not give a stream: $why")
        }
            ?: return StreamCheck(false, "The add-on's stream is no longer known; open the title again")
        val runtime = (src.item ?: owner).runtimeMs ?: owner.runtimeMs
        return checker.check(request, runtime, src.tags.sizeBytes ?: src.sizeBytes)
    }
}

/** The HTTP part of [SourceTester]: the start of the file, timed and looked at. */
@Singleton
class StreamChecker @Inject constructor(
    http: OkHttpClient,
    @param:Dispatcher(MagDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val client = http.newBuilder().callTimeout(12, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).followRedirects(true).build()

    /** The test itself, on a ready request. [runtimeMs] and [sizeBytes] (when known) give the bitrate to compare. */
    suspend fun check(request: PlaybackRequest, runtimeMs: Long?, sizeBytes: Long?): StreamCheck = withContext(io) {
        val scheme = request.url.substringBefore("://", "").lowercase()
        when (scheme) {
            "file" -> return@withContext if (java.io.File(java.net.URI(request.url)).isFile) StreamCheck(true, "The recording file is on this TV") else StreamCheck(false, "The recording file is missing")
            "http", "https" -> Unit
            else -> return@withContext StreamCheck(null, "A network share: it is checked when it starts playing")
        }
        val builder = Request.Builder().url(request.url).header("User-Agent", request.userAgent ?: DEFAULT_USER_AGENT).header("Range", "bytes=0-${MAX_BYTES - 1}")
        request.headers.forEach { (k, v) -> builder.header(k, v) }
        val started = SystemClock.elapsedRealtime()
        try {
            client.newCall(builder.build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext StreamCheck(false, refusal(r.code))
                val source = r.body.source()
                if (!source.request(1)) return@withContext StreamCheck(false, "The server answered with an empty file")
                val firstByte = SystemClock.elapsedRealtime() - started
                val head = source.peek().readByteArray(minOf(source.buffer.size, 64))
                val kind = sniff(head, r.header("Content-Type"))
                var read = 0L
                val readStart = SystemClock.elapsedRealtime()
                while (read < MAX_BYTES && SystemClock.elapsedRealtime() - readStart < READ_MS) {
                    val n = source.read(okio.Buffer(), 64 * 1024)
                    if (n < 0) break
                    read += n
                }
                val seconds = (SystemClock.elapsedRealtime() - readStart).coerceAtLeast(1) / 1000.0
                val total = r.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull() ?: r.body.contentLength().takeIf { it > 0 && r.code == 200 }
                verdict(firstByte, kind, read, seconds, total ?: sizeBytes, runtimeMs, partial = r.code == 206)
            }
        } catch (e: java.net.UnknownHostException) {
            StreamCheck(false, "The server's name could not be found")
        } catch (e: java.io.InterruptedIOException) {
            StreamCheck(false, "No answer within 12 seconds")
        } catch (e: javax.net.ssl.SSLException) {
            StreamCheck(false, "The secure connection to the server failed")
        } catch (e: java.io.IOException) {
            StreamCheck(false, "Could not connect to the server")
        } catch (e: IllegalArgumentException) {
            StreamCheck(false, "The stream's address is not valid")
        }
    }

    companion object {
        const val MAX_BYTES = 1024 * 1024L
        const val READ_MS = 4_000L

        fun refusal(code: Int) = when (code) {
            401, 403 -> "The server refused it (HTTP $code): the account may have expired or be in use elsewhere"
            404, 410 -> "The file is gone from the server (HTTP $code)"
            429 -> "The server says too many requests (HTTP 429); try again in a minute"
            in 500..599 -> "The server failed (HTTP $code)"
            else -> "The server answered HTTP $code"
        }

        /** The file's kind from its first bytes (the header is only believed when the bytes say nothing). */
        fun sniff(head: ByteArray, contentType: String?): String? {
            fun at(i: Int) = head.getOrNull(i)?.toInt()?.and(0xFF)
            val text = String(head, Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\r', '\n', '\u00EF', '\u00BB', '\u00BF')
            return when {
                text.startsWith("#EXTM3U") -> "HLS playlist"
                text.startsWith("<?xml") || text.contains("<MPD") -> "DASH manifest"
                at(0) == 0x1A && at(1) == 0x45 && at(2) == 0xDF && at(3) == 0xA3 -> "Matroska (MKV / WebM)"
                head.size >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> "MP4"
                at(0) == 0x47 && (head.size < 189 || at(188) == 0x47) -> "MPEG-TS"
                at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 -> "AVI"
                text.startsWith("<!DOCTYPE", ignoreCase = true) || text.startsWith("<html", ignoreCase = true) -> "WEB_PAGE"
                else -> contentType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("video/") || it.startsWith("audio/") }
            }
        }

        /** Words for the result. Pure, so it is unit-tested. */
        fun verdict(firstByteMs: Long, kind: String?, bytes: Long, seconds: Double, sizeBytes: Long?, runtimeMs: Long?, partial: Boolean): StreamCheck {
            if (kind == "WEB_PAGE") return StreamCheck(false, "The link opens a web page, not a video (often an expired or blocked link)")
            val speed = bytes * 8 / seconds // bits per second
            val needed = if (sizeBytes != null && runtimeMs != null && runtimeMs > 60_000) sizeBytes * 8.0 / (runtimeMs / 1000.0) else null
            val details = listOfNotNull(
                "First byte after ${firstByteMs} ms",
                kind?.let { "File: $it" },
                if (bytes >= 64 * 1024) "Download speed: ${mbps(speed)}" else null,
                needed?.let { "The file needs about ${mbps(it)}" },
                if (!partial && kind != "HLS playlist" && kind != "DASH manifest") "The server does not allow jumping ahead in the file (seeking may restart it)" else null,
            )
            val slow = needed != null && bytes >= 256 * 1024 && speed < needed * 1.2
            val summary = when {
                kind == null && bytes < 1024 -> "The server answered, but sent too little to tell what it is"
                slow -> "Reachable, but the download is slower than the film needs: it may stop to buffer"
                firstByteMs > 5_000 -> "Reachable, but slow to start (${firstByteMs / 1000} s)"
                else -> "Reachable and sending video"
            }
            return StreamCheck(!(kind == null && bytes < 1024), summary, details)
        }

        private fun mbps(bits: Double) = if (bits >= 1_000_000) "%.1f Mbit/s".format(bits / 1_000_000) else "%.0f kbit/s".format(bits / 1000)
    }
}
