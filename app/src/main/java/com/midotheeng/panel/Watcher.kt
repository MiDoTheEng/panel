package com.midotheeng.panel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Spots new-survey notifications from the platforms' own apps and from emails they send,
 * puts a "new survey" mark on the platform, and (for emails) posts one clear alert that
 * opens the platform straight away.
 *
 * Battery: Android only wakes this when a notification is posted — no polling, no network.
 */
class Watcher : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || sbn.isOngoing) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val fromEmail = pkg in EMAIL_APPS
        Store.load(this)
        val platforms = Store.platforms.value
        val hit = if (fromEmail) {
            val ex = n.extras
            val text = listOfNotNull(
                ex.getCharSequence(Notification.EXTRA_TITLE),
                ex.getCharSequence(Notification.EXTRA_TEXT),
                ex.getCharSequence(Notification.EXTRA_BIG_TEXT),
                ex.getCharSequence(Notification.EXTRA_SUB_TEXT),
            ).joinToString(" ").lowercase()
            platforms.firstOrNull { pl -> pl.keywords.any { it in text } }
        } else {
            val p = pkg.lowercase()
            platforms.firstOrNull { pl -> pl.keywords.any { it.replace(" ", "") in p } }
        } ?: return

        // One mark per burst: several emails/notifications in 10 minutes count as one.
        val fresh = System.currentTimeMillis() - hit.newAt > 10 * 60_000
        Store.markNew(this, hit.id)
        if (fromEmail && fresh) alert(this, hit)
    }

    companion object {
        private const val CHANNEL = "new_survey"

        val EMAIL_APPS = setOf(
            "com.google.android.gm",
            "com.microsoft.office.outlook",
            "com.samsung.android.email.provider",
            "com.yahoo.mobile.client.android.mail",
            "ch.protonmail.android",
            "com.huawei.email",
        )

        fun isEnabled(ctx: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

        fun component(ctx: Context) = ComponentName(ctx, Watcher::class.java)

        private fun alert(ctx: Context, pl: Platform) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "استبيان جديد", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(
                ctx, pl.id.hashCode(),
                Intent(ctx, OpenPlatform::class.java).putExtra("id", pl.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val b = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("استبيان جديد على ${pl.name}")
                .setContentText("اضغط تفتح ${pl.name} على طول — الاستبيانات بتخلص بسرعة")
                .setContentIntent(open)
                .setAutoCancel(true)
            runCatching { NotificationManagerCompat.from(ctx).notify(1000 + (pl.id.hashCode() and 0xFFFF), b.build()) }
        }
    }
}

/** Invisible: clears the "new" mark and opens the platform's app or site, then closes. */
class OpenPlatform : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(this)
        val pl = intent.getStringExtra("id")?.let { Store.platform(it) }
        if (pl != null) {
            Store.clearNew(this, pl.id)
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(pl.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }
}
