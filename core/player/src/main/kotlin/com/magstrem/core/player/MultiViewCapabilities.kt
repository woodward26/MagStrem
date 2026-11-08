package com.magstrem.core.player

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.os.PowerManager
import com.magstrem.core.playback.DeviceProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Reads the device facts the MultiView planner needs (decoders, memory, CPU, thermal state). */
class MultiViewCapabilities @Inject constructor(@param:ApplicationContext private val context: Context) {

    fun read(throughputKbps: Long?, connectionLimit: Int?): DeviceProfile {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && isHardware(it) }
        fun instances(mime: String) = codecs.filter { c -> c.supportedTypes.any { it.equals(mime, true) } }
            .maxOfOrNull { runCatching { it.getCapabilitiesForType(mime).maxSupportedInstances }.getOrDefault(1) } ?: 0
        val maxHeight = codecs.filter { c -> c.supportedTypes.any { it.equals("video/avc", true) || it.equals("video/hevc", true) } }
            .maxOfOrNull { c ->
                c.supportedTypes.filter { it.startsWith("video/") }.maxOfOrNull { t ->
                    runCatching { c.getCapabilitiesForType(t).videoCapabilities?.supportedHeights?.upper ?: 1080 }.getOrDefault(1080)
                } ?: 1080
            } ?: 1080
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(PowerManager::class.java)?.currentThermalStatus?.let { it >= PowerManager.THERMAL_STATUS_MODERATE } ?: false
        } else false
        return DeviceProfile(
            hwAvcInstances = instances("video/avc"), hwHevcInstances = instances("video/hevc"),
            memoryClassMb = am.memoryClass, totalRamMb = mem.totalMem / (1024 * 1024), isLowRamDevice = am.isLowRamDevice,
            cpuCores = Runtime.getRuntime().availableProcessors(), maxDecodeHeight = maxHeight,
            throughputKbps = throughputKbps, connectionLimit = connectionLimit, thermalThrottling = thermal,
        )
    }

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
}
