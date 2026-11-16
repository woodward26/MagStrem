package com.magstrem.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** "Set up for this TV": suggestions from what the device reports. */
class DeviceSetupTest {
    private val bigTv = DeviceFacts(
        ramMb = 3_800, lowRam = false, apiLevel = 34, hdrTypes = listOf("HDR10", "Dolby Vision"), refreshRates = listOf(50f, 59.94f, 60f, 23.976f),
        hardwareVideo = listOf("H.264", "HEVC", "AV1"), passthrough = listOf("Dolby Digital"), freeStorageMb = 20_000, pictureInPicture = true,
    )

    @Test fun `a capable TV keeps the defaults`() {
        val advice = DeviceSetup.advise(bigTv, com.magstrem.core.model.AppSettings())
        assertThat(advice.changes).isEmpty()
        assertThat(advice.recommended).isEqualTo(com.magstrem.core.model.AppSettings())
        assertThat(advice.findings.map { it.title }).containsAtLeast("Memory", "Display", "Video decoders", "Sound output", "Free storage")
    }

    @Test fun `a small stick gets lighter settings, each with a reason, and undo restores them`() {
        val before = com.magstrem.core.model.AppSettings(
            bufferProfile = com.magstrem.core.model.BufferProfile.STABLE, posterDepth = true, timeshiftMinutes = 60,
        )
        val stick = bigTv.copy(ramMb = 1_000, lowRam = true, refreshRates = listOf(60f), freeStorageMb = 900, hdrTypes = emptyList())
        val advice = DeviceSetup.advise(stick, before)
        val r = advice.recommended
        assertThat(r.bufferProfile).isEqualTo(com.magstrem.core.model.BufferProfile.BALANCED)
        assertThat(r.livePreviews).isFalse()
        assertThat(r.posterDepth).isFalse()
        assertThat(r.frameRateMode).isEqualTo(com.magstrem.core.model.FrameRateMode.OFF) // one refresh rate: nothing to match
        assertThat(r.frameRateModeVod).isEqualTo(com.magstrem.core.model.FrameRateMode.OFF) // for films as for live TV
        assertThat(r.vodDiskCache).isFalse()
        assertThat(r.timeshiftMinutes).isEqualTo(15)
        assertThat(advice.changes).hasSize(6)
        assertThat(advice.changes.all { it.why.isNotBlank() && it.from != it.to }).isTrue()
        // Settings the setup does not own are never touched, and undo brings the old values back.
        assertThat(r.copy(bufferProfile = before.bufferProfile, livePreviews = true, posterDepth = true, frameRateMode = before.frameRateMode, frameRateModeVod = before.frameRateModeVod, vodDiskCache = true, timeshiftMinutes = 60)).isEqualTo(before)
        assertThat(DeviceSetup.restore(r, DeviceSetup.snapshot(before))).isEqualTo(before)
    }

    @Test fun `frame-rate matching is suggested only where the display can switch`() {
        val off = com.magstrem.core.model.AppSettings(frameRateMode = com.magstrem.core.model.FrameRateMode.OFF)
        assertThat(DeviceSetup.advise(bigTv, off).recommended.frameRateMode).isEqualTo(com.magstrem.core.model.FrameRateMode.SEAMLESS)
        // Before Android 11 there is no switch without a black flash: left off, the viewer can still choose Always.
        assertThat(DeviceSetup.advise(bigTv.copy(apiLevel = 28), off).recommended.frameRateMode).isEqualTo(com.magstrem.core.model.FrameRateMode.OFF)
    }
}
