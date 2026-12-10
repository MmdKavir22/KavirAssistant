package com.kavir.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * Sends the microphone side through a connected Bluetooth headset (hands-free link). Answers already
 * play on the headset when it is connected. Keeping this link open lowers music quality on the
 * headset, so it can be switched off in Settings.
 */
class BluetoothRoute(private val ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile var active = false
        private set
    private var retryAt = 0L

    private fun permitted(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** A headset that can carry a microphone is connected and we are allowed to use it. */
    fun available(): Boolean {
        if (!permitted()) return false
        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                am.availableCommunicationDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            } else {
                am.isBluetoothScoAvailableOffCall && am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun scoInput(): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }

    /** Opens the headset microphone. Returns its input device, or null (then the phone microphone is used). */
    fun start(): AudioDeviceInfo? {
        if (active) return scoInput()
        if (SystemClock.elapsedRealtime() < retryAt || !available()) return null
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val dev = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                if (dev == null || !am.setCommunicationDevice(dev)) return fail()
            } else {
                @Suppress("DEPRECATION")
                run {
                    am.startBluetoothSco()
                    am.isBluetoothScoOn = true
                }
            }
            var input: AudioDeviceInfo? = null
            for (i in 0 until 15) {
                input = scoInput()
                if (input != null) break
                Thread.sleep(200)
            }
            if (input == null) return fail()
            active = true
            return input
        } catch (e: InterruptedException) {
            reset()
            throw e
        } catch (_: Exception) {
            return fail()
        }
    }

    private fun fail(): AudioDeviceInfo? {
        retryAt = SystemClock.elapsedRealtime() + 60_000L // do not retry (and wait) on every cycle
        reset()
        return null
    }

    private fun reset() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                run {
                    am.isBluetoothScoOn = false
                    am.stopBluetoothSco()
                }
            }
            am.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {
        }
        active = false
    }

    fun stop() {
        if (active) reset()
    }
}
