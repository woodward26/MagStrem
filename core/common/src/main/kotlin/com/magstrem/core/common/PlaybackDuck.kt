package com.magstrem.core.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lowers and restores the app's other playback (live channels, films) while something else has the sound. */
interface VolumeDucker {
    fun duck(level: Float)
    fun restore()
}

/**
 * The app-wide volume scale every player applies on top of its own (1 = normal). A trailer playing with sound
 * ducks the rest to [DUCK_VOLUME] instead of pausing it, and restores it when the trailer collapses.
 */
object PlaybackDuck : VolumeDucker {
    /** How loud other playback stays while a trailer has the sound (15%). */
    const val DUCK_VOLUME = 0.15f

    private val _scale = MutableStateFlow(1f)
    val scale: StateFlow<Float> = _scale.asStateFlow()

    /** What Media3 lowers a player to by itself when it manages audio focus and another request ducks it. */
    const val MEDIA3_DUCK = 0.2f

    /**
     * The volume a player sets for [scale]. A player that manages its own audio focus is already lowered to
     * [MEDIA3_DUCK] by Media3 when the trailer takes ducked focus, so it only adds the rest (0.15 / 0.2 = 0.75):
     * either way it ends up near [DUCK_VOLUME], not 3%.
     */
    fun playerVolume(scale: Float, managesFocus: Boolean): Float =
        if (!managesFocus || scale >= 1f) scale else (scale / MEDIA3_DUCK).coerceAtMost(1f)

    override fun duck(level: Float) { _scale.value = level.coerceIn(0f, 1f) }
    override fun restore() { _scale.value = 1f }
}
