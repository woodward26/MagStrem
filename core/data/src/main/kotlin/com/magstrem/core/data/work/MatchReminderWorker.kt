package com.magstrem.core.data.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.magstrem.core.data.R
import com.magstrem.core.data.sports.SportsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.DateFormat
import java.util.Date

@HiltWorker
class MatchReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sports: SportsRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val r = sports.reminderById(inputData.getLong(KEY_ID, -1)) ?: return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()
        val ctx = applicationContext
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Match reminders", NotificationManager.IMPORTANCE_HIGH))
        val intent = (ctx.packageManager.getLeanbackLaunchIntentForPackage(ctx.packageName) ?: ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
            ?.putExtra(EXTRA_FIXTURE_ID, r.fixtureId) ?: return Result.success()
        val pending = PendingIntent.getActivity(ctx, (r.id + 100_000).toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle(r.title)
            .setContentText("${r.league} · kick-off ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.startMillis))}")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(ctx).notify((r.id + 100_000).toInt(), n)
        return Result.success()
    }

    companion object {
        const val KEY_ID = "matchReminderId"
        const val EXTRA_FIXTURE_ID = "com.magstrem.extra.FIXTURE_ID"
        private const val CHANNEL = "match_reminders"
    }
}
