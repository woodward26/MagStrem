package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.common.Breadcrumbs
import com.magstrem.core.common.CrashLog
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CrashRecorderTest {
    private val recorder = CrashRecorder(ApplicationProvider.getApplicationContext<Context>())

    @After fun tearDown() = Breadcrumbs.clear()

    @Test fun `a crash is written with the exception and the last events, and logins and addresses are removed`() {
        Breadcrumbs.add("screen HomeRoute")
        Breadcrumbs.add("opened http://line.example:8080/live/bob/secret123/42.ts")
        val f = recorder.record(IllegalStateException("failed at http://user:pass@host.example/get.php?username=bob&password=secret123"), 1_000L)
        val text = f.readText()
        assertThat(text).contains("IllegalStateException")
        assertThat(text).contains("screen HomeRoute")
        assertThat(text).doesNotContain("secret123")
        assertThat(text).doesNotContain("user:pass")
        assertThat(text).doesNotContain("line.example")
    }

    @Test fun `only a crash during playback offers to resume, once`() {
        recorder.record(RuntimeException("not playing"), 1L)
        assertThat(recorder.takeResumeOffer()).isNull()
        Breadcrumbs.playing = 42L to "News 24"
        recorder.record(RuntimeException("while playing"), 2L)
        assertThat(recorder.takeResumeOffer()).isEqualTo(42L to "News 24")
        assertThat(recorder.takeResumeOffer()).isNull() // read once
        // A later crash away from the player clears an older offer.
        recorder.record(RuntimeException("playing"), 3L)
        Breadcrumbs.playing = null
        recorder.record(RuntimeException("browsing"), 4L)
        assertThat(recorder.takeResumeOffer()).isNull()
    }

    @Test fun `the ring keeps the last 50 events`() {
        repeat(80) { Breadcrumbs.add("e$it") }
        val kept = Breadcrumbs.snapshot()
        assertThat(kept).hasSize(Breadcrumbs.MAX)
        assertThat(kept.last()).endsWith("e79")
        assertThat(CrashLog.playingChannel(CrashLog.format(RuntimeException(), kept, 0, 7L to "x"))).isEqualTo(7L)
    }
}
