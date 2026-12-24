package com.xcalt.drycabinet

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Asks the cabinet every 15 minutes while the phone is on the home WiFi. */
class AlertWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val cab = Cabinet(applicationContext)
        if (!cab.paired || !cab.onWifi) return Result.success()
        val s = runCatching { cab.state() }.getOrNull()
            ?: runCatching { if (cab.find()) cab.state() else null }.getOrNull()
            ?: return Result.success()
        Alerts.show(applicationContext, s)
        return Result.success()
    }
}

object Alerts {
    private const val CHANNEL = "humidity"
    private const val WORK = "alerts"

    fun allowed(ctx: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun enabled(ctx: Context) = ctx.getSharedPreferences("alerts", 0).getBoolean("on", false)
    fun enable(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences("alerts", 0).edit().putBoolean("on", on).apply()
        val wm = WorkManager.getInstance(ctx)
        if (on) wm.enqueueUniquePeriodicWork(
            WORK, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
        ) else wm.cancelUniqueWork(WORK)
    }

    fun title(s: State) = when {
        s.lost -> "No reading"
        s.high -> "Too humid"
        s.low -> "Too dry"
        else -> null
    }
    fun text(s: State) = when {
        s.lost -> "The cabinet cannot read its humidity. Check the connection."
        s.high -> "Humidity is ${"%.1f".format(s.rh ?: 0f)} %. Check that the door is closed."
        else -> "Humidity is ${"%.1f".format(s.rh ?: 0f)} %, lower than your limit."
    }

    /** Notifies once per problem, and clears the notification when it is over. */
    fun show(ctx: Context, s: State) {
        val p = ctx.getSharedPreferences("alerts", 0)
        val title = title(s)
        if (title == p.getString("last", null)) return
        p.edit().putString("last", title).apply()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (title == null) { nm.cancel(1); return }
        if (!allowed(ctx)) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Humidity alerts", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_drop).setContentTitle(title)
            .setContentText(text(s)).setStyle(NotificationCompat.BigTextStyle().bigText(text(s)))
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
