package com.example.ui.managed

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.PersistentPairingState
import com.example.data.local.SharedFolderAccess
import com.example.data.model.CommandType
import com.example.data.model.ManagedDevice
import com.example.data.model.NetworkKind
import com.example.data.model.UiState
import com.example.data.model.displayName
import com.example.data.model.formatFriendlyDeviceName
import com.example.device.LiveNetworkStatus
import com.example.device.SafFolderBrowser
import com.example.service.GuardLinkForegroundService
import com.example.ui.components.HealthRingGauge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatMb

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManagedDeviceScreen(
    ownerEmail: String,
    pairingState: PersistentPairingState,
    liveNetworkStatus: LiveNetworkStatus,
    trustedCommandTypes: Set<String>,
    monitoringNotificationsEnabled: Boolean,
    sharedFolders: List<SharedFolderAccess>,
    localDeviceId: String,
    devicesState: UiState<List<ManagedDevice>>,
    snackbarHostState: SnackbarHostState,
    isAlertSoundPlaying: Boolean,
    isSyncing: Boolean,
    remoteCameraRequestFacing: String?,
    remoteScreenShareRequest: Boolean,
    onConsumeScreenShareRequest: () -> Unit,
    onSyncTelemetry: (includeLocation: Boolean) -> Unit,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onToggleMonitoringNotifications: (Boolean) -> Unit,
    onToggleScreenShareAutoAllow: (Boolean) -> Unit,
    onSaveSharedFolder: (uri: String, displayName: String) -> Unit,
    onRemoveSharedFolder: (uri: String) -> Unit,
    onRevokeSharedFolder: () -> Unit,
    onRevokeTrustedCommand: (String) -> Unit,
    onClearAllTrustedCommands: () -> Unit,
    pairingBusy: Boolean = false,
    pairingFeedback: Pair<Boolean, String>? = null,
    onClearPairingFeedback: () -> Unit = {},
    onVerifyPairingCode: (String) -> Unit,
    onUpdateConsent: (field: String, enabled: Boolean) -> Unit,
    onStartCameraSession: (facing: String) -> Unit,
    onLiveFrame: (facing: String, jpegBytes: ByteArray, seq: Long) -> Unit,
    onStopCameraSession: () -> Unit,
    onStartScreenShareSession: (resultCode: Int, data: Intent) -> Unit,
    onStopScreenShareSession: () -> Unit,
    onPhotoCaptured: (name: String, sizeBytes: Long, path: String) -> Unit,
    onStopAlertSound: () -> Unit,
    onDisconnect: (ManagedDevice) -> Unit,
    onSwitchMode: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val sessionState by GuardLinkForegroundService.sessionState.collectAsStateWithLifecycle()
    val devices = (devicesState as? UiState.Success)?.data.orEmpty()
    val selfDevice = devices.firstOrNull { it.id == localDeviceId }

    var isBatteryUnrestricted by remember {
        mutableStateOf(
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.isIgnoringBatteryOptimizations(context.packageName)
            } catch (_: Exception) {
                false
            }
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = try {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    pm.isIgnoringBatteryOptimizations(context.packageName)
                } catch (_: Exception) {
                    false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pairingCode by remember { mutableStateOf("") }
    var showCameraPreview by remember { mutableStateOf(false) }
    var cameraLens by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && monitoringNotificationsEnabled) {
            GuardLinkForegroundService.startMonitor(context, "DevicePulse Managed Device Active")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showCameraPreview = true
            onStartCameraSession(if (cameraLens == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK")
        }
    }

    LaunchedEffect(remoteCameraRequestFacing) {
        if (remoteCameraRequestFacing != null) {
            val targetLens = if (remoteCameraRequestFacing.equals("FRONT", ignoreCase = true)) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            cameraLens = targetLens
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                showCameraPreview = true
                if (!sessionState.cameraActive || sessionState.cameraFacing != remoteCameraRequestFacing) {
                    onStartCameraSession(remoteCameraRequestFacing)
                }
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        } else if (showCameraPreview && !sessionState.cameraActive) {
            showCameraPreview = false
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.any { it }
        if (granted) {
            onUpdateConsent("locationConsent", true)
            onSyncTelemetry(true)
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            onStartScreenShareSession(result.resultCode, data)
        }
    }

    LaunchedEffect(remoteScreenShareRequest) {
        if (remoteScreenShareRequest) {
            onConsumeScreenShareRequest()
            if (!sessionState.screenSharingActive) {
                try {
                    val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                } catch (_: Exception) {
                }
            }
        }
    }

    // One-time permanent SAF folder access (Google Play Policy compliant)
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
            }
            val label = SafFolderBrowser.getTreeDisplayName(context, treeUri)
            onSaveSharedFolder(treeUri.toString(), label)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Managed Device",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "ID: ${localDeviceId.ifBlank { "initializing…" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row {
                        IconButton(onClick = onSwitchMode, modifier = Modifier.testTag("managed_switch_role")) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = "Switch role", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = onSignOut, modifier = Modifier.testTag("managed_sign_out")) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Connection Lost / Unstable Banner
            item {
                AnimatedVisibility(visible = !liveNetworkStatus.connected || !liveNetworkStatus.validated) {
                    val isHardOffline = !liveNetworkStatus.connected
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isHardOffline) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, if (isHardOffline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary),
                        modifier = Modifier.fillMaxWidth().testTag("managed_connection_lost_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WifiOff,
                                    contentDescription = "Connection lost",
                                    tint = if (isHardOffline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                                )
                                Column {
                                    Text(
                                        text = if (isHardOffline) "CONNECTION LOST" else "CONNECTION UNSTABLE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isHardOffline) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (isHardOffline) {
                                            "No Internet. DevicePulse will auto-reconnect when Mobile Data or Wi-Fi returns."
                                        } else {
                                            liveNetworkStatus.detail
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isHardOffline) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            TextButton(onClick = { onSyncTelemetry(false) }) {
                                Text("Retry", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // Ring Alert Stop Control (live session safety indicator runs via status bar notification)
            item {
                AnimatedVisibility(visible = isAlertSoundPlaying) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                                Column {
                                    Text(
                                        text = "RING ALERT PLAYING",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Tap Stop to silence",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                            Button(
                                onClick = { onStopAlertSound() },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Rounded.NotificationsOff, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop")
                            }
                        }
                    }
                }
            }

            // Live Device Telemetry Summary Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(30.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selfDevice?.displayName() ?: formatFriendlyDeviceName(Build.MANUFACTURER, Build.MODEL),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Android ${Build.VERSION.RELEASE} • ${selfDevice?.networkDetail ?: "Tap Sync"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (selfDevice != null) {
                                HealthRingGauge(score = selfDevice.healthScore.toInt(), size = 56.dp, strokeWidth = 5.dp)
                            }
                        }
                        if (selfDevice != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusBadge(label = selfDevice.status, color = MaterialTheme.colorScheme.secondary)
                                StatusBadge(label = "BAT ${selfDevice.batteryPercent}%", color = MaterialTheme.colorScheme.primary, showDot = false)
                                StatusBadge(label = "RAM ${formatMb(selfDevice.ramAvailableMb)}", color = MaterialTheme.colorScheme.tertiary, showDot = false)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onSyncTelemetry(selfDevice?.locationConsent == true)
                                    if (monitoringNotificationsEnabled) {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            GuardLinkForegroundService.startMonitor(context, "DevicePulse Managed Device Active")
                                        }
                                    } else {
                                        GuardLinkForegroundService.stopIfIdleMonitor(context)
                                    }
                                },
                                enabled = !isSyncing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f).testTag("managed_sync_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sync", maxLines = 1, softWrap = false)
                            }
                            if (selfDevice != null) {
                                OutlinedButton(
                                    onClick = { onDisconnect(selfDevice) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).testTag("managed_disconnect_button")
                                ) {
                                    Icon(Icons.Rounded.LinkOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Disconnect", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            // Background Running Mode Card (with mandatory visible notification)
            item {
                val bgRunning = sessionState.running
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Background Mode",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (bgRunning) sessionState.label else "Paused — tap Start to keep running",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusBadge(
                                label = if (bgRunning) "RUNNING" else "PAUSED",
                                color = if (bgRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
                            )
                        }
                        Text(
                            text = "DevicePulse stays active in the background with a visible status bar notification so sync and approved commands keep working when you leave the app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    if (bgRunning) {
                                        if (showCameraPreview) {
                                            showCameraPreview = false
                                            onStopCameraSession()
                                        }
                                        if (sessionState.screenSharingActive) onStopScreenShareSession()
                                        GuardLinkForegroundService.stop(context)
                                    } else {
                                        if (!monitoringNotificationsEnabled) {
                                            onToggleMonitoringNotifications(true)
                                        }
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            GuardLinkForegroundService.startMonitor(context, "DevicePulse Managed Device Active")
                                        }
                                    }
                                },
                                colors = if (bgRunning) {
                                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                } else {
                                    ButtonDefaults.buttonColors()
                                },
                                modifier = Modifier.weight(1f).testTag("background_mode_toggle_button")
                            ) {
                                Icon(if (bgRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (bgRunning) "Stop" else "Start")
                            }
                            OutlinedButton(
                                onClick = {
                                    val appInfoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    try {
                                        context.startActivity(appInfoIntent)
                                    } catch (_: Exception) {
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f).testTag("app_battery_settings_button")
                            ) {
                                Icon(Icons.Rounded.Settings, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("App Info", maxLines = 1, softWrap = false)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val batteryListIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                val fallbackAppInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                try {
                                    context.startActivity(batteryListIntent)
                                } catch (_: Exception) {
                                    try {
                                        context.startActivity(fallbackAppInfo)
                                    } catch (_: Exception) {
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxWidth().testTag("battery_unrestricted_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = "Unrestricted battery",
                                tint = if (isBatteryUnrestricted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isBatteryUnrestricted) {
                                    "Battery: Unrestricted Active"
                                } else {
                                    "Open Battery Unrestricted Option"
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (liveNetworkStatus.dataSaverBlocked) {
                            OutlinedButton(
                                onClick = {
                                    val dataIntent = Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    val fallbackAppInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    try {
                                        context.startActivity(dataIntent)
                                    } catch (_: Exception) {
                                        try {
                                            context.startActivity(fallbackAppInfo)
                                        } catch (_: Exception) {
                                        }
                                    }
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.fillMaxWidth().testTag("allow_unrestricted_data_button")
                            ) {
                                Icon(Icons.Rounded.WifiOff, contentDescription = "Allow Mobile Data", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Allow Unrestricted Mobile Data", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // Permanent Gmail Auto-Pair & Mobile Data Sync Card
            item {
                val netLabel = when (liveNetworkStatus.kind) {
                    NetworkKind.CELLULAR -> "MOBILE DATA"
                    NetworkKind.WIFI -> "WI-FI"
                    NetworkKind.ETHERNET -> "ETHERNET"
                    NetworkKind.OFFLINE -> "OFFLINE"
                    else -> if (liveNetworkStatus.connected) "ONLINE" else "OFFLINE"
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (pairingState.permanentlyPaired) "Permanently Paired via Gmail" else "Gmail Pairing Paused",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = ownerEmail.ifBlank { pairingState.pairedOwnerEmail },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            StatusBadge(
                                label = netLabel,
                                color = if (liveNetworkStatus.connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            text = "No need to pair again. Whenever Mobile Data or Wi-Fi is available, this device reconnects automatically to your Admin Panel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Auto-Reconnect on Internet",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Switch(
                                checked = pairingState.autoReconnectEnabled,
                                onCheckedChange = onToggleAutoReconnect,
                                modifier = Modifier.testTag("auto_reconnect_switch")
                            )
                        }
                    }
                }
            }

            // Optional Pairing Code Verification (secondary fallback)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.QrCode2, null, tint = MaterialTheme.colorScheme.primary)
                            Text("Optional: Manual Pairing Code", style = MaterialTheme.typography.titleSmall)
                        }
                        LaunchedEffect(pairingFeedback) {
                            if (pairingFeedback?.first == true) {
                                pairingCode = ""
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = pairingCode,
                                onValueChange = { raw ->
                                    val filtered = raw.uppercase().filter { it.isLetterOrDigit() || it == '-' || it == ' ' }.take(12)
                                    pairingCode = filtered
                                    if (pairingFeedback != null) onClearPairingFeedback()
                                },
                                label = { Text("6-char code from Admin") },
                                singleLine = true,
                                enabled = !pairingBusy,
                                modifier = Modifier.weight(1f).testTag("pairing_code_input")
                            )
                            Button(
                                onClick = {
                                    onVerifyPairingCode(pairingCode)
                                },
                                enabled = !pairingBusy && pairingCode.count { it.isLetterOrDigit() } >= 6,
                                modifier = Modifier.testTag("verify_pairing_button")
                            ) {
                                if (pairingBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Text("Pair")
                                }
                            }
                        }
                        pairingFeedback?.let { (ok, message) ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("pairing_feedback_text")
                            )
                        }
                    }
                }
            }

            // Explicit User Consent Controls
            item {
                SectionHeader(
                    title = "Consent & Privacy Controls",
                    subtitle = "No hidden access — every sensitive capability requires your approval"
                )
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ConsentToggleRow(
                            icon = Icons.Rounded.LocationOn,
                            title = "Share Foreground Location",
                            subtitle = "Updates location only when requested in foreground",
                            checked = selfDevice?.locationConsent == true,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    locationPermissionLauncher.launch(
                                        arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                                    )
                                } else {
                                    onUpdateConsent("locationConsent", false)
                                }
                            }
                        )
                        ConsentToggleRow(
                            icon = Icons.Rounded.ContentPaste,
                            title = "Clipboard Sharing Consent",
                            subtitle = "Allow approved clipboard exchanges with Admin",
                            checked = selfDevice?.clipboardConsent == true,
                            onCheckedChange = { onUpdateConsent("clipboardConsent", it) }
                        )
                        ConsentToggleRow(
                            icon = if (monitoringNotificationsEnabled) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff,
                            title = "Monitoring Notifications",
                            subtitle = "Show or hide routine DevicePulse status notification. Active camera and screen-share notices stay required by Android.",
                            checked = monitoringNotificationsEnabled,
                            onCheckedChange = { enable ->
                                onToggleMonitoringNotifications(enable)
                                if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            switchModifier = Modifier.testTag("monitoring_notifications_switch")
                        )
                        ConsentToggleRow(
                            icon = Icons.Rounded.ScreenShare,
                            title = "Allow Screen Share Requests",
                            subtitle = "Save DevicePulse permission once so Admin requests skip the app dialog. Android still shows its own capture confirmation when starting a new session.",
                            checked = CommandType.SCREEN_SHARE_REQUEST.name in trustedCommandTypes,
                            onCheckedChange = onToggleScreenShareAutoAllow,
                            switchModifier = Modifier.testTag("screen_share_auto_allow_switch")
                        )
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Remote File Manager Folders", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = if (sharedFolders.isNotEmpty()) {
                                            "${sharedFolders.size} folder(s) allowed permanently — Admin can browse anytime."
                                        } else {
                                            "Add folders once (Download, DCIM, Documents, etc.) so Admin can browse without asking again."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (sharedFolders.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    sharedFolders.forEach { folder ->
                                        InputChip(
                                            selected = true,
                                            onClick = { onRemoveSharedFolder(folder.uri) },
                                            label = { Text("/${folder.displayName}", maxLines = 1) },
                                            trailingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Remove /${folder.displayName}",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { folderPickerLauncher.launch(null) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f).testTag("allow_shared_folder_button")
                                ) {
                                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (sharedFolders.isEmpty()) "Allow Folder" else "Add Folder", maxLines = 1, softWrap = false)
                                }
                                if (sharedFolders.isNotEmpty()) {
                                    TextButton(
                                        onClick = onRevokeSharedFolder,
                                        modifier = Modifier.testTag("revoke_shared_folder_button")
                                    ) {
                                        Text("Clear All", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    if (showCameraPreview) {
                                        showCameraPreview = false
                                        onStopCameraSession()
                                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                        showCameraPreview = true
                                        onStartCameraSession(if (cameraLens == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK")
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                modifier = Modifier.weight(1f).testTag("toggle_camera_preview_button")
                            ) {
                                Icon(Icons.Rounded.CameraAlt, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (showCameraPreview) "Stop Cam" else "Camera")
                            }
                            OutlinedButton(
                                onClick = {
                                    if (sessionState.screenSharingActive) {
                                        onStopScreenShareSession()
                                    } else {
                                        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                                    }
                                },
                                modifier = Modifier.weight(1f).testTag("toggle_screen_share_button")
                            ) {
                                Icon(Icons.Rounded.ScreenShare, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (sessionState.screenSharingActive) "Stop Share" else "Share Screen")
                            }
                        }
                    }
                }
            }

            // Saved Auto-Allow Approvals Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Saved Auto-Allow Approvals",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (trustedCommandTypes.isNotEmpty()) {
                                TextButton(
                                    onClick = onClearAllTrustedCommands,
                                    modifier = Modifier.testTag("reset_auto_allow_button")
                                ) {
                                    Text("Reset All")
                                }
                            }
                        }
                        if (trustedCommandTypes.isEmpty()) {
                            Text(
                                text = "When an Admin action arrives, choose \"Allow Always\" once. It will run automatically next time without asking again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                trustedCommandTypes.sorted().forEach { rawType ->
                                    val cmdLabel = CommandType.fromRaw(rawType).label
                                    InputChip(
                                        selected = true,
                                        onClick = { onRevokeTrustedCommand(rawType) },
                                        label = { Text(cmdLabel) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove auto-allow for $cmdLabel",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    )
                                }
                            }
                            Text(
                                text = "Tap any chip to require approval again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
        )
    }
}

@Composable
private fun ConsentToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchModifier: Modifier = Modifier
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = switchModifier)
    }
}
