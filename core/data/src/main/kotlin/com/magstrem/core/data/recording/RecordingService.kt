package com.magstrem.core.data.recording

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.magstrem.core.data.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

/**
 * Foreground service (type dataSync) that hosts [RecordingEngine] while anything is recording or about to.
 * It stops itself and re-arms the alarm once nothing is due within a minute.
 *
 * Android 15 limits dataSync services to 6 hours per 24 h; [onTimeout] closes the files cleanly when that
 * limit is hit, so long or back-to-back recordings can end early on Android 15+ devices.
 */
@AndroidEntryPoint
class RecordingService : Service() {
    @Inject lateinit var engine: RecordingEngine
    @Inject lateinit var scheduler: RecordingScheduler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        RecordingScheduler.ensureChannel(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_NOT_STICKY // the alarm, not the system, restarts us
    }

    private suspend fun run() {
        var shown = -1
        var armedAt = 0L
        while (true) {
            val next = engine.tick(scope)
            val count = engine.active.value.size
            // Keep the watchdog alarm a couple of minutes ahead while recording, so a stopped process comes back.
            if (count > 0 && System.currentTimeMillis() - armedAt >= 60_000) { scheduler.arm(next); armedAt = System.currentTimeMillis() }
            if (count != shown) {
                shown = count
                // Updating the text needs the notification permission on Android 13+; the service runs either way.
                if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification(count)) }
                }
            }
            val now = System.currentTimeMillis()
            if (count == 0 && (next == null || next - now > IDLE_GRACE_MS)) break
            delay(((next ?: (now + TICK_MS)) - now).coerceIn(1_000, TICK_MS))
        }
        scheduler.sync(fromBackground = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Must stop within a few seconds or Android crashes the app.
        // Runs on the main thread: bounded so a slow disk cannot turn the stop into an ANR.
        runBlocking { kotlinx.coroutines.withTimeoutOrNull(3_000) { engine.stopAll("Stopped by Android's background time limit (6 hours a day)") } }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(active: Int): Notification = NotificationCompat.Builder(this, RecordingScheduler.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_record)
        .setContentTitle(if (active == 0) "Preparing recording" else if (active == 1) "Recording 1 programme" else "Recording $active programmes")
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    private companion object {
        const val NOTIFICATION_ID = 0x5EC1
        const val TICK_MS = 5_000L
        const val IDLE_GRACE_MS = 60_000L
    }
}
