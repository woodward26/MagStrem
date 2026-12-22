package com.magstrem.feature.livetv

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerKeyMapTest {
    @Test fun `digits from both number rows`() {
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_7, overlayOpen = true)).isEqualTo(PlayerKeyAction.Digit(7))
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_NUMPAD_0, overlayOpen = false)).isEqualTo(PlayerKeyAction.Digit(0))
    }

    @Test fun `dpad zaps only when nothing is on screen`() {
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_UP, overlayOpen = false)).isEqualTo(PlayerKeyAction.ChannelUp)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_UP, overlayOpen = true)).isNull()
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_CENTER, overlayOpen = true)).isNull()
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_CENTER, overlayOpen = false)).isEqualTo(PlayerKeyAction.ConfirmOrOpenList)
    }

    @Test fun `while watching OK and Left open the channel list, Right and Info the controls`() {
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_LEFT, overlayOpen = false)).isEqualTo(PlayerKeyAction.OpenChannelList)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_RIGHT, overlayOpen = false)).isEqualTo(PlayerKeyAction.ShowHud)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_INFO, overlayOpen = false)).isEqualTo(PlayerKeyAction.ShowHud)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_LEFT, overlayOpen = true)).isNull()
    }

    @Test fun `channel and media keys work everywhere`() {
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_CHANNEL_DOWN, overlayOpen = true)).isEqualTo(PlayerKeyAction.ChannelDown)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, overlayOpen = true)).isEqualTo(PlayerKeyAction.TogglePause)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_GUIDE, overlayOpen = false)).isEqualTo(PlayerKeyAction.OpenGuide)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_BACK, overlayOpen = false)).isNull() // BackHandler owns Back
    }

    @Test fun `timeshift turns left and right into seeks and media keys seek everywhere`() {
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_LEFT, overlayOpen = false, timeshift = true)).isEqualTo(PlayerKeyAction.Seek(-10_000))
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_RIGHT, overlayOpen = false, timeshift = false)).isEqualTo(PlayerKeyAction.ShowHud)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_MEDIA_REWIND, overlayOpen = true)).isEqualTo(PlayerKeyAction.Seek(-30_000))
    }

    @Test fun `voice starts on Info held down or the remote's search key, never on a single Info press`() {
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_INFO, repeatCount = 0)).isFalse() // still shows the controls
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_INFO, repeatCount = 1)).isTrue()   // held: once
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_INFO, repeatCount = 5)).isFalse()  // not again while held
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_SEARCH, repeatCount = 0)).isTrue()
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_VOICE_ASSIST, repeatCount = 0)).isTrue()
        assertThat(VoiceKeys.starts(KeyEvent.KEYCODE_DPAD_CENTER, repeatCount = 1)).isFalse()
    }

    @Test fun `the green key toggles Fan View, whatever is on screen`() {
        assertThat(PlayerKeyMap.map(android.view.KeyEvent.KEYCODE_PROG_GREEN, overlayOpen = false)).isEqualTo(PlayerKeyAction.ToggleFanView)
        assertThat(PlayerKeyMap.map(android.view.KeyEvent.KEYCODE_PROG_GREEN, overlayOpen = true)).isEqualTo(PlayerKeyAction.ToggleFanView)
    }

    @Test fun `OK while watching opens the channel list by default, or pauses when chosen, and is left to focus with the controls up`() {
        val ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER
        assertThat(PlayerKeyMap.map(ok, overlayOpen = false)).isEqualTo(PlayerKeyAction.ConfirmOrOpenList)
        assertThat(PlayerKeyMap.map(ok, overlayOpen = false, okPauses = true)).isEqualTo(PlayerKeyAction.ConfirmOrTogglePause)
        assertThat(PlayerKeyMap.map(ok, overlayOpen = true, okPauses = true)).isNull()
        // Left still opens the list either way.
        assertThat(PlayerKeyMap.map(android.view.KeyEvent.KEYCODE_DPAD_LEFT, overlayOpen = false, okPauses = true)).isEqualTo(PlayerKeyAction.OpenChannelList)
    }

    @Test fun `up and down follow the viewer's choice while watching`() {
        val up = KeyEvent.KEYCODE_DPAD_UP
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        val reversed = com.magstrem.core.model.WatchingUpDown.SWITCH_REVERSED
        val list = com.magstrem.core.model.WatchingUpDown.CHANNEL_LIST
        assertThat(PlayerKeyMap.map(up, overlayOpen = false, upDown = reversed)).isEqualTo(PlayerKeyAction.ChannelDown)
        assertThat(PlayerKeyMap.map(down, overlayOpen = false, upDown = reversed)).isEqualTo(PlayerKeyAction.ChannelUp)
        assertThat(PlayerKeyMap.map(up, overlayOpen = false, upDown = list)).isEqualTo(PlayerKeyAction.OpenChannelList)
        assertThat(PlayerKeyMap.map(down, overlayOpen = false, upDown = list)).isEqualTo(PlayerKeyAction.OpenChannelList)
        // Lists and controls keep normal focus movement; CH+/CH- always switch.
        assertThat(PlayerKeyMap.map(up, overlayOpen = true, upDown = list)).isNull()
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_CHANNEL_UP, overlayOpen = false, upDown = list)).isEqualTo(PlayerKeyAction.ChannelUp)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_CHANNEL_UP, overlayOpen = false, upDown = reversed)).isEqualTo(PlayerKeyAction.ChannelUp)
    }

    @Test fun `left, right, rewind and fast forward skip as far as the viewer chose`() {
        val skip = com.magstrem.core.model.SkipSteps(shortSeconds = 15, longSeconds = 120)
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_LEFT, overlayOpen = false, timeshift = true, skip = skip)).isEqualTo(PlayerKeyAction.Seek(-15_000))
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_DPAD_RIGHT, overlayOpen = false, timeshift = true, skip = skip)).isEqualTo(PlayerKeyAction.Seek(15_000))
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_MEDIA_REWIND, overlayOpen = true, skip = skip)).isEqualTo(PlayerKeyAction.Seek(-120_000))
        assertThat(PlayerKeyMap.map(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, overlayOpen = true, skip = skip)).isEqualTo(PlayerKeyAction.Seek(120_000))
    }
}
