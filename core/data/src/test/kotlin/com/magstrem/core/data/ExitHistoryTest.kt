package com.magstrem.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId

class ExitHistoryTest {
    private val utc = ZoneId.of("UTC")

    @Test fun `an exit reads as its time and its reason in words, with where it was and its memory`() {
        // 19 Dec 2026 21:04 UTC
        val at = 1_797_714_240_000L
        assertThat(AppExit(at, 3, onScreen = false, pssKb = 319_488).line(utc)).isEqualTo("19 Dec 21:04" to "Closed by Android to free memory (in the background, 312 MB)")
        assertThat(AppExit(at, 6, onScreen = true, pssKb = null).line(utc)).isEqualTo("19 Dec 21:04" to "Stopped responding (on screen)")
    }

    @Test fun `every reason Android defines has words, and an unknown one says so`() {
        (1..16).forEach { assertThat(ExitReasons.label(it)).doesNotContain("not given") }
        assertThat(ExitReasons.label(4)).isEqualTo("Crashed (app error)")
        assertThat(ExitReasons.label(16)).isEqualTo("Closed for an app update")
        assertThat(ExitReasons.label(0)).isEqualTo("Ended (reason not given)")
        assertThat(ExitReasons.label(99)).isEqualTo("Ended (reason not given)")
    }
}
