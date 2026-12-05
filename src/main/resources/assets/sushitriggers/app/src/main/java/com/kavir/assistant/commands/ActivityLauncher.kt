package com.kavir.assistant.commands

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.kavir.assistant.Notifications
import com.kavir.assistant.ServiceBus

/**
 * Android blocks starting activities from the background. We start directly when our UI is visible or
 * the "display over other apps" permission is granted; otherwise we post a tap-to-continue notification.
 * Returns true when the activity was started directly.
 */
object ActivityLauncher {
    fun launch(ctx: Context, intent: Intent, label: String, fallback: Intent? = null): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fallback?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ServiceBus.appVisible || Settings.canDrawOverlays(ctx)) {
            try {
                ctx.startActivity(intent)
                return true
            } catch (_: Exception) {
                if (fallback != null) {
                    try {
                        ctx.startActivity(fallback)
                        return true
                    } catch (_: Exception) {
                    }
                }
            }
        }
        Notifications.tapToOpen(ctx, intent, label)
        return false
    }
}
