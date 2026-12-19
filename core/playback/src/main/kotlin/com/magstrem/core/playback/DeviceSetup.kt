package com.magstrem.core.playback

import com.magstrem.core.model.AppSettings
import com.magstrem.core.model.BufferProfile
import com.magstrem.core.model.FrameRateMode
import com.magstrem.core.model.metaLine

/** What the TV reports about itself, gathered once for "Set up for this TV". Nothing here is measured. */
data class DeviceFacts(
    val ramMb: Int,
    /** Android's own "low memory device" flag. */
    val lowRam: Boolean,
    val apiLevel: Int,
    /** HDR formats the display reports ("HDR10", "Dolby Vision"). */
    val hdrTypes: List<String>,
    /** Refresh rates the display offers at any resolution, Hz. */
    val refreshRates: List<Float>,
    /** Video formats with a hardware decoder ("HEVC", "AV1"). */
    val hardwareVideo: List<String>,
    /** Sound formats the current output accepts untouched. */
    val passthrough: List<String>,
    /** Free space where the app keeps its caches, MB; null when unknown. */
    val freeStorageMb: Long?,
    val pictureInPicture: Boolean,
)

/** One setting the setup would change, with the reason in plain words. */
data class SetupChange(val setting: String, val from: String, val to: String, val why: String)

/** One thing found on the TV, whether or not it leads to a change. */
data class SetupFinding(val title: String, val detail: String)

data class SetupAdvice(val findings: List<SetupFinding>, val changes: List<SetupChange>, val recommended: AppSettings)

/**
 * Suggests settings from what the TV reports. These are rules of thumb, not measurements: small memory means
 * smaller buffers and no second (preview) player; a display with one refresh rate has nothing to match; little
 * free storage means no disk cache or long timeshift. The viewer sees every change and its reason before
 * anything is applied, and can undo it.
 */
object DeviceSetup {
    const val SMALL_RAM_MB = 1_800
    const val LOW_STORAGE_MB = 2_048L

    /** The settings this feature may touch; [snapshot] and [restore] use the same list for undo. */
    fun snapshot(s: AppSettings): Map<String, String> = mapOf(
        "bufferProfile" to s.bufferProfile.name,
        "frameRateMode" to s.frameRateMode.name,
        "frameRateModeVod" to s.frameRateModeVod.name,
        "livePreviews" to s.livePreviews.toString(),
        "posterDepth" to s.posterDepth.toString(),
        "vodDiskCache" to s.vodDiskCache.toString(),
        "timeshiftMinutes" to s.timeshiftMinutes.toString(),
    )

    fun restore(current: AppSettings, saved: Map<String, String>): AppSettings = current.copy(
        bufferProfile = saved["bufferProfile"]?.let { n -> BufferProfile.entries.firstOrNull { it.name == n } } ?: current.bufferProfile,
        frameRateMode = saved["frameRateMode"]?.let { n -> FrameRateMode.entries.firstOrNull { it.name == n } } ?: current.frameRateMode,
        frameRateModeVod = saved["frameRateModeVod"]?.let { n -> FrameRateMode.entries.firstOrNull { it.name == n } } ?: current.frameRateModeVod,
        livePreviews = saved["livePreviews"]?.toBooleanStrictOrNull() ?: current.livePreviews,
        posterDepth = saved["posterDepth"]?.toBooleanStrictOrNull() ?: current.posterDepth,
        vodDiskCache = saved["vodDiskCache"]?.toBooleanStrictOrNull() ?: current.vodDiskCache,
        timeshiftMinutes = saved["timeshiftMinutes"]?.toIntOrNull() ?: current.timeshiftMinutes,
    )

    fun advise(f: DeviceFacts, current: AppSettings): SetupAdvice {
        var s = current
        val changes = ArrayList<SetupChange>()
        val findings = ArrayList<SetupFinding>()
        val small = f.lowRam || f.ramMb in 1 until SMALL_RAM_MB

        // Memory
        findings += SetupFinding(
            "Memory", if (f.ramMb > 0) "%.1f GB".format(java.util.Locale.ROOT, f.ramMb / 1024.0) + (if (small) ", on the small side for 4K streams" else "") else "Not reported",
        )
        if (small) {
            if (s.bufferProfile == BufferProfile.STABLE) {
                changes += SetupChange("Buffer profile", "Stable", "Balanced", "A minute of high-bitrate video in memory is a lot for this TV.")
                s = s.copy(bufferProfile = BufferProfile.BALANCED)
            }
            if (s.livePreviews) {
                changes += SetupChange("Live previews", "On", "Off", "A preview is a second video player; with little memory it slows the menus down.")
                s = s.copy(livePreviews = false)
            }
            if (s.posterDepth) {
                changes += SetupChange("Poster depth effect", "On", "Off", "Keeps scrolling smooth.")
                s = s.copy(posterDepth = false)
            }
        }

        // Display
        val rates = f.refreshRates.map { Math.round(it) }.distinct().sorted()
        findings += SetupFinding(
            "Display",
            listOfNotNull(
                f.hdrTypes.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "No HDR reported",
                rates.takeIf { it.isNotEmpty() }?.joinToString(" / ", postfix = " Hz"),
            ).metaLine(),
        )
        when {
            rates.size <= 1 && (s.frameRateMode != FrameRateMode.OFF || s.frameRateModeVod != FrameRateMode.OFF) -> {
                changes += SetupChange("Match frame rate", (if (s.frameRateMode != FrameRateMode.OFF) s.frameRateMode else s.frameRateModeVod).label, "Off", "This output offers one refresh rate, so there is nothing to switch to.")
                s = s.copy(frameRateMode = FrameRateMode.OFF, frameRateModeVod = FrameRateMode.OFF)
            }
            rates.size > 1 && f.apiLevel >= 30 && (s.frameRateMode == FrameRateMode.OFF || s.frameRateModeVod == FrameRateMode.OFF) -> {
                changes += SetupChange("Match frame rate", "Off", "Seamless only", "The display offers ${rates.joinToString(" / ")} Hz; matching removes judder when it can switch without a black flash.")
                fun on(m: FrameRateMode) = if (m == FrameRateMode.OFF) FrameRateMode.SEAMLESS else m
                s = s.copy(frameRateMode = on(s.frameRateMode), frameRateModeVod = on(s.frameRateModeVod))
            }
        }

        // Decoders and sound: findings only, the player already adapts to these on its own.
        findings += SetupFinding("Video decoders", f.hardwareVideo.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "No hardware decoders reported (software decoding only)")
        findings += SetupFinding(
            "Sound output",
            if (f.passthrough.isEmpty()) "Decoded sound only (no Dolby or DTS pass-through reported)" else "Passes on: " + f.passthrough.joinToString(", "),
        )

        // Storage
        f.freeStorageMb?.let { free ->
            findings += SetupFinding("Free storage", if (free >= 1024) "%.1f GB".format(java.util.Locale.ROOT, free / 1024.0) else "$free MB")
            if (free < LOW_STORAGE_MB) {
                if (s.vodDiskCache) {
                    changes += SetupChange("Keep streamed films on disk", "On", "Off", "Less than 2 GB is free.")
                    s = s.copy(vodDiskCache = false)
                }
                if (s.timeshiftMinutes > 15) {
                    changes += SetupChange("Timeshift", "${s.timeshiftMinutes} min", "15 min", "A long pause buffer needs more free space than this TV has.")
                    s = s.copy(timeshiftMinutes = 15)
                }
            }
        }
        findings += SetupFinding("Picture-in-picture", if (f.pictureInPicture) "Offered by this TV (turn it on in Settings if you want it)" else "Not offered by this TV")
        return SetupAdvice(findings, changes, s)
    }
}
