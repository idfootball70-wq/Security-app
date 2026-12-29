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
import androidx.compose.material.icons.rounded.ContentCopy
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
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

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val onlineCount = devices.count { resolveReachability(it, nowMs).state == ReachabilityState.ONLINE }
    val lostCount = devices.count { resolveReachability(it, nowMs).state == ReachabilityState.LOST }
    val avgHealth = if (devices.isNotEmpty()) devices.map { it.healthScore }.average().toInt() else 0

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Admin Connection Loss Alert Banner
        if (!liveNetworkStatus.connected || !liveNetworkStatus.validated) {
            item {
                val isHardOffline = !liveNetworkStatus.connected
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isHardOffline) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, if (isHardOffline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary),
                    modifier = Modifier.fillMaxWidth().testTag("admin_connection_lost_banner")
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
                                    text = if (isHardOffline) "Connection Lost — No Internet" else "Connection Unstable (${liveNetworkStatus.kind.name})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isHardOffline) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isHardOffline) "Waiting for Mobile Data or Wi-Fi to reconnect automatically." else liveNetworkStatus.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isHardOffline) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        TextButton(onClick = onSyncSelf) {
                            Text("Retry", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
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
                                label = if (lostCount > 0) "LOST" else "PENDING",
                                value = if (lostCount > 0) "$lostCount" else "${pendingPairings.size}",
                                color = if (lostCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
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
                            nowMs = nowMs,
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
            @Suppress("DEPRECATION")
            val clipboard = LocalClipboardManager.current
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        @Suppress("DEPRECATION")
                        clipboard.setText(AnnotatedString(request.code))
                    },
                    modifier = Modifier.testTag("copy_pair_${request.id}")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy pairing code", tint = MaterialTheme.colorScheme.primary)
                }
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

private enum class ReachabilityState { ONLINE, DELAYED, LOST, DISCONNECTED }

private data class DeviceReachability(
    val state: ReachabilityState,
    val label: String,
    val subtitle: String
)

private fun resolveReachability(device: ManagedDevice, nowMs: Long): DeviceReachability {
    if (DeviceStatus.fromRaw(device.status) == DeviceStatus.DISCONNECTED || !device.paired) {
        return DeviceReachability(ReachabilityState.DISCONNECTED, "DISCONNECTED", "Disconnected manually")
    }
    val lastMs = device.lastActiveAt?.toDate()?.time ?: 0L
    if (lastMs <= 0L) {
        return if (DeviceStatus.fromRaw(device.status) == DeviceStatus.ONLINE) {
            DeviceReachability(ReachabilityState.ONLINE, "ONLINE", "Active")
        } else {
            DeviceReachability(ReachabilityState.LOST, "CONNECTION LOST", "Never synced")
        }
    }
    val ageSec = ((nowMs - lastMs) / 1000L).coerceAtLeast(0L)
    val ageText = when {
        ageSec < 60L -> "${ageSec}s ago"
        ageSec < 3600L -> "${ageSec / 60L}m ago"
        ageSec < 86400L -> "${ageSec / 3600L}h ago"
        else -> "${ageSec / 86400L}d ago"
    }
    return when {
        DeviceStatus.fromRaw(device.status) == DeviceStatus.OFFLINE ->
            DeviceReachability(ReachabilityState.LOST, "CONNECTION LOST", "Last seen $ageText")
        ageSec <= 75L ->
            DeviceReachability(ReachabilityState.ONLINE, "ONLINE", "Live • $ageText")
        ageSec <= 180L ->
            DeviceReachability(ReachabilityState.DELAYED, "UNSTABLE", "Delayed • last seen $ageText")
        else ->
            DeviceReachability(ReachabilityState.LOST, "CONNECTION LOST", "No signal • last seen $ageText")
    }
}

@Composable
private fun DeviceTelemetryCard(
    device: ManagedDevice,
    nowMs: Long,
    isCurrentDevice: Boolean,
    onQuickCommand: (ManagedDevice, CommandType, String) -> Unit,
    onDisconnect: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    val reachability = resolveReachability(device, nowMs)
    val statusColor = when (reachability.state) {
        ReachabilityState.ONLINE -> MaterialTheme.colorScheme.secondary
        ReachabilityState.DELAYED -> MaterialTheme.colorScheme.tertiary
        ReachabilityState.LOST, ReachabilityState.DISCONNECTED -> MaterialTheme.colorScheme.error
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
                        StatusBadge(label = reachability.label, color = statusColor)
                        Text(
                            text = reachability.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HealthRingGauge(score = device.healthScore.toInt(), size = 60.dp, strokeWidth = 5.dp)
            }

            // Connection Lost / Unstable Banner per target device
            if (reachability.state == ReachabilityState.LOST || reachability.state == ReachabilityState.DELAYED) {
                val isLost = reachability.state == ReachabilityState.LOST
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isLost) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, if (isLost) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiOff,
                                contentDescription = reachability.label,
                                tint = if (isLost) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isLost) {
                                    "Connection lost (${reachability.subtitle}). Waiting for phone or Mobile Data."
                                } else {
                                    "Slow Mobile Data / delayed response (${reachability.subtitle})."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isLost) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        TextButton(onClick = { onQuickCommand(device, CommandType.REFRESH_TELEMETRY, "Reconnect ping") }) {
                            Text("Ping", maxLines = 1, softWrap = false)
                        }
                    }
                }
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
