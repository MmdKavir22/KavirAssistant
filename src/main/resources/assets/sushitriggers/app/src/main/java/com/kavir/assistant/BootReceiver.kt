package com.kavir.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        if (!prefs.serviceEnabled) return
        // Android 12+ (and 14+ for microphone) blocks starting this service from a boot receiver.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            try {
                KavirService.start(context, KavirService.ACTION_START)
                return
            } catch (e: Exception) {
                Log.w("BootReceiver", "Direct start failed, posting notification", e)
            }
        }
        Notifications.bootResume(context)
    }
}
