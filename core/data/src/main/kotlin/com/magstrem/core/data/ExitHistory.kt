package com.magstrem.core.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One time the app's process ended, as Android recorded it: when, why (a fixed reason code, put in words here),
 * whether it was on screen, and how much memory it held. The system's free-text description is never read, so
 * nothing a source or a stream put into an error message can reach the Diagnostics screen or a support report.
 */
data class AppExit(val atMs: Long, val reason: Int, val onScreen: Boolean, val pssKb: Long?) {
    /** "19 Dec 21:04" to "Closed by Android to free memory (in the background, 312 MB)". */
    fun line(zone: ZoneId = ZoneId.systemDefault()): Pair<String, String> {
        val time = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.UK).withZone(zone).format(Instant.ofEpochMilli(atMs))
        val facts = listOfNotNull(if (onScreen) "on screen" else "in the background", pssKb?.let { "%.0f MB".format(Locale.US, it / 1024.0) })
        return time to "${ExitReasons.label(reason)} (${facts.joinToString(", ")})"
    }
}

/** Android's exit reason codes (ApplicationExitInfo.REASON_*), in the viewer's words. */
object ExitReasons {
    fun label(reason: Int): String = when (reason) {
        1 -> "Closed itself (Exit, or to install an update)"
        2 -> "Stopped by the system"
        3 -> "Closed by Android to free memory"
        4 -> "Crashed (app error)"
        5 -> "Crashed (in a decoder or other native code)"
        6 -> "Stopped responding"
        7 -> "Could not start"
        8 -> "Restarted after a permission change"
        9 -> "Stopped for using too much memory or power"
        10 -> "Stopped from the TV's app settings (Force stop)"
        11 -> "Stopped by the user"
        12 -> "Stopped because a service it uses ended"
        13 -> "Ended for another system reason"
        14 -> "Frozen by the system"
        15 -> "Closed after the app was disabled or its data cleared"
        16 -> "Closed for an app update"
        else -> "Ended (reason not given)"
    }
}

/** How the app ended the last few times (Android 11 and later record this; earlier versions do not). */
@Singleton
class ExitHistory @Inject constructor(@param:ApplicationContext private val context: Context) {
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Newest first; empty before Android 11 or when nothing was recorded. */
    fun recent(max: Int = 5): List<AppExit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, max) }.getOrDefault(emptyList()).map {
            AppExit(it.timestamp, it.reason, it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE, it.pss.takeIf { p -> p > 0 })
        }
    }
}
