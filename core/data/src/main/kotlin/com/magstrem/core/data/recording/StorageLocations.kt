package com.magstrem.core.data.recording

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.magstrem.core.model.StorageLocation
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Enumerates writable storage: internal app storage plus any mounted USB/SD app-specific directories. */
@Singleton
class StorageLocations @Inject constructor(@param:ApplicationContext private val context: Context) {

    fun available(): List<StorageLocation> {
        val out = ArrayList<StorageLocation>()
        out += describe("internal", "Internal storage", File(context.filesDir, "recordings"), removable = false)
        ContextCompat.getExternalFilesDirs(context, null).filterNotNull().forEachIndexed { i, dir ->
            val removable = runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(i > 0)
            if (i == 0 && !removable) return@forEachIndexed // primary shared storage is the same device as internal
            if (!Environment.MEDIA_MOUNTED.equals(runCatching { Environment.getExternalStorageState(dir) }.getOrNull())) return@forEachIndexed
            out += describe("ext$i", if (removable) "USB / SD card ${i}" else "External storage", File(dir, "recordings"), removable)
        }
        return out
    }

    fun byId(id: String?): StorageLocation = available().firstOrNull { it.id == id } ?: available().first()

    /** Timeshift uses the cache directory (purgeable, never backed up). */
    fun timeshiftDir(): File = File(context.cacheDir, "timeshift")

    private fun describe(id: String, label: String, dir: File, removable: Boolean): StorageLocation {
        dir.mkdirs()
        val stat = runCatching { StatFs(dir.absolutePath) }.getOrNull()
        return StorageLocation(id, label, dir.absolutePath, stat?.availableBytes ?: 0, stat?.totalBytes ?: 0, removable)
    }
}
