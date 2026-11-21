package com.magstrem.core.data.recording

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.magstrem.core.data.R
import com.magstrem.core.data.recording.RecordingEngine.Companion.toPlanned
import com.magstrem.core.database.RecordingDao
import com.magstrem.data.recording.RecordingPlanner
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wakes the app for recordings.
 *
 * Android only lets an app start a foreground service from the background in a few cases; an exact alarm
 * (`setExactAndAllowWhileIdle`, which needs the "Alarms & reminders" special access on Android 12+) is one
 * of them. Without that access the alarm is inexact and Android may refuse the service start: the user is
 * told with a notification, and the app starts any due recording the next time it is opened.
 */
@Singleton
class RecordingScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: RecordingDao,
    private val taps: TapRegistry,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    /**
     * Re-arms the wake-up alarm for the next start/stop and starts the service now if something is due.
     * [fromBackground]: a boot or package-replaced broadcast may not start a dataSync service directly
     * (Android 15), so it schedules an alarm a few seconds out instead.
     */
    suspend fun sync(fromBackground: Boolean = false, now: Long = System.currentTimeMillis()) {
        finishOrphanTaps()
        val planned = dao.pending().map { it.toPlanned() }
        val dueNow = RecordingPlanner.due(planned, now).isNotEmpty()
        if (dueNow && !fromBackground && startService()) {
            arm(RecordingPlanner.nextWake(planned, now))
        } else {
            arm(if (dueNow) now + 3_000 else RecordingPlanner.nextWake(planned, now))
        }
    }

    /**
     * A recording from the player's connection that no player in this process writes: the app stopped while it ran.
     * It keeps what reached the file and is marked interrupted.
     */
    private suspend fun finishOrphanTaps() {
        for (row in dao.tapping()) {
            if (row.id in taps) continue
            val state = if (row.bytes > 0) com.magstrem.core.model.RecordingState.COMPLETED else com.magstrem.core.model.RecordingState.FAILED
            dao.update(row.copy(state = state.name, error = RecordingRepository.INTERRUPTED))
        }
    }

    /** Arms the alarm for [at], or cancels it when null. */
    fun arm(at: Long?) {
        val pi = alarmIntent()
        if (at == null) {
            alarms.cancel(pi)
            return
        }
        if (canScheduleExact()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Returns false if Android refused to start the foreground service from the current state. */
    fun startService(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
        true
    } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException extends it
        Log.w(TAG, "recording service start refused: ${e.javaClass.simpleName}")
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "recording service start refused: ${e.javaClass.simpleName}")
        false
    }

    internal fun notifyStartRefused() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        val launch = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle("A recording could not start")
            .setContentText("Android blocked the background start. Open MagStrem, or allow Alarms & reminders for it.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .apply { launch?.let { setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)) } }
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFY_REFUSED, n)
    }

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, RecordingAlarmReceiver::class.java).setAction(ACTION_WAKE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "MagDvr"
        const val ACTION_WAKE = "com.magstrem.action.RECORDING_WAKE"
        const val CHANNEL_ID = "recordings"
        private const val NOTIFY_REFUSED = 0x5EC0

        fun ensureChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Recordings", NotificationManager.IMPORTANCE_LOW))
        }
    }
}

/** Exact-alarm wake-up: starts the recording service (allowed from an exact alarm on Android 12+). */
@AndroidEntryPoint
class RecordingAlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: RecordingScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (!scheduler.startService()) {
            val pending = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    scheduler.notifyStartRefused()
                    // Try again in a minute; a later window (e.g. the user opening the app) may succeed.
                    scheduler.arm(System.currentTimeMillis() + 60_000)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

/** Alarms do not survive a reboot or an app update: re-arm them. */
@AndroidEntryPoint
class RecordingBootReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: RecordingScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                scheduler.sync(fromBackground = true)
            } finally {
                pending.finish()
            }
        }
    }
}
