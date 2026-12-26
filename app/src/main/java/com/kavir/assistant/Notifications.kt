package com.kavir.assistant

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kavir.assistant.ui.MainActivity
import kotlin.math.abs

object Notifications {
    const val CH_SERVICE = "kavir_service"
    const val CH_ACTION = "kavir_action"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH_SERVICE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_SERVICE, ctx.getString(R.string.ch_service), NotificationManager.IMPORTANCE_LOW)
            )
        }
        if (nm.getNotificationChannel(CH_ACTION) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ACTION, ctx.getString(R.string.ch_action), NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    /** Used when Android blocks starting an activity from the background: the user taps to continue. */
    fun tapToOpen(ctx: Context, intent: Intent, label: String) {
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, abs(label.hashCode() % 1000), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH_ACTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.getString(R.string.tap_to_open, label))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(100 + abs(label.hashCode() % 1000), n)
    }

    /** Questions saved while offline have now been answered. */
    fun answersArrived(ctx: Context, count: Int) {
        ensureChannels(ctx)
        val open = Intent(ctx, com.kavir.assistant.ui.ChatActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 11, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH_ACTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.getString(R.string.answers_arrived, count))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(11, n)
    }

    fun updateAvailable(ctx: Context, name: String) {
        ensureChannels(ctx)
        val open = Intent(ctx, com.kavir.assistant.ui.UpdateActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 9, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH_ACTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.getString(R.string.update_notification, name))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(9, n)
    }

    /** After reboot Android 12+ forbids starting a microphone service from the background. */
    fun bootResume(ctx: Context) {
        ensureChannels(ctx)
        val open = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_AUTOSTART, true)
        val pi = PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH_ACTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.boot_title))
            .setContentText(ctx.getString(R.string.boot_text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(7, n)
    }
}
