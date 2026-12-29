package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveSessionState(
    val running: Boolean = false,
    val label: String = "Idle",
    val cameraActive: Boolean = false,
    val screenSharingActive: Boolean = false
)

class GuardLinkForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                _sessionState.value = ActiveSessionState(running = false)
                _notificationStopEvents.tryEmit(Unit)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_CAMERA -> {
                _sessionState.value = ActiveSessionState(
                    running = true,
                    label = "Camera Live Active",
                    cameraActive = true
                )
                startWithType("SafeLink Camera Live", ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            }
            ACTION_START_SCREEN -> {
                _sessionState.value = ActiveSessionState(
                    running = true,
                    label = "Live Screen Sharing Active (Consented)",
                    screenSharingActive = true
                )
                startWithType("Screen Sharing Active", ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            }
            else -> {
                val label = intent?.getStringExtra(EXTRA_LABEL) ?: "SafeLink Monitoring Active"
                _sessionState.value = ActiveSessionState(
                    running = true,
                    label = label
                )
                startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
            }
        }
        return START_STICKY
    }

    private fun startWithType(title: String, fgsType: Int, channelId: String = CHANNEL_ID) {
        val notification = buildNotification(title, channelId)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                } catch (_: Exception) {
                    stopSelf()
                }
            }
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun buildNotification(statusText: String, channelId: String = CHANNEL_ID): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, GuardLinkForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val priority = if (channelId == MONITOR_CHANNEL_ID) {
            NotificationCompat.PRIORITY_LOW
        } else {
            NotificationCompat.PRIORITY_HIGH
        }

        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(statusText)
            .setContentText("SafeLink is active. Tap Stop anytime to end.")
            .setOngoing(true)
            .setPriority(priority)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.action_stop_session), stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val sessionChannel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.fgs_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.fgs_channel_desc)
                setShowBadge(true)
            }
            val monitorChannel = NotificationChannel(
                MONITOR_CHANNEL_ID,
                "SafeLink Monitoring Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Optional background monitoring status notification"
                setShowBadge(false)
            }
            nm.createNotificationChannel(sessionChannel)
            nm.createNotificationChannel(monitorChannel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        _sessionState.value = ActiveSessionState(running = false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "guardlink_active_session"
        const val MONITOR_CHANNEL_ID = "safelink_monitoring"
        const val NOTIFICATION_ID = 4096
        const val ACTION_START_MONITOR = "com.example.guardlink.START_MONITOR"
        const val ACTION_START_CAMERA = "com.example.guardlink.START_CAMERA"
        const val ACTION_START_SCREEN = "com.example.guardlink.START_SCREEN"
        const val ACTION_STOP = "com.example.guardlink.STOP"
        const val EXTRA_LABEL = "extra_label"

        private val _sessionState = MutableStateFlow(ActiveSessionState())
        val sessionState = _sessionState.asStateFlow()

        private val _notificationStopEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val notificationStopEvents = _notificationStopEvents.asSharedFlow()

        fun startMonitor(context: Context, label: String = "SafeLink Monitoring Active") {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_START_MONITOR
                putExtra(EXTRA_LABEL, label)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun startCameraIndicator(context: Context) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_START_CAMERA
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun startScreenIndicator(context: Context) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_START_SCREEN
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stopIfIdleMonitor(context: Context) {
            val state = _sessionState.value
            if (!state.cameraActive && !state.screenSharingActive) {
                stop(context)
            }
        }

        fun stop(context: Context) {
            _sessionState.value = ActiveSessionState(running = false)
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
