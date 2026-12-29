package com.example.ui.admin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CommandType
import com.example.data.model.DeviceStatus
import com.example.data.model.ManagedDevice
import com.example.data.model.displayName
import com.example.data.model.NetworkKind
import com.example.data.model.PairingRequest
import com.example.data.model.UiState
import com.example.device.LiveNetworkStatus
import com.example.ui.components.HealthRingGauge
import com.example.ui.components.MetricBarRow
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatMb
import com.example.ui.components.formatTimestampShort

@Composable
fun AdminDevicesScreen(
    ownerEmail: String,
    liveNetworkStatus: LiveNetworkStatus,
    devicesState: UiState<List<ManagedDevice>>,
    pairingsState: UiState<List<PairingRequest>>,
    localDeviceId: String,
    isSyncing: Boolean,
    onSyncSelf: () -> Unit,
    onOpenPairDialog: () -> Unit,
    onApprovePairing: (PairingRequest) -> Unit,
    onRejectPairing: (PairingRequest) -> Unit,
    onQuickCommand: (ManagedDevice, CommandType, String) -> Unit,
    onDisconnectDevice: (ManagedDevice) -> Unit
) {
    val devices = (devicesState as? UiState.Success)?.data.orEmpty()
    val pairings = (pairingsState as? UiState.Success)?.data.orEmpty()
    val pendingPairings = pairings.filter { it.status == "PENDING" }
    val onlineCount = devices.count { it.status == DeviceStatus.ONLINE.name }
    val avgHealth = if (devices.isNotEmpty()) devices.map { it.healthScore }.average().toInt() else 0

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Overview Hero Strip
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                )
                            )
                        )
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Connected Fleet",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Real-time owner-isolated telemetry",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = onSyncSelf,
                                enabled = !isSyncing,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("sync_telemetry_button")
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("Sync", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            KpiTile(
                                label = "ONLINE",
                                value = "$onlineCount/${devices.size}",
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.weight(1f)
                            )
                            KpiTile(
                                label = "AVG HEALTH",
                                value = if (devices.isNotEmpty()) "$avgHealth%" else "--",
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            KpiTile(
                                label = "PENDING",
                                value = "${pendingPairings.size}",
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Gmail Auto-Pair Cloud Status
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.28f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Gmail Auto-Pair: ${ownerEmail.ifBlank { "Google Account" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Pairs once & auto-reconnects over Mobile Data or Wi-Fi",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusBadge(
                                    label = when (liveNetworkStatus.kind) {
                                        NetworkKind.CELLULAR -> "MOBILE DATA"
                                        NetworkKind.WIFI -> "WI-FI"
                                        NetworkKind.OFFLINE -> "OFFLINE"
                                        else -> if (liveNetworkStatus.connected) "ONLINE" else "OFFLINE"
                                    },
                                    color = if (liveNetworkStatus.connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        // Pending Pairing Queue
        if (pendingPairings.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Pairing Approvals",
                    subtitle = "Verify codes before linking new devices"
                )
            }
            items(pendingPairings, key = { "pair_${it.id}" }) { req ->
                PairingApprovalCard(
                    request = req,
                    onApprove = { onApprovePairing(req) },
                    onReject = { onRejectPairing(req) }
                )
            }
        }

        // Devices Section
        item {
            SectionHeader(
                title = "Managed Devices",
                subtitle = "${devices.size} enrolled device${if (devices.size == 1) "" else "s"}",
                trailing = {
                    TextButton(
                        onClick = onOpenPairDialog,
                        modifier = Modifier.testTag("open_pair_dialog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Pair Device")
                    }
                }
            )
        }

        when (devicesState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is UiState.Error -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = devicesState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            is UiState.Success -> {
                if (devices.isEmpty()) {
                    item {
                        EmptyDevicesCard(
                            onSyncSelf = onSyncSelf,
                            onPairNew = onOpenPairDialog
                        )
                    }
                } else {
                    items(devices, key = { it.id }) { device ->
                        DeviceTelemetryCard(
                            device = device,
                            isCurrentDevice = device.id == localDeviceId,
                            onQuickCommand = onQuickCommand,
                            onDisconnect = { onDisconnectDevice(device) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = color
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PairingApprovalCard(
    request: PairingRequest,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = request.deviceName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "CODE: ${request.code}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.Bold
                )
                if (request.deviceModel.isNotBlank()) {
                    Text(
                        text = request.deviceModel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onReject, modifier = Modifier.testTag("reject_pair_${request.id}")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Reject pairing", tint = MaterialTheme.colorScheme.error)
                }
                IconButton(onClick = onApprove, modifier = Modifier.testTag("approve_pair_${request.id}")) {
                    Icon(Icons.Rounded.Check, contentDescription = "Approve pairing", tint = MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}

@Composable
private fun DeviceTelemetryCard(
    device: ManagedDevice,
    isCurrentDevice: Boolean,
    onQuickCommand: (ManagedDevice, CommandType, String) -> Unit,
    onDisconnect: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    val statusColor = when (DeviceStatus.fromRaw(device.status)) {
        DeviceStatus.ONLINE -> MaterialTheme.colorScheme.secondary
        DeviceStatus.PENDING -> MaterialTheme.colorScheme.tertiary
        DeviceStatus.DISCONNECTED -> MaterialTheme.colorScheme.error
        DeviceStatus.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val netIcon = when (NetworkKind.fromRaw(device.networkType)) {
        NetworkKind.WIFI -> Icons.Rounded.Wifi
        NetworkKind.CELLULAR -> Icons.Rounded.CellTower
        NetworkKind.OFFLINE -> Icons.Rounded.WifiOff
        else -> Icons.Rounded.Wifi
    }

    val storageUsedFraction = if (device.storageTotalMb > 0) {
        (device.storageTotalMb - device.storageAvailableMb).toFloat() / device.storageTotalMb.toFloat()
    } else 0f

    val ramUsedFraction = if (device.ramTotalMb > 0) {
        (device.ramTotalMb - device.ramAvailableMb).toFloat() / device.ramTotalMb.toFloat()
    } else 0f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_card_${device.id}"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (device.cameraActive || device.screenSharingActive) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Row: Device icon, Name/Model, Health Ring
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = device.displayName(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isCurrentDevice) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "THIS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "Android ${device.androidVersion} • ${device.model}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(label = device.status, color = statusColor)
                        Text(
                            text = formatTimestampShort(device.lastActiveAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HealthRingGauge(score = device.healthScore.toInt(), size = 60.dp, strokeWidth = 5.dp)
            }

            // Active Session Visible Warning Indicator
            if (device.cameraActive || device.screenSharingActive) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (device.cameraActive) "LIVE CAMERA PREVIEW ACTIVE" else "SCREEN SHARING ACTIVE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = {
                                onQuickCommand(
                                    device,
                                    if (device.cameraActive) CommandType.CAMERA_STOP else CommandType.SCREEN_SHARE_STOP,
                                    ""
                                )
                            }
                        ) {
                            Text("Stop", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // Hardware Metric Bars
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricBarRow(
                    icon = if (device.charging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                    label = if (device.charging) "Battery (Charging)" else "Battery",
                    valueText = "${device.batteryPercent}% • ${String.format("%.1f", device.batteryTempC)}°C",
                    fraction = device.batteryPercent / 100f,
                    color = when {
                        device.charging -> MaterialTheme.colorScheme.secondary
                        device.batteryPercent <= 20 -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    }
                )
                MetricBarRow(
                    icon = Icons.Rounded.SdStorage,
                    label = "Storage Free",
                    valueText = "${formatMb(device.storageAvailableMb)} / ${formatMb(device.storageTotalMb)}",
                    fraction = storageUsedFraction,
                    color = MaterialTheme.colorScheme.primary
                )
                MetricBarRow(
                    icon = Icons.Rounded.Memory,
                    label = "RAM Usage",
                    valueText = "${device.ramUsedPercent}% (${formatMb(device.ramAvailableMb)} free)",
                    fraction = ramUsedFraction,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            // Network & Optional Location Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(netIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text(
                            text = device.networkDetail.ifBlank { device.networkType },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (device.latitude != null && device.longitude != null && device.locationConsent) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(15.dp))
                            Text(
                                text = String.format("%.3f, %.3f", device.latitude, device.longitude),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            // Quick Management Chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AssistChip(
                        onClick = { onQuickCommand(device, CommandType.ALERT_SOUND, "Locate alert") },
                        label = { Text("Ring") },
                        leadingIcon = { Icon(Icons.Rounded.NotificationsActive, null, Modifier.size(16.dp)) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { onQuickCommand(device, CommandType.CAMERA_REQUEST, "BACK") },
                        label = { Text("Camera") },
                        leadingIcon = { Icon(Icons.Rounded.CameraAlt, null, Modifier.size(16.dp)) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { onQuickCommand(device, CommandType.SCREEN_SHARE_REQUEST, "Request screen share") },
                        label = { Text("Screen") },
                        leadingIcon = { Icon(Icons.Rounded.ScreenShare, null, Modifier.size(16.dp)) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { onQuickCommand(device, CommandType.REFRESH_TELEMETRY, "Refresh") },
                        label = { Text("Ping") },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp)) }
                    )
                }
                item {
                    AssistChip(
                        onClick = onDisconnect,
                        label = { Text("Disconnect", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.LinkOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) }
                    )
                }
            }

            // Expandable Installed Apps & Key Fingerprint
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${device.installedAppsCount} Apps • Key ${device.keyFingerprint.take(11)}…",
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "E2EE Key Fingerprint: ${device.keyFingerprint}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Consent flags • Location: ${if (device.locationConsent) "ON" else "OFF"} • Camera: ${if (device.cameraConsent) "ON" else "OFF"} • Screen: ${if (device.screenConsent) "ON" else "OFF"} • Clipboard: ${if (device.clipboardConsent) "ON" else "OFF"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (device.installedAppsSummary.isNotEmpty()) {
                            Text(
                                text = "Installed launcher apps (${device.installedAppsCount}): ${device.installedAppsSummary.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDevicesCard(
    onSyncSelf: () -> Unit,
    onPairNew: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PhoneAndroid,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = "No Devices Enrolled Yet",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Sync this device's real telemetry or generate a pairing code to connect your other Android mobile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onSyncSelf,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Register This Device")
                }
                OutlinedButton(onClick = onPairNew) {
                    Text("Pair Code")
                }
            }
        }
    }
}
