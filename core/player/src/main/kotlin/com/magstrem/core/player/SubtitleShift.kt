@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.magstrem.core.player

import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer

/**
 * How far subtitles are moved, read by the text renderer on every frame. Changing it takes effect at once: no
 * re-prepare, no rebuffer, for embedded and sideloaded tracks alike.
 */
class SubtitleShift {
    /** Positive shows subtitles later, negative earlier. */
    @Volatile var offsetMs: Long = 0
}

/**
 * The player's text renderer, asked to render at a moved position: [shift] later means the renderer is told an
 * earlier time (cues appear later), earlier means a later time (cues already in the buffer appear sooner). Cues come
 * from the samples already loaded, so an earlier shift works up to what is buffered ahead (seconds of a stream, a
 * whole sideloaded file).
 */
internal class ShiftedTextRenderer(renderer: Renderer, private val shift: SubtitleShift) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(shiftedPositionUs(positionUs, shift.offsetMs), elapsedRealtimeUs)
    }

    companion object {
        /** The position the text renderer sees; never below 0. */
        fun shiftedPositionUs(positionUs: Long, offsetMs: Long): Long = (positionUs - offsetMs * 1_000).coerceAtLeast(0)
    }
}
