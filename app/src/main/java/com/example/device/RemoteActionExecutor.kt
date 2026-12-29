package com.example.device

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.service.GuardLinkDeviceAdminReceiver

object RemoteActionExecutor {
    const val ALERTS_CHANNEL_ID = "guardlink_remote_alerts"
    private var activeRingtone: Ringtone? = null

    fun playAlertSound(context: Context): Boolean {
        return try {
            stopAlertSound()
            val alertUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val ringtone = RingtoneManager.getRingtone(context, alertUri)
            activeRingtone = ringtone
            ringtone?.play()
            vibrateBriefly(context)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stopAlertSound() {
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {
        } finally {
            activeRingtone = null
        }
    }

    private fun vibrateBriefly(context: Context) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(600L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(600L)
            }
        } catch (_: Exception) {
        }
    }

    fun showRemoteNotification(context: Context, title: String, message: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ALERTS_CHANNEL_ID,
                context.getString(R.string.alerts_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.alerts_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() and 0x7FFF).toInt(), notification)
    }

    fun readClipboardIfPermitted(context: Context): String? {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount > 0) clip.getItemAt(0)?.coerceToText(context)?.toString() else null
        } catch (_: Exception) {
            null
        }
    }

    fun writeClipboard(context: Context, text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("DevicePulse", text))
        } catch (_: Exception) {
        }
    }

    fun openDeviceSettings(context: Context, target: String): Boolean {
        val intent = when (target.uppercase()) {
            "WIFI" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "BLUETOOTH" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "BATTERY" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "SECURITY" -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            "ACCESSIBILITY" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "LOCATION" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "APP_DETAILS" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isDeviceAdminActive(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
        val admin = ComponentName(context, GuardLinkDeviceAdminReceiver::class.java)
        return dpm.isAdminActive(admin)
    }

    fun lockDeviceIfAdmin(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
        val admin = ComponentName(context, GuardLinkDeviceAdminReceiver::class.java)
        return if (dpm.isAdminActive(admin)) {
            dpm.lockNow()
            true
        } else {
            false
        }
    }

    fun buildDeviceAdminActivationIntent(context: Context): Intent {
        val admin = ComponentName(context, GuardLinkDeviceAdminReceiver::class.java)
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Allows your authorized DevicePulse Admin Panel to lock this screen when you request it."
            )
        }
    }
}
