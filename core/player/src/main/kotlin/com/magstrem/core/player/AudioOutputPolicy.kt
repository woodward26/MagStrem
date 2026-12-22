@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.magstrem.core.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.magstrem.core.model.PassthroughFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import com.magstrem.core.model.metaLine

/** Where the sound goes: over HDMI to a TV or receiver, to Bluetooth headphones, or to built-in speakers. */
enum class AudioRoute(val label: String) { HDMI("HDMI"), BLUETOOTH("Bluetooth"), WIRED("Headphones"), SPEAKER("TV speakers"), OTHER("Audio out") }

/**
 * Decides which encoded sound formats (Dolby, DTS) may be handed to the receiver untouched ("bitstream").
 *
 * Two real-world problems this answers, neither of which Android reports reliably:
 *  - a receiver or soundbar says it supports a format and then plays silence: the viewer switches that
 *    format off ([passthroughOff]) and the TV decodes it instead;
 *  - Bluetooth headphones are connected while the HDMI output still advertises Dolby/DTS: headphones only
 *    take decoded sound, so everything is decoded while a Bluetooth output is present.
 *
 * One instance for the app, so every player (full screen, previews, MultiView) follows the same rule. The
 * setting takes effect the next time a stream starts.
 */
@Singleton
class AudioOutputPolicy @Inject constructor(@param:ApplicationContext private val context: Context) {
    /** Formats the viewer never wants sent to the receiver. */
    @Volatile var passthroughOff: Set<PassthroughFormat> = emptySet()

    /** Surround sound is mixed to stereo on the box ([StereoDownmixProcessor]), so nothing encoded is passed on. */
    @Volatile var downmixToStereo: Boolean = false

    private var routeAt = 0L
    private var cachedRoute: AudioRoute? = null

    /** The output Android would use for media right now; cached briefly because it is asked per track. */
    @Synchronized
    fun route(): AudioRoute? {
        val now = SystemClock.elapsedRealtime()
        if (routeAt != 0L && now - routeAt < 2_000) return cachedRoute
        routeAt = now
        cachedRoute = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            pick(am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type })
        }.getOrNull()
        return cachedRoute
    }

    /** True when [format] is an encoded format that must be decoded on the TV rather than passed on. */
    fun blocks(format: Format): Boolean =
        Rules.blocks(format.sampleMimeType, passthroughOff, route() == AudioRoute.BLUETOOTH, stereo = downmixToStereo)

    /** Pure rules, separate from Android so they can be tested directly. */
    object Rules {
        fun formatOf(mime: String?): PassthroughFormat? = when (mime) {
            MimeTypes.AUDIO_AC3 -> PassthroughFormat.AC3
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> PassthroughFormat.EAC3
            MimeTypes.AUDIO_DTS -> PassthroughFormat.DTS
            MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS, @Suppress("DEPRECATION") MimeTypes.AUDIO_DTS_X -> PassthroughFormat.DTS_HD
            MimeTypes.AUDIO_TRUEHD -> PassthroughFormat.TRUEHD
            else -> null
        }

        fun blocks(mime: String?, off: Set<PassthroughFormat>, bluetooth: Boolean, stereo: Boolean = false): Boolean {
            if (mime == null || mime == MimeTypes.AUDIO_RAW) return false // decoded sound always passes
            val format = formatOf(mime)
            return when {
                bluetooth -> true // any encoded format: headphones cannot decode a bitstream
                stereo -> true // only decoded sound can be mixed down
                format != null -> format in off
                else -> false
            }
        }

        /**
         * How the sound actually leaves the box, from the audio track the player opened: "PCM 5.1 (decoded)"
         * or "Dolby Digital+ bitstream". [encoding] and [channelCount] are the track's, not the stream's.
         */
        fun describeOutput(encoding: Int, channelCount: Int, route: AudioRoute?): String {
            val channels = when (channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; 0 -> null; else -> "$channelCount ch" }
            val what = when (encoding) {
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_8BIT,
                C.ENCODING_PCM_16BIT_BIG_ENDIAN, C.ENCODING_PCM_24BIT_BIG_ENDIAN, C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
                    listOfNotNull("PCM", channels, "(decoded)").joinToString(" ")
                C.ENCODING_AC3 -> "Dolby Digital bitstream"
                C.ENCODING_E_AC3 -> "Dolby Digital+ bitstream"
                C.ENCODING_E_AC3_JOC -> "Dolby Atmos (DD+) bitstream"
                C.ENCODING_DOLBY_TRUEHD -> "Dolby TrueHD bitstream"
                C.ENCODING_DTS -> "DTS bitstream"
                C.ENCODING_DTS_HD -> "DTS-HD bitstream"
                C.ENCODING_DTS_UHD_P2 -> "DTS:X bitstream"
                C.ENCODING_AC4 -> "Dolby AC-4 bitstream"
                else -> "Encoded bitstream"
            }
            return listOfNotNull(what, route?.label).metaLine()
        }
    }

    internal companion object {
        /** A connected Bluetooth sink wins (Android routes media there); then wired headphones, HDMI, speakers. */
        fun pick(types: List<Int>): AudioRoute? = when {
            types.any { it in BLUETOOTH } -> AudioRoute.BLUETOOTH
            types.any { it == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it == AudioDeviceInfo.TYPE_WIRED_HEADSET || it == AudioDeviceInfo.TYPE_USB_HEADSET } -> AudioRoute.WIRED
            types.any { it == AudioDeviceInfo.TYPE_HDMI || it == AudioDeviceInfo.TYPE_HDMI_ARC || it == HDMI_EARC } -> AudioRoute.HDMI
            types.any { it == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } -> AudioRoute.SPEAKER
            types.isEmpty() -> null
            else -> AudioRoute.OTHER
        }

        // Numeric values for types added after this app's minimum Android version (they are plain ints):
        // hearing aid 23 (API 28), BLE headset 26 and speaker 27 (API 31), BLE broadcast 30 (API 33), HDMI eARC 29 (API 31).
        private val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 23, 26, 27, 30)
        private const val HDMI_EARC = 29

        /** Whether the sound goes to something the viewer wears (or carries), by the output [types] connected. */
        fun headphones(types: List<Int>): Boolean = pick(types).let { it == AudioRoute.BLUETOOTH || it == AudioRoute.WIRED }
    }
}

/**
 * The audio output with [policy] applied: a format the policy blocks is reported as not playable untouched, so
 * the player falls back to decoding it (the TV's own decoder, else the bundled FFmpeg one).
 */
internal class PolicyAudioSink(sink: AudioSink, private val policy: AudioOutputPolicy) : ForwardingAudioSink(sink) {
    override fun supportsFormat(format: Format): Boolean = !policy.blocks(format) && super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (policy.blocks(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
}
