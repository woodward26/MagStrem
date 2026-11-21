package com.magstrem.core.data

import android.content.Context
import android.os.Debug
import com.magstrem.core.common.MemoryManager
import com.magstrem.core.common.TrimLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One reading of where the app's memory is, measured on the spot (nothing estimated). RAM and disk are kept apart:
 * the image disk cache and the database are storage, not memory. Values the platform does not report are null.
 */
data class MemorySnapshot(
    val javaHeapUsedBytes: Long,
    val javaHeapMaxBytes: Long,
    val nativeHeapBytes: Long,
    /** Proportional set size of the process (Debug.MemoryInfo), the closest single figure to "RAM used". */
    val totalPssKb: Int?,
    /** Graphics memory as the platform reports it (`summary.graphics`), when it does. */
    val graphicsKb: Int?,
    val imageMemoryBytes: Long?,
    val imageMemoryMaxBytes: Long?,
    val imageDiskBytes: Long?,
    val databaseBytes: Long,
    val activePlayers: Int,
    val pressure: TrimLevel?,
    val trims: Int,
) {
    /** The panel's lines: label to value. */
    fun lines(): List<Pair<String, String>> = listOf(
        "Java heap" to "${mb(javaHeapUsedBytes)} of ${mb(javaHeapMaxBytes)}",
        "Native heap" to mb(nativeHeapBytes),
        "Total PSS" to (totalPssKb?.let { mb(it * 1024L) } ?: "not reported"),
        "Graphics" to (graphicsKb?.let { mb(it * 1024L) } ?: "not reported"),
        "Image memory cache" to (imageMemoryBytes?.let { "${mb(it)} of ${mb(imageMemoryMaxBytes ?: 0)}" } ?: "off"),
        "Image disk cache (storage)" to (imageDiskBytes?.let(::mb) ?: "off"),
        "Database (storage)" to mb(databaseBytes),
        "Active players" to activePlayers.toString(),
        "Memory pressure" to (pressure?.let { "${it.name.lowercase().replace('_', ' ')} (asked $trims time${if (trims == 1) "" else "s"})" } ?: "normal (never asked)"),
    )

    companion object {
        fun mb(bytes: Long): String = "%.1f MB".format(bytes / 1_048_576.0)
    }
}

@Singleton
class MemoryDiagnostics @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val memory: MemoryManager,
) {
    /** Reads the process now. Image cache figures and the player count come from the caller (UI layer owns them). */
    fun snapshot(imageMemory: Pair<Long, Long>?, imageDisk: Long?, activePlayers: Int): MemorySnapshot {
        val rt = Runtime.getRuntime()
        val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val db = listOf("magstrem.db", "magstrem.db-wal", "magstrem.db-shm").sumOf { context.getDatabasePath(it).takeIf { f -> f.exists() }?.length() ?: 0L }
        return MemorySnapshot(
            javaHeapUsedBytes = rt.totalMemory() - rt.freeMemory(), javaHeapMaxBytes = rt.maxMemory(),
            nativeHeapBytes = Debug.getNativeHeapAllocatedSize(),
            totalPssKb = info.totalPss.takeIf { it > 0 },
            graphicsKb = info.getMemoryStat("summary.graphics")?.toIntOrNull(),
            imageMemoryBytes = imageMemory?.first, imageMemoryMaxBytes = imageMemory?.second, imageDiskBytes = imageDisk,
            databaseBytes = db, activePlayers = activePlayers,
            pressure = memory.lastLevel.value, trims = memory.trims,
        )
    }

    /** Frees what the app can rebuild, as Android would ask in the background (players and the database stay). */
    fun freeNow() = memory.trim(TrimLevel.BACKGROUND)
}
