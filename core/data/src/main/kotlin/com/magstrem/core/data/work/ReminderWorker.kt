package com.magstrem.core.data.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.magstrem.core.data.R
import com.magstrem.core.data.ReminderRepository
import com.magstrem.core.model.Reminder
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.DateFormat
import java.util.Date

@HiltWorker
class ReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val reminders: ReminderRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val reminder = reminders.fire(inputData.getLong(KEY_ID, -1)) ?: return Result.success()
        notify(applicationContext, reminder)
        reminders.pruneEnded()
        return Result.success()
    }

    companion object {
        const val KEY_ID = "reminderId"
        const val EXTRA_PLAYLIST_ID = "com.magstrem.extra.PLAYLIST_ID"
        const val EXTRA_REMOTE_ID = "com.magstrem.extra.REMOTE_ID"
        private const val CHANNEL_ID = "reminders"

        /** Launches the app's TV entry point with the channel to tune; the activity resolves it. */
        fun watchIntent(context: Context, reminder: Reminder): Intent? =
            (context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)
                ?: context.packageManager.getLaunchIntentForPackage(context.packageName))
                ?.putExtra(EXTRA_PLAYLIST_ID, reminder.playlistId)
                ?.putExtra(EXTRA_REMOTE_ID, reminder.remoteId)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        private fun notify(context: Context, r: Reminder) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return // in-app banner still fires via ReminderRepository.alerts
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Programme reminders", NotificationManager.IMPORTANCE_HIGH))
            val intent = watchIntent(context, r) ?: return
            val pending = PendingIntent.getActivity(context, r.id.toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.startMillis))
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(r.title)
                .setContentText("${r.channelName} · starts $time")
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .addAction(0, "Watch", pending)
                .build()
            NotificationManagerCompat.from(context).notify(r.id.toInt(), n)
        }
    }
}
