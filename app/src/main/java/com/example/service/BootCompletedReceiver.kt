package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.AppPreferences
import com.example.data.model.DeviceRole
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Restores DevicePulse's visible Managed Device monitoring foreground service after
 * a device reboot or app update when the owner has signed in and enabled auto-reconnect.
 * All previously granted Android permissions, SAF folder URIs, DataStore approvals,
 * and Firebase Auth sessions persist automatically across reboots.
 * Never starts camera or screen capture from boot.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (Firebase.auth.currentUser == null) return@launch
                val prefs = AppPreferences(appContext)
                val mode = prefs.operatingModeFlow.first()
                if (mode != DeviceRole.MANAGED.name) return@launch
                val pairing = prefs.persistentPairingFlow.first()
                if (!pairing.autoReconnectEnabled) return@launch

                GuardLinkForegroundService.startMonitor(
                    context = appContext,
                    label = "DevicePulse Managed Device Active"
                )
            } catch (_: Exception) {
                // Gracefully ignore Android 14+/15+ OEM background start restrictions
            } finally {
                pendingResult.finish()
            }
        }
    }
}
