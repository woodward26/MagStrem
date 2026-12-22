package com.magstrem.feature.livetv

import android.view.KeyEvent

sealed interface PlayerKeyAction {
    data class Digit(val value: Int) : PlayerKeyAction
    data object ChannelUp : PlayerKeyAction
    data object ChannelDown : PlayerKeyAction
    data object TogglePause : PlayerKeyAction
    data object OpenAudio : PlayerKeyAction
    data object OpenGuide : PlayerKeyAction
    data object ShowHud : PlayerKeyAction
    /** The channel list over the picture (groups and channels). */
    data object OpenChannelList : PlayerKeyAction
    /** OK: commits typed digits if there are any, otherwise opens the channel list. */
    data object ConfirmOrOpenList : PlayerKeyAction
    /** OK while watching, when the viewer chose "Pause / play": confirms a typed number, else pauses or plays. */
    data object ConfirmOrTogglePause : PlayerKeyAction
    data class Seek(val deltaMs: Long) : PlayerKeyAction
    /** Fan View on or off (the green key unless the viewer gave it another use). */
    data object ToggleFanView : PlayerKeyAction
}

/**
 * Remote-control mapping for the live player, as a pure function of the Android key code so it is
 * unit-testable. While just watching: Up/Down (as the viewer set them) and CH± change channel, OK and Left open the channel list,
 * Right and Info show the controls. When something is open over the picture, D-pad and OK keys are left
 * to normal focus navigation and only "global" keys (digits, CH±, media, menu, guide) are mapped.
 * While rewound in the timeshift buffer, Left/Right seek the short skip instead (Settings: 10 s unless changed).
 */
object PlayerKeyMap {
    fun map(
        keyCode: Int,
        overlayOpen: Boolean,
        timeshift: Boolean = false,
        okPauses: Boolean = false,
        upDown: com.magstrem.core.model.WatchingUpDown = com.magstrem.core.model.WatchingUpDown.SWITCH,
        skip: com.magstrem.core.model.SkipSteps = com.magstrem.core.model.SkipSteps(),
    ): PlayerKeyAction? {
        digit(keyCode)?.let { return PlayerKeyAction.Digit(it) }
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> return PlayerKeyAction.ChannelUp
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> return PlayerKeyAction.ChannelDown
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> return PlayerKeyAction.TogglePause
            KeyEvent.KEYCODE_MENU -> return PlayerKeyAction.OpenAudio
            KeyEvent.KEYCODE_MEDIA_REWIND -> return PlayerKeyAction.Seek(-skip.longMs)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return PlayerKeyAction.Seek(skip.longMs)
            KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_TV_INPUT -> return PlayerKeyAction.OpenGuide
            KeyEvent.KEYCODE_PROG_GREEN -> return PlayerKeyAction.ToggleFanView
        }
        if (overlayOpen) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> upOrDown(keyCode == KeyEvent.KEYCODE_DPAD_UP, upDown)
            // OK pauses or plays when the viewer chose that (a number being typed still takes OK first, in the screen).
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (okPauses) PlayerKeyAction.ConfirmOrTogglePause else PlayerKeyAction.ConfirmOrOpenList
            KeyEvent.KEYCODE_DPAD_LEFT -> if (timeshift) PlayerKeyAction.Seek(-skip.shortMs) else PlayerKeyAction.OpenChannelList
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (timeshift) PlayerKeyAction.Seek(skip.shortMs) else PlayerKeyAction.ShowHud
            KeyEvent.KEYCODE_INFO -> PlayerKeyAction.ShowHud
            else -> null
        }
    }

    private fun upOrDown(up: Boolean, mode: com.magstrem.core.model.WatchingUpDown): PlayerKeyAction = when (mode) {
        com.magstrem.core.model.WatchingUpDown.SWITCH -> if (up) PlayerKeyAction.ChannelUp else PlayerKeyAction.ChannelDown
        com.magstrem.core.model.WatchingUpDown.SWITCH_REVERSED -> if (up) PlayerKeyAction.ChannelDown else PlayerKeyAction.ChannelUp
        com.magstrem.core.model.WatchingUpDown.CHANNEL_LIST -> PlayerKeyAction.OpenChannelList
    }

    private fun digit(keyCode: Int): Int? = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }
}

/**
 * Which keys start voice commands in the player: Info held down (the key repeats; its first press still shows the
 * controls, and Info twice still opens the statistics), or a remote's own search / voice key when the TV passes it
 * to the app (most Android TV remotes send SEARCH; VOICE_ASSIST usually goes to the system assistant instead).
 */
object VoiceKeys {
    fun starts(keyCode: Int, repeatCount: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_INFO -> repeatCount == 1
        KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST -> repeatCount == 0
        else -> false
    }
}
