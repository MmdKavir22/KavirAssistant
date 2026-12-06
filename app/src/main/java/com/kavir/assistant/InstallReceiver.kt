package com.kavir.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import androidx.core.content.IntentCompat

/** Receives the result of the update installation. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(confirm) } catch (_: Exception) {}
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                val text = if (msg.contains("INCOMPATIBLE", ignoreCase = true) || msg.contains("signature", ignoreCase = true)) {
                    context.getString(R.string.update_conflict)
                } else {
                    context.getString(R.string.update_install_failed)
                }
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        const val ACTION = "com.kavir.assistant.INSTALL_RESULT"
    }
}
