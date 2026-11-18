package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.PlaybackDuck
import com.magstrem.core.common.VolumeDucker
import org.junit.Before
import org.junit.Test

class TrailerAudioTest {
    private class FakeFocus(var grant: Boolean = true) : TrailerFocus {
        val log = mutableListOf<String>()
        override fun request(): Boolean { log += "request"; return grant }
        override fun abandon() { log += "abandon" }
    }

    private class FakeDucker : VolumeDucker {
        var level = 1f
        override fun duck(level: Float) { this.level = level }
        override fun restore() { level = 1f }
    }

    private val focus = FakeFocus()
    private val ducker = FakeDucker()
    private val session = TrailerSession

    @Before fun fresh() { session.userMuted = false }

    private fun audio() = TrailerAudio(focus, ducker, session)

    @Test fun `expanding asks for ducked focus, unmutes, and lowers other playback to 15 percent without pausing it`() {
        val a = audio()
        assertThat(a.state.value.muted).isTrue() // the collapsed preview is silent
        a.expand(autoUnmute = true)
        assertThat(focus.log).containsExactly("request")
        assertThat(a.state.value).isEqualTo(TrailerAudio.State(expanded = true, muted = false, audioBusy = false))
        assertThat(ducker.level).isEqualTo(PlaybackDuck.DUCK_VOLUME)
        assertThat(PlaybackDuck.DUCK_VOLUME).isEqualTo(0.15f)
    }

    @Test fun `collapsing gives focus back, mutes the trailer and restores other playback in one call`() {
        val a = audio()
        a.expand(autoUnmute = true)
        a.collapse()
        assertThat(focus.log).containsExactly("request", "abandon").inOrder()
        assertThat(a.state.value).isEqualTo(TrailerAudio.State(expanded = false, muted = true, audioBusy = false))
        assertThat(ducker.level).isEqualTo(1f)
        // Collapsing again does not abandon focus it no longer holds.
        a.collapse()
        assertThat(focus.log).hasSize(2)
    }

    @Test fun `a manual mute holds for the rest of the session, and unmuting by hand clears it`() {
        val a = audio()
        a.expand(autoUnmute = true)
        a.toggleMute()
        assertThat(a.state.value.muted).isTrue()
        assertThat(ducker.level).isEqualTo(1f) // muted: nothing else is lowered
        a.collapse()
        // A later trailer (a new panel, same session) stays muted on expand.
        val b = audio()
        b.expand(autoUnmute = true)
        assertThat(b.state.value.muted).isTrue()
        assertThat(focus.log.count { it == "request" }).isEqualTo(1)
        b.toggleMute()
        assertThat(b.state.value.muted).isFalse()
        assertThat(session.userMuted).isFalse()
    }

    @Test fun `refused focus keeps the trailer silent with Audio busy and does not fight for it`() {
        focus.grant = false
        val a = audio()
        a.expand(autoUnmute = true)
        assertThat(a.state.value).isEqualTo(TrailerAudio.State(expanded = true, muted = true, audioBusy = true))
        assertThat(ducker.level).isEqualTo(1f)
        assertThat(focus.log).containsExactly("request") // asked once, not again
        a.collapse()
        assertThat(focus.log).containsExactly("request") // nothing to give back
    }

    @Test fun `with auto-unmute off the trailer expands silent, and the mute button is the way to sound`() {
        val a = audio()
        a.expand(autoUnmute = false)
        assertThat(a.state.value.muted).isTrue()
        assertThat(focus.log).isEmpty()
        a.toggleMute()
        assertThat(a.state.value.muted).isFalse()
        assertThat(ducker.level).isEqualTo(PlaybackDuck.DUCK_VOLUME)
    }

    @Test fun `losing focus to another app silences the trailer and restores the rest`() {
        val a = audio()
        a.expand(autoUnmute = true)
        a.onFocusLost()
        assertThat(a.state.value.muted).isTrue()
        assertThat(a.state.value.audioBusy).isTrue()
        assertThat(ducker.level).isEqualTo(1f)
        a.collapse()
        assertThat(focus.log).containsExactly("request") // focus was already gone
    }

    @Test fun `trailer links - YouTube ids from every address form, files first, each once`() {
        val ids = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ", "https://www.youtube.com/embed/dQw4w9WgXcQ?rel=0",
            "https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ", "dQw4w9WgXcQ",
        ).map { com.magstrem.core.model.Trailer.youtubeIdOf(it) }
        assertThat(ids.toSet()).containsExactly("dQw4w9WgXcQ")
        assertThat(com.magstrem.core.model.Trailer.youtubeIdOf("https://vimeo.com/123")).isNull()
        assertThat(com.magstrem.core.model.Trailer.youtubeIdOf(null)).isNull()
        val yt = com.magstrem.core.model.Trailer("T", "TMDB", youtubeId = "dQw4w9WgXcQ")
        val file = com.magstrem.core.model.Trailer("F", "Jellyfin", url = "https://nas/t.mp4?api_key=SECRET")
        assertThat(com.magstrem.core.model.Trailer.ordered(listOf(yt, file, yt.copy(source = "Add-on")))).containsExactly(file, yt).inOrder()
        assertThat(file.toString()).doesNotContain("SECRET")
    }

    @Test fun `players end near 15 percent whether or not Media3 ducks them itself`() {
        assertThat(PlaybackDuck.playerVolume(1f, managesFocus = true)).isEqualTo(1f)
        assertThat(PlaybackDuck.playerVolume(PlaybackDuck.DUCK_VOLUME, managesFocus = false)).isEqualTo(0.15f)
        // Media3's own 0.2 times ours: 0.15 in the end.
        assertThat(PlaybackDuck.playerVolume(PlaybackDuck.DUCK_VOLUME, managesFocus = true) * PlaybackDuck.MEDIA3_DUCK).isWithin(0.0001f).of(0.15f)
    }
}
