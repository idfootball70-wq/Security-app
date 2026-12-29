package com.example.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppPreferences
import com.example.data.model.CommandType
import com.example.data.model.DeviceRole
import com.example.data.model.DeviceStatus
import com.example.data.model.NetworkKind
import com.example.data.model.RemoteCommand
import com.example.data.repository.GuardLinkRepository
import com.example.device.DeviceTelemetryCollector
import com.example.device.NetworkMonitor
import com.example.device.RemoteActionExecutor
import com.example.device.RemoteFileTransferHelper
import com.example.device.SafFolderSyncHelper
import com.example.security.CryptoManager
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ActiveSessionState(
    val running: Boolean = false,
    val label: String = "Idle",
    val cameraActive: Boolean = false,
    val cameraFacing: String? = null,
    val frameCount: Long = 0L,
    val screenSharingActive: Boolean = false
)

class GuardLinkForegroundService : Service(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val lastFrameMs = AtomicLong(0L)
    private val frameSeq = AtomicLong(0L)
    private val isUploadingFrame = AtomicBoolean(false)

    private var commandListenerJob: Job? = null
    private var networkListenerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var listeningForUid: String = ""
    private var lastServiceAutoSyncMs = 0L
    private var lastNetworkKind: NetworkKind = NetworkKind.OFFLINE
    private var wasNetworkConnected: Boolean = false
    private var cameraProvider: ProcessCameraProvider? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenThread: HandlerThread? = null
    private var screenHandler: Handler? = null
    private val lastScreenFrameMs = AtomicLong(0L)
    private val screenFrameSeq = AtomicLong(0L)
    private val isUploadingScreenFrame = AtomicBoolean(false)
    private var activeOwnerUid: String = ""
    private var activeDeviceId: String = ""
    private var activeCameraFacing: String = "BACK"
    private var userManuallyStopped = false

    private val prefs: AppPreferences by lazy { AppPreferences(applicationContext) }
    private val telemetryCollector: DeviceTelemetryCollector by lazy { DeviceTelemetryCollector(applicationContext) }
    private val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(applicationContext) }
    private val repository: GuardLinkRepository by lazy {
        val databaseId = getString(R.string.firestore_database_id)
        GuardLinkRepository(FirebaseFirestore.getInstance(databaseId))
    }

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                userManuallyStopped = true
                commandListenerJob?.cancel()
                commandListenerJob = null
                networkListenerJob?.cancel()
                networkListenerJob = null
                heartbeatJob?.cancel()
                heartbeatJob = null
                listeningForUid = ""
                unbindCamera()
                teardownScreenCapture()
                val oldDeviceId = activeDeviceId
                activeDeviceId = ""
                activeOwnerUid = ""
                _sessionState.value = ActiveSessionState(running = false)
                _notificationStopEvents.tryEmit(Unit)
                if (oldDeviceId.isNotBlank()) {
                    serviceScope.launch {
                        try {
                            repository.stopCameraSessionDoc(oldDeviceId)
                        } catch (_: Exception) {
                        }
                        try {
                            repository.stopScreenSessionDoc(oldDeviceId)
                        } catch (_: Exception) {
                        }
                    }
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_CAMERA -> {
                unbindCamera()
                val oldDeviceId = activeDeviceId
                if (oldDeviceId.isNotBlank()) {
                    serviceScope.launch {
                        try {
                            repository.stopCameraSessionDoc(oldDeviceId)
                        } catch (_: Exception) {
                        }
                    }
                }
                serviceScope.launch {
                    val keepMonitor = prefs.monitoringNotificationsEnabledFlow.first() &&
                        prefs.operatingModeFlow.first() == DeviceRole.MANAGED.name
                    if (keepMonitor && !userManuallyStopped) {
                        val label = "DevicePulse Managed Device Active"
                        _sessionState.value = ActiveSessionState(running = true, label = label)
                        startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                        ensureBackgroundCommandListener()
                        ensureBackgroundNetworkSync()
                    } else {
                        _sessionState.value = ActiveSessionState(running = false)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
                return START_STICKY
            }
            ACTION_START_CAMERA -> {
                userManuallyStopped = false
                val facing = intent.getStringExtra(EXTRA_CAMERA_FACING)?.uppercase() ?: "BACK"
                val ownerUid = intent.getStringExtra(EXTRA_OWNER_UID).orEmpty()
                val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
                if (ownerUid.isNotBlank()) activeOwnerUid = ownerUid
                if (deviceId.isNotBlank()) activeDeviceId = deviceId
                activeCameraFacing = if (facing == "FRONT") "FRONT" else "BACK"

                // Always keep mandatory foreground notification visible while camera is active
                startWithType("DevicePulse Camera Live ($activeCameraFacing)", ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)

                _sessionState.value = ActiveSessionState(
                    running = true,
                    label = "Camera Live ($activeCameraFacing)",
                    cameraActive = true,
                    cameraFacing = activeCameraFacing,
                    frameCount = frameSeq.get()
                )

                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    bindBackgroundCamera(activeCameraFacing)
                }
                ensureBackgroundCommandListener()
                ensureBackgroundNetworkSync()
            }
            ACTION_START_SCREEN -> {
                userManuallyStopped = false
                unbindCamera()
                teardownScreenCapture()

                val ownerUid = intent.getStringExtra(EXTRA_OWNER_UID).orEmpty()
                val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
                if (ownerUid.isNotBlank()) activeOwnerUid = ownerUid
                if (deviceId.isNotBlank()) activeDeviceId = deviceId

                // Android 14+ strictly requires startForeground(MEDIA_PROJECTION) BEFORE getMediaProjection
                startWithType("DevicePulse Screen Sharing Active", ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }

                _sessionState.value = ActiveSessionState(
                    running = true,
                    label = "Live Screen Sharing Active (Consented)",
                    screenSharingActive = true,
                    frameCount = screenFrameSeq.get()
                )

                if (resultCode == Activity.RESULT_OK && dataIntent != null) {
                    startVirtualScreenCapture(resultCode, dataIntent)
                }
                ensureBackgroundCommandListener()
                ensureBackgroundNetworkSync()
            }
            ACTION_STOP_SCREEN -> {
                teardownScreenCapture()
                val oldDeviceId = activeDeviceId
                if (oldDeviceId.isNotBlank()) {
                    serviceScope.launch {
                        try {
                            repository.stopScreenSessionDoc(oldDeviceId)
                        } catch (_: Exception) {
                        }
                    }
                }
                serviceScope.launch {
                    val keepMonitor = prefs.monitoringNotificationsEnabledFlow.first() &&
                        prefs.operatingModeFlow.first() == DeviceRole.MANAGED.name
                    if (keepMonitor && !userManuallyStopped) {
                        val label = "DevicePulse Managed Device Active"
                        _sessionState.value = ActiveSessionState(running = true, label = label)
                        startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                        ensureBackgroundCommandListener()
                        ensureBackgroundNetworkSync()
                    } else {
                        _sessionState.value = ActiveSessionState(running = false)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
                return START_STICKY
            }
            else -> {
                userManuallyStopped = false
                val label = intent?.getStringExtra(EXTRA_LABEL) ?: "DevicePulse Managed Device Active"
                _sessionState.value = _sessionState.value.copy(
                    running = true,
                    label = if (_sessionState.value.cameraActive) _sessionState.value.label else label
                )
                if (!_sessionState.value.cameraActive && !_sessionState.value.screenSharingActive) {
                    startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                }
                ensureBackgroundCommandListener()
                ensureBackgroundNetworkSync()
            }
        }
        return START_STICKY
    }

    /**
     * Watches Wi-Fi and Mobile Data connectivity inside the foreground service so
     * immediately after a reboot (or returning online / switching Wi-Fi <-> Mobile Data),
     * Firestore resets any stale carrier NAT socket, telemetry syncs, and the command
     * listener reattaches automatically without opening the app UI.
     */
    private fun ensureBackgroundNetworkSync() {
        if (networkListenerJob?.isActive != true) {
            networkListenerJob = serviceScope.launch {
                networkMonitor.observeNetworkStatus()
                    .catch { /* Keep service alive on transient callback errors */ }
                    .collect { status ->
                        val transportChanged = wasNetworkConnected &&
                            status.connected &&
                            lastNetworkKind != status.kind
                        val recoveredFromOffline = !wasNetworkConnected && status.connected
                        wasNetworkConnected = status.connected
                        lastNetworkKind = status.kind

                        if (!status.connected) return@collect
                        if (Firebase.auth.currentUser == null) return@collect
                        val mode = prefs.operatingModeFlow.first()
                        if (mode != DeviceRole.MANAGED.name) return@collect
                        val pairing = prefs.persistentPairingFlow.first()
                        if (!pairing.autoReconnectEnabled) return@collect

                        if (transportChanged) {
                            // Force a fresh gRPC socket when switching between Wi-Fi and Mobile Data
                            repository.resetNetworkChannel()
                            ensureBackgroundCommandListener(forceRestart = true)
                        } else if (recoveredFromOffline) {
                            repository.ensureNetworkEnabled()
                            ensureBackgroundCommandListener(forceRestart = true)
                        } else {
                            ensureBackgroundCommandListener()
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastServiceAutoSyncMs < SERVICE_AUTO_SYNC_DEBOUNCE_MS && !recoveredFromOffline && !transportChanged) {
                            return@collect
                        }
                        lastServiceAutoSyncMs = now

                        try {
                            val deviceId = prefs.getOrCreateDeviceId()
                            val snap = telemetryCollector.collect(includeLocation = false)
                            withTimeoutOrNull(10_000L) {
                                repository.upsertCurrentDevice(
                                    deviceId = deviceId,
                                    telemetry = snap,
                                    paired = true,
                                    status = DeviceStatus.ONLINE
                                )
                            }
                        } catch (_: Exception) {
                            // Heartbeat loop will retry shortly
                        }
                    }
            }
        }
        ensureHeartbeatLoop()
    }

    /**
     * Lightweight heartbeat every 30s (retries every 12s when a cellular request fails)
     * so the Admin Panel detects real connection loss within ~1–3 minutes instead of
     * showing stale ONLINE status forever.
     */
    private fun ensureHeartbeatLoop() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                var ok = false
                try {
                    val net = networkMonitor.currentStatus()
                    if (net.connected && Firebase.auth.currentUser != null) {
                        val mode = prefs.operatingModeFlow.first()
                        val pairing = prefs.persistentPairingFlow.first()
                        if (mode == DeviceRole.MANAGED.name && pairing.autoReconnectEnabled) {
                            val deviceId = prefs.getOrCreateDeviceId()
                            val snap = telemetryCollector.collect(includeLocation = false)
                            val res = withTimeoutOrNull(10_000L) {
                                repository.sendDeviceHeartbeat(deviceId, snap)
                            }
                            ok = res?.isSuccess == true
                            if (!ok) {
                                repository.ensureNetworkEnabled()
                            } else {
                                ensureBackgroundCommandListener()
                            }
                        }
                    }
                } catch (_: Exception) {
                    ok = false
                }
                delay(if (ok) HEARTBEAT_INTERVAL_MS else HEARTBEAT_RETRY_MS)
            }
        }
    }

    /**
     * Keeps the app responsive to Admin Panel commands even after the user minimizes
     * or swipes DevicePulse away from the Recents screen (as long as the visible foreground
     * service notification remains active).
     */
    private fun ensureBackgroundCommandListener(forceRestart: Boolean = false) {
        val currentUid = Firebase.auth.currentUser?.uid ?: return
        if (!forceRestart && commandListenerJob?.isActive == true && listeningForUid == currentUid) return
        listeningForUid = currentUid
        commandListenerJob?.cancel()
        commandListenerJob = serviceScope.launch {
            val mode = prefs.operatingModeFlow.first()
            if (mode != DeviceRole.MANAGED.name) return@launch
            val deviceId = prefs.getOrCreateDeviceId()
            activeOwnerUid = currentUid
            activeDeviceId = deviceId

            repository.observeCommands(currentUid)
                .catch { /* Keep service alive on transient network errors */ }
                .collect { commands ->
                    val pendingList = commands.filter { cmd ->
                        cmd.targetDeviceId == deviceId &&
                            (cmd.status == "PENDING" || cmd.status == "AWAITING_CONSENT") &&
                            !isCommandClaimed(cmd.id)
                    }
                    // MediaProjection requires an Activity system prompt when not already live;
                    // notify once without blocking subsequent commands.
                    pendingList
                        .filter { it.type == CommandType.SCREEN_SHARE_REQUEST.name && !_sessionState.value.screenSharingActive }
                        .forEach { screenReq ->
                            if (notifiedScreenRequestIds.add(screenReq.id)) {
                                RemoteActionExecutor.showRemoteNotification(
                                    applicationContext,
                                    "Screen Share Requested",
                                    "Tap to open DevicePulse and approve Android screen capture."
                                )
                            }
                        }

                    val nextPending = pendingList.firstOrNull { cmd ->
                        !(cmd.type == CommandType.SCREEN_SHARE_REQUEST.name && !_sessionState.value.screenSharingActive)
                    } ?: return@collect

                    val trusted = prefs.trustedCommandTypesFlow.first()
                    val folderGranted = (nextPending.type == CommandType.FILE_LIST_REQUEST.name ||
                        nextPending.type == CommandType.FILE_TRANSFER.name) &&
                        prefs.sharedFoldersFlow.first().isNotEmpty()
                    val alwaysAllowedInBg = nextPending.type == CommandType.CAMERA_STOP.name ||
                        nextPending.type == CommandType.SCREEN_SHARE_STOP.name ||
                        nextPending.type == CommandType.REFRESH_TELEMETRY.name

                    if (nextPending.type in trusted || folderGranted || alwaysAllowedInBg) {
                        if (claimCommand(nextPending.id)) {
                            executeCommandInService(currentUid, deviceId, nextPending)
                        }
                    }
                }
        }
    }

    private suspend fun executeCommandInService(
        ownerUid: String,
        deviceId: String,
        command: RemoteCommand
    ) {
        val type = CommandType.fromRaw(command.type)
        val payload = if (command.encrypted && command.iv.isNotBlank()) {
            CryptoManager.decryptForSession(command.payload, command.iv, ownerUid)
        } else {
            command.payload
        }

        val responseMsg = when (type) {
            CommandType.ALERT_SOUND -> {
                val ok = RemoteActionExecutor.playAlertSound(applicationContext)
                if (ok) "Alert sound triggered" else "Could not play sound"
            }
            CommandType.NOTIFICATION -> {
                RemoteActionExecutor.showRemoteNotification(
                    applicationContext,
                    "DevicePulse Admin Alert",
                    payload.ifBlank { "Ping from Admin Panel" }
                )
                "Notification displayed"
            }
            CommandType.TEXT_TRANSFER -> {
                RemoteActionExecutor.showRemoteNotification(
                    applicationContext,
                    "Secure Message Received",
                    payload
                )
                "Message received: ${payload.take(60)}"
            }
            CommandType.CLIPBOARD_SHARE -> {
                if (payload.isNotBlank()) {
                    RemoteActionExecutor.writeClipboard(applicationContext, payload)
                    "Clipboard updated from Admin"
                } else {
                    val text = RemoteActionExecutor.readClipboardIfPermitted(applicationContext)
                    "Clipboard shared (${text?.length ?: 0} chars)"
                }
            }
            CommandType.REFRESH_TELEMETRY -> {
                try {
                    val snap = telemetryCollector.collect(includeLocation = false)
                    repository.upsertCurrentDevice(
                        deviceId = deviceId,
                        telemetry = snap
                    )
                    "Telemetry refreshed"
                } catch (_: Exception) {
                    "Telemetry refresh failed"
                }
            }
            CommandType.FILE_LIST_REQUEST -> {
                SafFolderSyncHelper.syncAuthorizedFolders(
                    context = applicationContext,
                    prefs = prefs,
                    repository = repository,
                    deviceId = deviceId,
                    payload = payload
                )
            }
            CommandType.FILE_TRANSFER -> {
                RemoteFileTransferHelper.handleCommand(
                    context = applicationContext,
                    prefs = prefs,
                    repository = repository,
                    ownerUid = ownerUid,
                    deviceId = deviceId,
                    payload = payload
                )
            }
            CommandType.CAMERA_REQUEST -> {
                val facing = if (payload.equals("FRONT", ignoreCase = true)) "FRONT" else "BACK"
                val hasCamPerm = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (hasCamPerm) {
                    activeOwnerUid = ownerUid
                    activeDeviceId = deviceId
                    activeCameraFacing = facing
                    startWithType("DevicePulse Camera Live ($facing)", ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
                    _sessionState.value = ActiveSessionState(
                        running = true,
                        label = "Camera Live ($facing)",
                        cameraActive = true,
                        cameraFacing = facing,
                        frameCount = frameSeq.get()
                    )
                    bindBackgroundCamera(facing)
                    repository.upsertActiveCameraSession(deviceId, facing)
                    repository.updateDeviceFlags(
                        deviceId = deviceId,
                        deviceName = Build.MODEL,
                        updates = mapOf("cameraActive" to true, "cameraConsent" to true)
                    )
                    "Live $facing camera stream started"
                } else {
                    "Camera runtime permission required on target device"
                }
            }
            CommandType.CAMERA_STOP -> {
                unbindCamera()
                repository.stopCameraSessionDoc(deviceId)
                repository.updateDeviceFlags(
                    deviceId = deviceId,
                    deviceName = Build.MODEL,
                    updates = mapOf("cameraActive" to false)
                )
                val keepMonitor = prefs.monitoringNotificationsEnabledFlow.first()
                if (keepMonitor) {
                    val label = "DevicePulse Managed Device Active"
                    _sessionState.value = ActiveSessionState(running = true, label = label)
                    startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                } else {
                    _sessionState.value = ActiveSessionState(running = false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                "Camera stream stopped"
            }
            CommandType.SCREEN_SHARE_REQUEST -> {
                if (_sessionState.value.screenSharingActive) {
                    "Screen sharing is already live"
                } else {
                    RemoteActionExecutor.showRemoteNotification(
                        applicationContext,
                        "Screen Share Requested",
                        "Open DevicePulse to start Android screen capture."
                    )
                    "Open DevicePulse to accept Android screen capture prompt"
                }
            }
            CommandType.SCREEN_SHARE_STOP -> {
                teardownScreenCapture()
                repository.stopScreenSessionDoc(deviceId)
                repository.updateDeviceFlags(
                    deviceId = deviceId,
                    deviceName = Build.MODEL,
                    updates = mapOf("screenSharingActive" to false)
                )
                val keepMonitor = prefs.monitoringNotificationsEnabledFlow.first()
                if (keepMonitor) {
                    val label = "DevicePulse Managed Device Active"
                    _sessionState.value = ActiveSessionState(running = true, label = label)
                    startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                } else {
                    _sessionState.value = ActiveSessionState(running = false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                "Screen share stopped"
            }
            CommandType.DISCONNECT -> {
                userManuallyStopped = true
                unbindCamera()
                RemoteActionExecutor.stopAlertSound()
                repository.updateDeviceFlags(
                    deviceId = deviceId,
                    deviceName = Build.MODEL,
                    updates = mapOf(
                        "status" to DeviceStatus.DISCONNECTED.name,
                        "paired" to false,
                        "cameraActive" to false,
                        "screenSharingActive" to false
                    )
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                "Disconnected by owner"
            }
            else -> "Open DevicePulse to complete ${type.label}"
        }

        try {
            repository.respondToCommand(command, "EXECUTED", "$responseMsg (background)")
        } catch (_: Exception) {
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Re-schedule foreground service cleanly if user swiped app from Recents
        if (!userManuallyStopped && _sessionState.value.running) {
            try {
                val restartIntent = Intent(applicationContext, GuardLinkForegroundService::class.java).apply {
                    if (_sessionState.value.cameraActive) {
                        action = ACTION_START_CAMERA
                        putExtra(EXTRA_OWNER_UID, activeOwnerUid)
                        putExtra(EXTRA_DEVICE_ID, activeDeviceId)
                        putExtra(EXTRA_CAMERA_FACING, activeCameraFacing)
                    } else {
                        action = ACTION_START_MONITOR
                        putExtra(EXTRA_LABEL, "DevicePulse Managed Device Active")
                    }
                }
                val piFlags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                val pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    PendingIntent.getForegroundService(applicationContext, 9901, restartIntent, piFlags)
                } else {
                    PendingIntent.getService(applicationContext, 9901, restartIntent, piFlags)
                }
                val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000L, pending)
            } catch (_: Exception) {
            }
        }
    }

    private fun bindBackgroundCamera(facing: String) {
        if (lifecycleRegistry.currentState != Lifecycle.State.STARTED &&
            lifecycleRegistry.currentState != Lifecycle.State.RESUMED
        ) {
            lifecycleRegistry.currentState = Lifecycle.State.STARTED
        }

        val lensFacing = if (facing == "FRONT") {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        val isFront = lensFacing == CameraSelector.LENS_FACING_FRONT

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(480, 360),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { useCase ->
                        useCase.setAnalyzer(analysisExecutor) { imageProxy ->
                            processFrame(imageProxy, facing, isFront)
                        }
                    }

                val selector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()

                provider.unbindAll()
                provider.bindToLifecycle(this, selector, analysis)

                if (activeDeviceId.isNotBlank() && activeOwnerUid.isNotBlank()) {
                    serviceScope.launch {
                        try {
                            repository.upsertActiveCameraSession(activeDeviceId, facing)
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
                unbindCamera()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processFrame(imageProxy: ImageProxy, facing: String, mirrorHorizontal: Boolean) {
        try {
            val isCellular = lastNetworkKind == NetworkKind.CELLULAR
            val interval = if (isCellular) LIVE_FRAME_INTERVAL_CELLULAR_MS else LIVE_FRAME_INTERVAL_MS
            val now = System.currentTimeMillis()
            val prev = lastFrameMs.get()
            if (now - prev >= interval && lastFrameMs.compareAndSet(prev, now)) {
                val ownerUid = activeOwnerUid
                val deviceId = activeDeviceId
                if (ownerUid.isBlank() || deviceId.isBlank()) return
                if (!isUploadingFrame.compareAndSet(false, true)) return

                val jpeg = imageProxyToJpeg(imageProxy, mirrorHorizontal, isCellular)
                if (jpeg == null || jpeg.size > MAX_JPEG_BYTES) {
                    isUploadingFrame.set(false)
                    return
                }
                val seq = frameSeq.incrementAndGet()
                serviceScope.launch {
                    try {
                        val packed = withContext(Dispatchers.Default) {
                            CryptoManager.encryptBytesToPacked(jpeg, ownerUid)
                        }
                        withTimeoutOrNull(UPLOAD_TIMEOUT_MS) {
                            repository.publishLiveCameraFrame(deviceId, facing, packed, seq)
                        }
                        _sessionState.value = _sessionState.value.copy(
                            cameraActive = true,
                            cameraFacing = facing,
                            frameCount = seq
                        )
                    } catch (_: Exception) {
                    } finally {
                        isUploadingFrame.set(false)
                    }
                }
            }
        } catch (_: Exception) {
            isUploadingFrame.set(false)
        } finally {
            imageProxy.close()
        }
    }

    private fun imageProxyToJpeg(
        image: ImageProxy,
        mirrorHorizontal: Boolean,
        isCellular: Boolean = false
    ): ByteArray? {
        val rawBitmap = try {
            image.toBitmap()
        } catch (_: Exception) {
            return null
        }

        val targetMaxDim = if (isCellular) LIVE_MAX_DIMENSION_CELLULAR else LIVE_MAX_DIMENSION
        val quality = if (isCellular) LIVE_JPEG_QUALITY_CELLULAR else LIVE_JPEG_QUALITY
        val maxDim = maxOf(rawBitmap.width, rawBitmap.height)
        val scale = if (maxDim > targetMaxDim) targetMaxDim.toFloat() / maxDim else 1f
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (mirrorHorizontal) postScale(-1f, 1f)
            val rotation = image.imageInfo.rotationDegrees.toFloat()
            if (rotation != 0f) postRotate(rotation)
        }

        val transformed = try {
            Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
        } catch (_: Exception) {
            rawBitmap
        }
        if (transformed != rawBitmap) rawBitmap.recycle()

        val out = ByteArrayOutputStream()
        transformed.compress(Bitmap.CompressFormat.JPEG, quality, out)
        transformed.recycle()
        return out.toByteArray()
    }

    private fun startVirtualScreenCapture(resultCode: Int, dataIntent: Intent) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(resultCode, dataIntent) ?: return
            mediaProjection = projection

            val thread = HandlerThread("DevicePulseScreenCapture").apply { start() }
            screenThread = thread
            val handler = Handler(thread.looper)
            screenHandler = handler

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    serviceScope.launch {
                        teardownScreenCapture()
                        val devId = activeDeviceId
                        if (devId.isNotBlank()) {
                            try {
                                repository.stopScreenSessionDoc(devId)
                                repository.updateDeviceFlags(
                                    deviceId = devId,
                                    deviceName = Build.MODEL,
                                    updates = mapOf("screenSharingActive" to false)
                                )
                            } catch (_: Exception) {
                            }
                        }
                        val keepMonitor = prefs.monitoringNotificationsEnabledFlow.first() &&
                            prefs.operatingModeFlow.first() == DeviceRole.MANAGED.name
                        if (keepMonitor && !userManuallyStopped) {
                            val label = "DevicePulse Managed Device Active"
                            _sessionState.value = ActiveSessionState(running = true, label = label)
                            startWithType(label, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, MONITOR_CHANNEL_ID)
                        } else {
                            _sessionState.value = ActiveSessionState(running = false)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }, handler)

            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val realWidth: Int
            val realHeight: Int
            val densityDpi: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                realWidth = bounds.width().coerceAtLeast(360)
                realHeight = bounds.height().coerceAtLeast(640)
                densityDpi = resources.configuration.densityDpi
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(metrics)
                realWidth = metrics.widthPixels.coerceAtLeast(360)
                realHeight = metrics.heightPixels.coerceAtLeast(640)
                densityDpi = metrics.densityDpi
            }

            val maxDim = maxOf(realWidth, realHeight)
            val scale = if (maxDim > SCREEN_MAX_DIMENSION) SCREEN_MAX_DIMENSION.toFloat() / maxDim else 1f
            val capW = ((realWidth * scale).toInt() and 1.inv()).coerceAtLeast(240)
            val capH = ((realHeight * scale).toInt() and 1.inv()).coerceAtLeast(240)

            val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ ir ->
                processScreenImage(ir)
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "DevicePulseScreenShare",
                capW,
                capH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )

            if (activeDeviceId.isNotBlank()) {
                serviceScope.launch {
                    try {
                        repository.upsertActiveScreenSession(activeDeviceId)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
            teardownScreenCapture()
        }
    }

    private fun processScreenImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return

        try {
            val isCellular = lastNetworkKind == NetworkKind.CELLULAR
            val interval = if (isCellular) SCREEN_FRAME_INTERVAL_CELLULAR_MS else SCREEN_FRAME_INTERVAL_MS
            val now = System.currentTimeMillis()
            val prev = lastScreenFrameMs.get()
            if (now - prev >= interval && lastScreenFrameMs.compareAndSet(prev, now)) {
                val ownerUid = activeOwnerUid
                val deviceId = activeDeviceId
                if (ownerUid.isBlank() || deviceId.isBlank()) return
                if (!isUploadingScreenFrame.compareAndSet(false, true)) return

                val plane = image.planes.firstOrNull()
                if (plane == null) {
                    isUploadingScreenFrame.set(false)
                    return
                }
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val padded = Bitmap.createBitmap(
                    image.width + if (pixelStride > 0) rowPadding / pixelStride else 0,
                    image.height,
                    Bitmap.Config.ARGB_8888
                )
                padded.copyPixelsFromBuffer(buffer)
                val finalBmp = if (rowPadding > 0) {
                    val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
                    padded.recycle()
                    cropped
                } else {
                    padded
                }

                val out = ByteArrayOutputStream()
                val quality = if (isCellular) SCREEN_JPEG_QUALITY_CELLULAR else SCREEN_JPEG_QUALITY
                finalBmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                var jpeg = out.toByteArray()
                val maxBytes = if (isCellular) MAX_SCREEN_JPEG_BYTES_CELLULAR else MAX_SCREEN_JPEG_BYTES
                if (jpeg.size > maxBytes) {
                    out.reset()
                    finalBmp.compress(Bitmap.CompressFormat.JPEG, 38, out)
                    jpeg = out.toByteArray()
                }
                finalBmp.recycle()

                if (jpeg.size > MAX_SCREEN_JPEG_BYTES) {
                    isUploadingScreenFrame.set(false)
                    return
                }

                val seq = screenFrameSeq.incrementAndGet()
                serviceScope.launch {
                    try {
                        val packed = withContext(Dispatchers.Default) {
                            CryptoManager.encryptBytesToPacked(jpeg, ownerUid)
                        }
                        withTimeoutOrNull(UPLOAD_TIMEOUT_MS) {
                            repository.publishLiveScreenFrame(deviceId, packed, seq)
                        }
                        _sessionState.value = _sessionState.value.copy(
                            screenSharingActive = true,
                            frameCount = seq
                        )
                    } catch (_: Exception) {
                    } finally {
                        isUploadingScreenFrame.set(false)
                    }
                }
            }
        } catch (_: Exception) {
            isUploadingScreenFrame.set(false)
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun teardownScreenCapture() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
        try {
            screenThread?.quitSafely()
        } catch (_: Exception) {
        }
        screenThread = null
        screenHandler = null
        isUploadingScreenFrame.set(false)
    }

    private fun unbindCamera() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }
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
            .setContentText("DevicePulse is active. Tap Stop anytime to end.")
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
                "DevicePulse Monitoring Status",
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
        commandListenerJob?.cancel()
        networkListenerJob?.cancel()
        heartbeatJob?.cancel()
        unbindCamera()
        teardownScreenCapture()
        analysisExecutor.shutdownNow()
        serviceScope.cancel()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        _sessionState.value = ActiveSessionState(running = false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "guardlink_active_session"
        const val MONITOR_CHANNEL_ID = "devicepulse_monitoring"
        const val NOTIFICATION_ID = 4096
        const val ACTION_START_MONITOR = "com.example.guardlink.START_MONITOR"
        const val ACTION_START_CAMERA = "com.example.guardlink.START_CAMERA"
        const val ACTION_STOP_CAMERA = "com.example.guardlink.STOP_CAMERA"
        const val ACTION_START_SCREEN = "com.example.guardlink.START_SCREEN"
        const val ACTION_STOP_SCREEN = "com.example.guardlink.STOP_SCREEN"
        const val ACTION_STOP = "com.example.guardlink.STOP"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_OWNER_UID = "extra_owner_uid"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_CAMERA_FACING = "extra_camera_facing"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        private const val LIVE_FRAME_INTERVAL_MS = 650L
        private const val LIVE_FRAME_INTERVAL_CELLULAR_MS = 1100L
        private const val LIVE_MAX_DIMENSION = 480
        private const val LIVE_MAX_DIMENSION_CELLULAR = 360
        private const val LIVE_JPEG_QUALITY = 52
        private const val LIVE_JPEG_QUALITY_CELLULAR = 42
        private const val MAX_JPEG_BYTES = 125_000

        private const val SCREEN_FRAME_INTERVAL_MS = 900L
        private const val SCREEN_FRAME_INTERVAL_CELLULAR_MS = 1400L
        private const val SCREEN_MAX_DIMENSION = 720
        private const val SCREEN_JPEG_QUALITY = 60
        private const val SCREEN_JPEG_QUALITY_CELLULAR = 45
        private const val MAX_SCREEN_JPEG_BYTES = 260_000
        private const val MAX_SCREEN_JPEG_BYTES_CELLULAR = 140_000

        private const val UPLOAD_TIMEOUT_MS = 8_000L
        private const val HEARTBEAT_INTERVAL_MS = 30_000L
        private const val HEARTBEAT_RETRY_MS = 12_000L
        private const val SERVICE_AUTO_SYNC_DEBOUNCE_MS = 15_000L

        private val claimedCommandIds = ConcurrentHashMap.newKeySet<String>()
        private val notifiedScreenRequestIds = ConcurrentHashMap.newKeySet<String>()

        fun isCommandClaimed(id: String): Boolean = id in claimedCommandIds

        fun claimCommand(id: String): Boolean = claimedCommandIds.add(id)

        private val _sessionState = MutableStateFlow(ActiveSessionState())
        val sessionState = _sessionState.asStateFlow()

        private val _notificationStopEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val notificationStopEvents = _notificationStopEvents.asSharedFlow()

        fun startMonitor(context: Context, label: String = "DevicePulse Managed Device Active") {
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

        fun startCameraStream(
            context: Context,
            ownerUid: String,
            deviceId: String,
            facing: String
        ) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_START_CAMERA
                putExtra(EXTRA_OWNER_UID, ownerUid)
                putExtra(EXTRA_DEVICE_ID, deviceId)
                putExtra(EXTRA_CAMERA_FACING, facing)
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

        fun stopCameraStream(context: Context) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_STOP_CAMERA
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun startScreenCapture(
            context: Context,
            resultCode: Int,
            data: Intent,
            ownerUid: String,
            deviceId: String
        ) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_START_SCREEN
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
                putExtra(EXTRA_OWNER_UID, ownerUid)
                putExtra(EXTRA_DEVICE_ID, deviceId)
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

        fun stopScreenCapture(context: Context) {
            val intent = Intent(context, GuardLinkForegroundService::class.java).apply {
                action = ACTION_STOP_SCREEN
            }
            try {
                context.startService(intent)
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
