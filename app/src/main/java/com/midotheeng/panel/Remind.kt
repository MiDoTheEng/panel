package com.midotheeng.panel

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

/**
 * Battery: nothing runs in the background. The only scheduled work is one inexact
 * alarm a day (if the reminder is on); payout alerts fire the moment you log a survey.
 */
object Remind {
    private const val CH_DAILY = "daily"
    private const val CH_PAYOUT = "payout"

    private fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_DAILY, "Daily reminder", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_PAYOUT, "Ready to cash out", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(ctx: Context) {
        Store.load(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, DailyAlarm::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(pi)
        val r = Store.reminder.value
        if (!r.enabled) return
        val at = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, r.hour); set(Calendar.MINUTE, r.minute)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000) add(Calendar.DAY_OF_YEAR, 1)
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.timeInMillis, pi)
    }

    fun daily(ctx: Context) {
        Store.load(ctx)
        channels(ctx)
        val shown = Store.platforms.value.filterNot { it.hidden }
        val ready = shown.filter { it.ready }
        val text = if (ready.isNotEmpty()) "Ready to cash out: " + ready.joinToString(", ") { it.name }
        else "Check your platforms for new surveys"
        val n = NotificationCompat.Builder(ctx, CH_DAILY)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Survey time")
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(1, n) }
    }

    fun payoutReady(ctx: Context, pl: Platform) {
        channels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_PAYOUT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("${pl.name} is ready to cash out")
            .setContentText("Your balance passed the payout minimum — cash out before you forget")
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(pl.id.hashCode(), n) }
    }
}

class DailyAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Remind.daily(ctx)
        Remind.schedule(ctx) // tomorrow
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = Remind.schedule(ctx)
}
