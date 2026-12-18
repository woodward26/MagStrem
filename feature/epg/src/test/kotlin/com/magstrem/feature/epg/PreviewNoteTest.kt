package com.magstrem.feature.epg

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.player.PlaybackPhase
import org.junit.Test

class PreviewNoteTest {
    @Test fun `the guide's picture says why a channel is not playing`() {
        assertThat(PreviewNote.of(PlaybackPhase.ERROR, "The provider refused this channel (403)", null, 0, false)).isEqualTo("The provider refused this channel (403)")
        assertThat(PreviewNote.of(PlaybackPhase.ERROR, null, null, 0, false)).isEqualTo("This channel did not play")
        assertThat(PreviewNote.of(PlaybackPhase.RECOVERING, null, null, 2, false)).isEqualTo("Reconnecting (attempt 2)…")
        assertThat(PreviewNote.of(PlaybackPhase.RECOVERING, null, "Trying the backup server…", 2, false)).isEqualTo("Trying the backup server…")
    }

    @Test fun `a failed channel that will be tried again says when, before the reason`() {
        assertThat(PreviewNote.of(PlaybackPhase.ERROR, "The provider refused this channel (403)", null, 0, false, reconnectInSec = 3))
            .isEqualTo("Trying again in 3 s · The provider refused this channel (403)")
        assertThat(PreviewNote.of(PlaybackPhase.ERROR, null, null, 0, false, reconnectInSec = 5)).isEqualTo("Trying again in 5 s · This channel did not play")
    }

    @Test fun `a normal short wait and plain playback say nothing`() {
        assertThat(PreviewNote.of(PlaybackPhase.LOADING, null, null, 0, waitedLong = false)).isNull()
        assertThat(PreviewNote.of(PlaybackPhase.BUFFERING, null, null, 0, waitedLong = false)).isNull()
        assertThat(PreviewNote.of(PlaybackPhase.BUFFERING, null, null, 0, waitedLong = true)).isEqualTo("Still loading…")
        assertThat(PreviewNote.of(PlaybackPhase.PLAYING, null, null, 0, true)).isNull()
        assertThat(PreviewNote.of(PlaybackPhase.PAUSED, null, null, 0, true)).isNull()
    }
}
