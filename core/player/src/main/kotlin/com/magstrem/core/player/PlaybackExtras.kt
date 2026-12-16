@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.os.StatFs
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.magstrem.core.model.ExternalSubtitle
import com.magstrem.core.model.SeekableSourceOpener
import com.magstrem.core.playback.Gain
import com.magstrem.core.playback.SubtitleCue
import com.magstrem.core.playback.SubtitleParser
import com.magstrem.core.playback.SubtitleWriter
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Volume boost. Applies gain with a soft knee to decoded PCM (16-bit or float). Encoded passthrough
 * (AC-3/E-AC-3/DTS to a receiver) never reaches audio processors, so it is left untouched by design.
 */
class GainAudioProcessor : BaseAudioProcessor() {
    @Volatile var gain: Float = 1f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) inputAudioFormat
        else AudioFormat.NOT_SET // inactive for other encodings

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining)
        val g = gain
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            if (g == 1f) out.put(inputBuffer) else while (inputBuffer.remaining() >= 2) out.putShort(Gain.pcm16(inputBuffer.getShort(), g))
        } else {
            if (g == 1f) out.put(inputBuffer) else while (inputBuffer.remaining() >= 4) out.putFloat(Gain.float(inputBuffer.getFloat(), g))
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}

/**
 * NextLib's renderers (FFmpeg audio/video + dav1d AV1 next to the platform decoders) with the
 * [GainAudioProcessor] in the audio chain (speed changes still keep pitch).
 */
internal class MagRenderersFactory(
    context: Context,
    private val gain: GainAudioProcessor,
    private val tap: AudioTapProcessor = AudioTapProcessor(),
    private val delay: AudioDelayProcessor = AudioDelayProcessor(),
    private val policy: AudioOutputPolicy? = null,
    /** False: no FFmpeg audio renderer, so only the TV's own audio decoders are used. */
    private val softwareAudio: Boolean = true,
    /** Subtitle timing, applied in the text renderer (see [ShiftedTextRenderer]). */
    private val subtitleShift: SubtitleShift? = null,
) : NextRenderersFactory(context) {
    override fun buildTextRenderers(
        context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
        extensionRendererMode: Int, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
    ) {
        val start = out.size
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
        val shift = subtitleShift ?: return
        for (i in start until out.size) out[i] = ShiftedTextRenderer(out[i], shift)
    }

    // Extension mode ON puts FFmpeg's audio renderer after the platform's, so it only plays what the TV cannot decode.
    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: android.os.Handler,
        eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
    ) {
        super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
        if (!softwareAudio) out.removeAll { isSoftwareAudio(it) }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val downmix = StereoDownmixProcessor { policy?.downmixToStereo == true }
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            // Tap first: captions hear the original level, in step with the stream; the sync shift comes last.
            .setAudioProcessors(arrayOf(tap, downmix, gain, delay))
            .build()
        return if (policy != null) PolicyAudioSink(sink, policy) else sink
    }
}

/**
 * Disk cache for on-demand progressive streams (movie files from Jellyfin/Plex/Xtream VOD), so seeking
 * back and resuming do not re-download. Lives in the purgeable cache directory, at most 2 GB and never
 * closer than 1 GB to a full disk; disabled when that leaves less than 200 MB. One instance per process
 * (SimpleCache locks its directory).
 */
@Singleton
class VodCache @Inject constructor(@param:ApplicationContext private val context: Context) {
    val cache: SimpleCache? by lazy {
        val dir = File(context.cacheDir, "vod-cache").apply { mkdirs() }
        val free = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0)
        val max = minOf(MAX_BYTES, free - FLOOR_BYTES)
        if (max < MIN_BYTES) null
        else runCatching { SimpleCache(dir, LeastRecentlyUsedCacheEvictor(max), StandaloneDatabaseProvider(context)) }
            .onFailure { Log.w("MagVodCache", "cache unavailable: ${it.javaClass.simpleName}") }.getOrNull()
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024 * 1024
        const val FLOOR_BYTES = 1L * 1024 * 1024 * 1024
        const val MIN_BYTES = 200L * 1024 * 1024
    }
}

/**
 * Loads subtitle files as text (HTTP, SMB via the seekable openers, or local files) and writes
 * time-shifted WebVTT copies into the cache for the player to sideload.
 */
class SubtitleLoader(
    private val http: OkHttpClient,
    private val openers: Set<SeekableSourceOpener>,
    private val dir: File,
) {
    fun cues(sub: ExternalSubtitle): List<SubtitleCue> = SubtitleParser.parse(text(sub))

    fun text(sub: ExternalSubtitle): String {
        val url = sub.url
        openers.firstOrNull { it.canOpen(url) }?.let { opener ->
            opener.open(url).use { src ->
                require(src.length in 0..MAX_BYTES) { "Subtitle file too large" }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var pos = 0L
                while (true) {
                    val n = src.read(pos, buf, 0, buf.size)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    pos += n
                }
                return decode(out.toByteArray())
            }
        }
        if (url.startsWith("file:")) return decode(File(java.net.URI(url)).readBytes())
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            return decode(readLimited(r.body, MAX_BYTES))
        }
    }

    /** A WebVTT copy of [sub] shifted by [offsetMs]; the original is returned for 0 and for SSA (styling kept). */
    fun shifted(sub: ExternalSubtitle, offsetMs: Long): ExternalSubtitle {
        if (offsetMs == 0L || sub.mimeType == ExternalSubtitle.MIME_SSA) return sub
        dir.mkdirs()
        val name = MessageDigest.getInstance("SHA-1").digest(sub.url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        val file = File(dir, "$name${if (offsetMs < 0) "m" else "p"}${kotlin.math.abs(offsetMs)}.vtt")
        if (!file.exists()) file.writeText(SubtitleWriter.webVtt(cues(sub), offsetMs))
        return sub.copy(url = file.toURI().toString(), mimeType = ExternalSubtitle.MIME_VTT)
    }

    /** UTF-8, falling back to Windows-1252 for the many legacy .srt files that are not UTF-8. */
    private fun decode(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
        return runCatching { decoder.decode(ByteBuffer.wrap(bytes)).toString() }.getOrElse { String(bytes, charset("windows-1252")) }
    }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024

        /** Reads at most [max] bytes; a larger (or lying) response is rejected before it can exhaust memory. */
        fun readLimited(body: okhttp3.ResponseBody, max: Long): ByteArray {
            if (body.contentLength() > max) throw java.io.IOException("Subtitle file too large")
            val source = body.source()
            if (source.request(max + 1)) throw java.io.IOException("Subtitle file too large")
            return source.buffer.readByteArray()
        }
    }
}

/** NextLib's FFmpeg audio renderer (by class name: the library does not expose a type to check against). */
internal fun isSoftwareAudio(r: androidx.media3.exoplayer.Renderer): Boolean = r.javaClass.name.contains("ffdecoder", ignoreCase = true) && r.trackType == androidx.media3.common.C.TRACK_TYPE_AUDIO
