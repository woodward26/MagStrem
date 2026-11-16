package com.magstrem.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.magstrem.core.datastore.SettingsRepository
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.frameRate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FrameRateSettingsTest {
    private val settings = SettingsRepository(ApplicationProvider.getApplicationContext<Context>())
    private suspend fun now() = settings.settings.first()

    @Test fun `on demand follows the live choice until it is set on its own, then each keeps its own`() = runBlocking {
        // An install from before the split has only the live value: on demand reads the same.
        settings.importPreferences(mapOf("frame_rate_mode" to "s:ALWAYS"))
        assertThat(now().frameRateMode).isEqualTo(FrameRateMode.ALWAYS)
        assertThat(now().frameRateModeVod).isEqualTo(FrameRateMode.ALWAYS)

        // Changing live does not drag on demand along.
        settings.setFrameRateMode(FrameRateMode.OFF)
        assertThat(now().frameRate(live = true).mode).isEqualTo(FrameRateMode.OFF)
        assertThat(now().frameRate(live = false).mode).isEqualTo(FrameRateMode.ALWAYS)

        settings.setFrameRateModeVod(FrameRateMode.SEAMLESS)
        settings.setFrameRate5060Only(true)
        settings.setFrameRateSwitchDelayMs(9_999)
        val s = now()
        assertThat(s.frameRateModeVod).isEqualTo(FrameRateMode.SEAMLESS)
        assertThat(s.frameRate(live = true).only5060).isTrue()
        assertThat(s.frameRate(live = false).switchDelayMs).isEqualTo(5_000) // held to the slider's range
        settings.setFrameRateSwitchDelayMs(-500)
        assertThat(now().frameRateSwitchDelayMs).isEqualTo(0)
    }
}
