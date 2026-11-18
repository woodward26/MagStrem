package com.magstrem.core.playback

import com.magstrem.core.common.PlaybackDuck
import com.magstrem.core.common.VolumeDucker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Asks the system for sound the polite way: transient focus that lets others duck (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK). */
interface TrailerFocus {
    /** True when granted; false when another app holds focus it will not share (the trailer then stays silent). */
    fun request(): Boolean
    fun abandon()
}

/** Remembered for the app's lifetime (this viewing session): the viewer muted a trailer by hand. */
object TrailerSession {
    @Volatile var userMuted: Boolean = false
}

/**
 * The sound of the title page's trailer panel.
 *  - Collapsed (the preview behind the title): always silent.
 *  - Expanded: the sound comes on by itself when [expand]'s autoUnmute is set (the setting, on by default), unless the
 *    viewer muted a trailer by hand earlier in this session. Turning the sound on asks for ducked focus; other playback
 *    in the app drops to [PlaybackDuck.DUCK_VOLUME] (it is not paused). If focus is refused the trailer stays silent and
 *    [State.audioBusy] is set; it does not fight for focus.
 *  - [collapse] gives focus back, mutes the trailer and restores other playback, in that one call (the same frame).
 */
class TrailerAudio(
    private val focus: TrailerFocus,
    private val ducker: VolumeDucker = PlaybackDuck,
    private val session: TrailerSession = TrailerSession,
) {
    data class State(val expanded: Boolean = false, val muted: Boolean = true, val audioBusy: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var holding = false

    fun expand(autoUnmute: Boolean) {
        _state.value = _state.value.copy(expanded = true, audioBusy = false)
        if (autoUnmute && !session.userMuted) soundOn()
    }

    fun collapse() {
        release()
        _state.value = State(expanded = false, muted = true, audioBusy = false)
    }

    /** The panel's mute button: the choice is remembered for the session. */
    fun toggleMute() {
        if (_state.value.muted) {
            session.userMuted = false
            soundOn()
        } else {
            session.userMuted = true
            release()
            _state.value = _state.value.copy(muted = true)
        }
    }

    /** Another app took the sound (a call, an assistant): fall silent, keep the picture. */
    fun onFocusLost() {
        if (!holding) return
        holding = false
        ducker.restore()
        _state.value = _state.value.copy(muted = true, audioBusy = true)
    }

    private fun soundOn() {
        if (!_state.value.expanded) return
        if (!holding && !focus.request()) {
            _state.value = _state.value.copy(muted = true, audioBusy = true)
            return
        }
        holding = true
        ducker.duck(PlaybackDuck.DUCK_VOLUME)
        _state.value = _state.value.copy(muted = false, audioBusy = false)
    }

    private fun release() {
        if (!holding) return
        holding = false
        focus.abandon()
        ducker.restore()
    }
}
