package com.kavir.assistant.commands

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.app.NotificationManager
import android.provider.AlarmClock
import android.view.KeyEvent

class SystemActions(private val ctx: Context) {
    private val camera = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    /** Returns true if the torch was switched, false if unavailable. */
    fun torch(on: Boolean): Boolean {
        return try {
            val id = camera.cameraIdList.firstOrNull { cid ->
                val c = camera.getCameraCharacteristics(cid)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return false
            camera.setTorchMode(id, on)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun changeVolume(up: Boolean) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        repeat(2) {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
        }
    }

    fun alarmIntent(hour: Int, minute: Int, message: String? = null): Intent =
        Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .apply { if (message != null) putExtra(AlarmClock.EXTRA_MESSAGE, message) }

    fun timerIntent(seconds: Int, message: String? = null): Intent =
        Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .apply { if (message != null) putExtra(AlarmClock.EXTRA_MESSAGE, message) }

    /** Sends a media key (play, pause, next, ...) to whatever player is active. */
    fun mediaKey(code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun isMusicActive(): Boolean = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive

    private val nm: NotificationManager
        get() = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun hasPolicyAccess(): Boolean = nm.isNotificationPolicyAccessGranted

    /** Silent mode needs Do Not Disturb access; vibrate and normal do not. */
    fun setRinger(mode: Int): Boolean {
        if (mode == AudioManager.RINGER_MODE_SILENT && !hasPolicyAccess()) return false
        return try {
            (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode = mode
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun setDnd(on: Boolean): Boolean {
        if (!hasPolicyAccess()) return false
        nm.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return true
    }
}
